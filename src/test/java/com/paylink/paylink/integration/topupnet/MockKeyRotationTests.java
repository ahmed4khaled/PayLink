package com.paylink.paylink.integration.topupnet;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

class MockKeyRotationTests {
    private static final String START = "1970-01-01T00:01:40Z";
    private static final byte[] BODY = "{}".getBytes(StandardCharsets.US_ASCII);
    private final String current = UUID.randomUUID().toString();
    private final String old = UUID.randomUUID().toString();

    @Test
    void overlapIsAbsoluteAndNeverExtendsAcrossRestart() throws Exception {
        var verifier = rotated();
        assertTrue(verifier.authentic("100", "id", sign(current), BODY, 99));
        assertFalse(verifier.authentic("100", "id", sign(old), BODY, 99));
        assertTrue(verifier.authentic("100", "id", sign(old), BODY, 100));
        assertTrue(verifier.authentic("100", "id", sign(current), BODY, 100));
        assertTrue(verifier.authentic("100", "id", sign(old), BODY, 104));
        assertFalse(rotated().authentic("100", "id", sign(old), BODY, 105));
        assertTrue(rotated().authentic("100", "id", sign(current), BODY, 105));
        assertFalse(verifier.authentic("100", "id", sign(current), BODY, 106));
        assertFalse(verifier.authentic("100", "id", sign(current), BODY, 94));
    }

    @Test
    void invalidRotationFailsClosed() {
        var window = Duration.ofMinutes(5);
        assertThrows(IllegalArgumentException.class, () ->
                new TopUpNetMockCallbackAuthenticator(current, window, current, START, "PT5S"));
        assertThrows(IllegalArgumentException.class, () ->
                new TopUpNetMockCallbackAuthenticator(current, window, old, START, "PT0S"));
        assertThrows(IllegalArgumentException.class, () ->
                new TopUpNetMockCallbackAuthenticator(current, window, "", START, "PT5S"));
        assertThrows(IllegalArgumentException.class, () ->
                new TopUpNetMockCallbackAuthenticator(current, Duration.ZERO, "", "", ""));
    }

    private TopUpNetMockCallbackAuthenticator rotated() {
        return new TopUpNetMockCallbackAuthenticator(current, Duration.ofSeconds(5), old, START, "PT5S");
    }

    private static String sign(String key) throws Exception {
        var path = "/api/v1/callbacks/topupnet";
        var message = "PAYLINK-MOCK-CALLBACK-V1\n3:1002:id8:TopUpNet4:POST"
                + path.length() + ":" + path + "16:application/json2:{}";
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "v1=" + HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
    }
}
