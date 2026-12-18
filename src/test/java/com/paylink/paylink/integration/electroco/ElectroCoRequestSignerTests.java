package com.paylink.paylink.integration.electroco;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class ElectroCoRequestSignerTests {
    @Test
    void matchesKnownHmacSha256VectorAndRejectsBadSignatures() {
        var body = "The quick brown fox jumps over the lazy dog".getBytes(StandardCharsets.UTF_8);
        var expected = "f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8";
        assertTrue(ElectroCoRequestSigner.verify(body, "key", expected));
        assertFalse(ElectroCoRequestSigner.verify(body, "wrong-key", expected));
        assertFalse(ElectroCoRequestSigner.verify("changed".getBytes(StandardCharsets.UTF_8), "key", expected));
        assertFalse(ElectroCoRequestSigner.verify(body, "key", "ABC"));
        assertThrowsIllegalSecret(body);
    }

    private static void assertThrowsIllegalSecret(byte[] body) {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> ElectroCoRequestSigner.sign(body, " "));
    }
}
