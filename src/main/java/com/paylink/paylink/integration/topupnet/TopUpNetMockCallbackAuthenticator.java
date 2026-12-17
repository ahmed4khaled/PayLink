package com.paylink.paylink.integration.topupnet;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** PROPOSED PayLink-owned mock authentication contract. Never use for production callbacks. */
public final class TopUpNetMockCallbackAuthenticator {
    public static final String TIMESTAMP_HEADER = "X-PayLink-Mock-Timestamp";
    public static final String DELIVERY_ID_HEADER = "X-PayLink-Mock-Delivery-Id";
    public static final String SIGNATURE_HEADER = "X-PayLink-Mock-Signature";
    public static final String PROVIDER_ID = "TopUpNet";
    private static final long FRESHNESS_SECONDS = 300;
    private static final Pattern TIMESTAMP = Pattern.compile("(?:0|[1-9][0-9]{0,11})");
    private static final Pattern DELIVERY_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");
    private static final Pattern SIGNATURE = Pattern.compile("v1=[0-9a-f]{64}");
    private final byte[] secret;

    public TopUpNetMockCallbackAuthenticator(String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        if (this.secret.length < 32) {
            throw new IllegalArgumentException("Mock callback secret must contain at least 32 UTF-8 bytes");
        }
    }

    public boolean authentic(String timestamp, String deliveryId, String signature,
            byte[] rawPayload, long nowEpochSeconds) {
        if (timestamp == null || !TIMESTAMP.matcher(timestamp).matches()
                || deliveryId == null || !DELIVERY_ID.matcher(deliveryId).matches()
                || signature == null || !SIGNATURE.matcher(signature).matches()) {
            return false;
        }
        long sentAt;
        try {
            sentAt = Long.parseLong(timestamp);
        } catch (NumberFormatException invalid) {
            return false;
        }
        if (sentAt < nowEpochSeconds - FRESHNESS_SECONDS || sentAt > nowEpochSeconds + FRESHNESS_SECONDS) {
            return false;
        }
        byte[] supplied = HexFormat.of().parseHex(signature.substring(3));
        byte[] expected = hmac(timestamp, deliveryId, PROVIDER_ID, rawPayload);
        return MessageDigest.isEqual(expected, supplied);
    }

    /** Versioned four-field framing. Each value is UTF-8/raw bytes prefixed by its decimal byte count and ':'. */
    public byte[] hmac(String timestamp, String deliveryId, String providerId, byte[] rawPayload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update("PAYLINK-MOCK-CALLBACK-V1\n".getBytes(StandardCharsets.US_ASCII));
            field(mac, timestamp.getBytes(StandardCharsets.US_ASCII));
            field(mac, deliveryId.getBytes(StandardCharsets.UTF_8));
            field(mac, providerId.getBytes(StandardCharsets.UTF_8));
            field(mac, rawPayload);
            return mac.doFinal();
        } catch (java.security.GeneralSecurityException unavailable) {
            throw new IllegalStateException("HmacSHA256 is unavailable", unavailable);
        }
    }

    private static void field(Mac mac, byte[] value) {
        mac.update(Integer.toString(value.length).getBytes(StandardCharsets.US_ASCII));
        mac.update((byte) ':');
        mac.update(value);
    }
}
