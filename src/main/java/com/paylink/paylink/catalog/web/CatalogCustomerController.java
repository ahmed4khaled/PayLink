package com.paylink.paylink.catalog.web;

import java.math.BigDecimal;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogDiscoveryPort;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.BillerSummary;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.ServiceDetails;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.ServiceSummary;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import com.paylink.paylink.shared.ContractValues;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Customer discovery adapter, activated only alongside the official authenticated HTTP boundary. */
@ConditionalOnClass(name = "com.paylink.paylink.web.security.SecurityConfiguration")
@RestController
@RequestMapping("/api/v1/catalog")
public class CatalogCustomerController {
    private final CatalogDiscoveryPort discovery;

    public CatalogCustomerController(CatalogDiscoveryPort discovery) {
        this.discovery = discovery;
    }

    @GetMapping("/billers")
    public List<BillerSummary> listBillers() {
        return discovery.listActiveBillers();
    }

    @GetMapping("/billers/{billerId}/services")
    public List<ServiceSummaryResponse> listServices(@PathVariable UUID billerId) {
        ContractValues.id(billerId);
        return discovery.listActiveServices(billerId).stream().map(CatalogCustomerController::serviceSummary).toList();
    }

    @GetMapping("/services/{serviceId}")
    public ServiceDetailsResponse getService(@PathVariable UUID serviceId) {
        return serviceDetails(discovery.getService(new ServiceId(serviceId)));
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<ProblemDetail> notFound(NoSuchElementException exception) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "The requested catalog item is unavailable or invalid.");
        problem.setTitle("Catalog item not found");
        problem.setProperty("code", "CATALOG_ITEM_NOT_FOUND");
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> invalidIdentifier(IllegalArgumentException exception) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "The requested catalog item is unavailable or invalid.");
        problem.setTitle("Invalid Catalog identifier");
        problem.setProperty("code", "INVALID_CATALOG_IDENTIFIER");
        return ResponseEntity.badRequest().body(problem);
    }

    private static ServiceSummaryResponse serviceSummary(ServiceSummary service) {
        return new ServiceSummaryResponse(service.serviceId(), service.billerId(), service.displayName(),
                decimal(service.minimumAmount().orElse(null)), decimal(service.maximumAmount().orElse(null)));
    }

    private static ServiceDetailsResponse serviceDetails(ServiceDetails service) {
        return new ServiceDetailsResponse(service.serviceId(), service.billerId(), service.billerCode(),
                service.billerName(), service.displayName(), decimal(service.minimumAmount().orElse(null)),
                decimal(service.maximumAmount().orElse(null)), service.subscriberFields());
    }

    private static String decimal(BigDecimal value) {
        return value == null ? null : value.setScale(2).toPlainString();
    }

    public record ServiceSummaryResponse(UUID serviceId, UUID billerId, String displayName,
            String minimumAmount, String maximumAmount) {
    }

    public record ServiceDetailsResponse(UUID serviceId, UUID billerId, String billerCode, String billerName,
            String displayName, String minimumAmount, String maximumAmount, List<SubscriberField> subscriberFields) {
    }
}
