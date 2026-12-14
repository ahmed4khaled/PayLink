package com.paylink.paylink.auth.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.stereotype.Component;

/** Creates 256-bit opaque tokens and non-reversible SHA-256 lookup digests. */
@Component
public class SessionTokenDigester {
    private final SecureRandom random;

    public SessionTokenDigester() { this(new SecureRandom()); }

    SessionTokenDigester(SecureRandom random) { this.random = random; }

    public String newToken() {
        byte[] value = new byte[32];
        random.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    public byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }
}
