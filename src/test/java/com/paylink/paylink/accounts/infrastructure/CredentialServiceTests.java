package com.paylink.paylink.accounts.infrastructure;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

class CredentialServiceTests {
    private final CredentialService credentials = new CredentialService(
            Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8());

    @Test
    void hashesAreNonReversibleSaltedAndVerifyOnlyTheOriginalPassword() {
        var firstHash = credentials.hash("correct horse battery staple");
        var secondHash = credentials.hash("correct horse battery staple");

        assertNotNull(firstHash);
        assertTrue(firstHash.startsWith("$argon2id$"));
        assertFalse(firstHash.contains("correct horse battery staple"));
        assertNotEquals(firstHash, secondHash);
        assertTrue(credentials.matches("correct horse battery staple", firstHash));
        assertFalse(credentials.matches("wrong password", firstHash));
    }

    @Test
    void rejectsNullPasswordInput() {
        org.junit.jupiter.api.Assertions.assertThrows(NullPointerException.class,
                () -> credentials.hash(null));
    }

    @Test
    void malformedStoredHashDoesNotEscapeAsAnException() {
        assertFalse(credentials.matches("some password", "malformed encoded hash"));
    }
}
