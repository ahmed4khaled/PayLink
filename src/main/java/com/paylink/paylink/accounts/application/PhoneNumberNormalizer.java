package com.paylink.paylink.accounts.application;

import java.util.Objects;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import org.springframework.stereotype.Component;

/** Validates and canonicalizes customer phone numbers to E.164 using Egypt as the default region. */
@Component
public class PhoneNumberNormalizer {
    private static final String DEFAULT_REGION = "EG";
    private static final String ACCEPTED_CHARACTERS = "^[+0-9()\\-./\\s]+$";

    private final PhoneNumberUtil phoneNumberUtil;

    public PhoneNumberNormalizer() {
        this(PhoneNumberUtil.getInstance());
    }

    PhoneNumberNormalizer(PhoneNumberUtil phoneNumberUtil) {
        this.phoneNumberUtil = Objects.requireNonNull(phoneNumberUtil);
    }

    public String normalize(String input) {
        if (input == null || input.isBlank()) {
            throw invalidPhone();
        }

        var candidate = input.trim();
        if (!candidate.matches(ACCEPTED_CHARACTERS) || candidate.indexOf('+') > 0
                || candidate.indexOf('+') != candidate.lastIndexOf('+')) {
            throw invalidPhone();
        }

        try {
            var parsed = phoneNumberUtil.parse(candidate, DEFAULT_REGION);
            if (parsed.hasExtension() || !phoneNumberUtil.isValidNumber(parsed)) {
                throw invalidPhone();
            }
            return phoneNumberUtil.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164);
        } catch (NumberParseException failure) {
            throw invalidPhone();
        }
    }

    private AccountRegistrationException invalidPhone() {
        return new AccountRegistrationException(AccountRegistrationException.Reason.INVALID_INPUT);
    }
}
