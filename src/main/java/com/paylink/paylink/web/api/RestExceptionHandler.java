package com.paylink.paylink.web.api;

import java.util.List;
import java.util.NoSuchElementException;

import com.paylink.paylink.accounts.application.AccountRegistrationException;
import com.paylink.paylink.auth.api.AuthenticationUseCases.AuthenticationFailedException;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.wallet.api.WalletPort;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Maps application failures to stable public errors without returning exception contents. */
@RestControllerAdvice
public class RestExceptionHandler {
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiProblem> invalidBody(MethodArgumentNotValidException exception, HttpServletRequest request) {
        var violations = exception.getBindingResult().getFieldErrors().stream()
                .map(RestExceptionHandler::violation).distinct().limit(32).toList();
        return response(HttpStatus.BAD_REQUEST, "Request validation failed",
                "One or more request values are invalid.", "VALIDATION_FAILED", request, violations);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MissingRequestHeaderException.class,
            MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiProblem> malformedRequest(Exception exception, HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, "Request validation failed",
                "One or more request values are invalid.", "VALIDATION_FAILED", request, null);
    }

    @ExceptionHandler(AccountRegistrationException.class)
    ResponseEntity<ApiProblem> registration(AccountRegistrationException exception, HttpServletRequest request) {
        return switch (exception.reason()) {
            case INVALID_INPUT -> response(HttpStatus.BAD_REQUEST, "Request validation failed",
                    "One or more registration values are invalid.", "VALIDATION_FAILED", request, null);
            case DUPLICATE_PHONE -> response(HttpStatus.CONFLICT, "Account already exists",
                    "An account already exists for the supplied phone number.", "DUPLICATE_ACCOUNT", request, null);
            case PERSISTENCE_FAILURE -> internal(request);
        };
    }

    @ExceptionHandler(AuthenticationFailedException.class)
    ResponseEntity<ApiProblem> invalidCredentials(AuthenticationFailedException exception,
            HttpServletRequest request) {
        CorrelationId correlationId = RequestCorrelation.get(request);
        var problem = new ApiProblem("about:blank", "Authentication failed", HttpStatus.UNAUTHORIZED.value(),
                "Invalid phone number or password.", "INVALID_CREDENTIALS", correlationId.value().toString(), null);
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache").contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }

    @ExceptionHandler(SecurityException.class)
    ResponseEntity<ApiProblem> forbidden(SecurityException exception, HttpServletRequest request) {
        return response(HttpStatus.FORBIDDEN, "Access denied",
                "The authenticated actor is not permitted for this operation.", "FORBIDDEN", request, null);
    }

    @ExceptionHandler(NoSuchElementException.class)
    ResponseEntity<ApiProblem> notFound(NoSuchElementException exception, HttpServletRequest request) {
        return response(HttpStatus.NOT_FOUND, "Resource not found", "The requested resource was not found.",
                "NOT_FOUND", request, null);
    }

    @ExceptionHandler(WalletPort.WalletFailure.class)
    ResponseEntity<ApiProblem> walletFailure(WalletPort.WalletFailure exception, HttpServletRequest request) {
        return switch (exception.error()) {
            case INSUFFICIENT_FUNDS -> response(HttpStatus.UNPROCESSABLE_ENTITY, "Insufficient funds",
                    "The wallet does not have enough available funds.", "INSUFFICIENT_FUNDS", request, null);
            case OPERATION_CONFLICT -> response(HttpStatus.CONFLICT, "Idempotency conflict",
                    "The idempotency key was already used for a different operation.", "IDEMPOTENCY_CONFLICT",
                    request, null);
            case OWNERSHIP_MISMATCH, ACCOUNT_ROLE_MISMATCH -> response(HttpStatus.FORBIDDEN, "Access denied",
                    "The authenticated actor is not permitted for this operation.", "FORBIDDEN", request, null);
            case WALLET_NOT_FOUND, HOLD_NOT_FOUND -> response(HttpStatus.NOT_FOUND, "Resource not found",
                    "The requested resource was not found.", "NOT_FOUND", request, null);
            case HOLD_ALREADY_DISPOSED, COMMISSION_INELIGIBLE -> response(HttpStatus.CONFLICT,
                    "Operation conflict", "The requested financial operation cannot be completed.",
                    exception.error().name(), request, null);
        };
    }

    @ExceptionHandler(PaymentFailure.class)
    ResponseEntity<ApiProblem> paymentFailure(PaymentFailure failure, HttpServletRequest request) {
        var status = switch (failure.error()) {
            case FORBIDDEN, ACCOUNT_BLOCKED -> HttpStatus.FORBIDDEN;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case QUOTE_EXPIRED -> HttpStatus.GONE;
            case IDEMPOTENCY_CONFLICT, RECONFIRMATION_REQUIRED, PAYER_WALLET_MISSING -> HttpStatus.CONFLICT;
        };
        return response(status, status.getReasonPhrase(), "The payment request could not be completed.",
                failure.error().name(), request, null);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ApiProblem> invalidArgument(IllegalArgumentException exception, HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, "Request validation failed",
                "One or more request values are invalid.", "VALIDATION_FAILED", request, null);
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<ApiProblem> stateConflict(IllegalStateException exception, HttpServletRequest request) {
        return response(HttpStatus.CONFLICT, "Operation conflict",
                "The requested operation conflicts with the current resource state.", "OPERATION_CONFLICT",
                request, null);
    }

    @ExceptionHandler({org.springframework.web.HttpRequestMethodNotSupportedException.class,
            org.springframework.web.HttpMediaTypeNotSupportedException.class,
            org.springframework.web.HttpMediaTypeNotAcceptableException.class})
    ResponseEntity<ApiProblem> protocolFailure(org.springframework.web.ErrorResponse failure,
            HttpServletRequest request) {
        var status = HttpStatus.valueOf(failure.getStatusCode().value());
        var problem = response(status, status.getReasonPhrase(), "The request cannot be served.",
                status.name(), request, null);
        return ResponseEntity.status(status).headers(failure.getHeaders()).headers(problem.getHeaders())
                .body(problem.getBody());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiProblem> unexpected(Exception exception, HttpServletRequest request) {
        return internal(request);
    }

    private ResponseEntity<ApiProblem> internal(HttpServletRequest request) {
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error",
                "The request could not be completed.", "INTERNAL_ERROR", request, null);
    }

    private ResponseEntity<ApiProblem> response(HttpStatus status, String title, String detail, String code,
            HttpServletRequest request, List<ApiProblem.Violation> violations) {
        var correlationId = RequestCorrelation.get(request);
        var problem = new ApiProblem("about:blank", title, status.value(), detail, code,
                correlationId.value().toString(), violations);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }

    private static ApiProblem.Violation violation(FieldError error) {
        return new ApiProblem.Violation(error.getField(), "INVALID_VALUE", "The value is invalid.");
    }
}
