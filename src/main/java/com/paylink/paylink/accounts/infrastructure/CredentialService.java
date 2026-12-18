package com.paylink.paylink.accounts.infrastructure;

import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Provides one-way password hashing and verification for the Accounts/Auth module. */
@Service
public class CredentialService {
    private final PasswordEncoder passwordEncoder;

    public CredentialService(PasswordEncoder passwordEncoder) {
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder);
    }

    /** Hashes a password; callers persist only the returned encoded value. */
    public String hash(CharSequence password) {
        Objects.requireNonNull(password);
        try {
            return passwordEncoder.encode(password);
        } catch (RuntimeException failure) {
            throw new IllegalStateException("Password hashing failed");
        }
    }

    /** Verifies a supplied password without exposing either credential in errors. */
    public boolean matches(CharSequence password, String encodedPassword) {
        Objects.requireNonNull(password);
        Objects.requireNonNull(encodedPassword);
        try {
            return passwordEncoder.matches(password, encodedPassword);
        } catch (IllegalArgumentException failure) {
            return false;
        } catch (RuntimeException failure) {
            throw new IllegalStateException("Password verification failed");
        }
    }
}
