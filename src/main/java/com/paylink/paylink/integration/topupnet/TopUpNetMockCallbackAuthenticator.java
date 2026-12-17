package com.paylink.paylink.integration.topupnet;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** PROPOSED PayLink-owned mock authentication contract. Never use for production callbacks. */
final class TopUpNetMockCallbackAuthenticator {
    static final String PATH = "/api/v1/callbacks/topupnet";
    static final String MEDIA_TYPE = "application/json";
    public static final String TIMESTAMP_HEADER = "X-PayLink-Mock-Timestamp";
    public static final String DELIVERY_ID_HEADER = "X-PayLink-Mock-Delivery-Id";
    public static final String SIGNATURE_HEADER = "X-PayLink-Mock-Signature";
    static final String PROVIDER_ID = "TopUpNet";
    private static final long FRESHNESS_SECONDS = 300;
    private static final Pattern TIMESTAMP = Pattern.compile("(?:0|[1-9][0-9]{0,11})");
    private static final Pattern DELIVERY_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");
    private static final Pattern SIGNATURE = Pattern.compile("v1=[0-9a-f]{64}");
    private final byte[] secret;

    public TopUpNetMockCallbackAuthenticator(String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        if (secret.isBlank() || this.secret.length < 32) {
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
        long sentAt = Long.parseLong(timestamp);
        if (sentAt < nowEpochSeconds - FRESHNESS_SECONDS || sentAt > nowEpochSeconds + FRESHNESS_SECONDS) {
            return false;
        }
        byte[] supplied = HexFormat.of().parseHex(signature.substring(3));
        byte[] expected = hmac(timestamp, deliveryId, rawPayload);
        return MessageDigest.isEqual(expected, supplied);
    }

    private byte[] hmac(String timestamp, String deliveryId, byte[] rawPayload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update("PAYLINK-MOCK-CALLBACK-V1\n".getBytes(StandardCharsets.US_ASCII));
            field(mac, timestamp.getBytes(StandardCharsets.US_ASCII));
            field(mac, deliveryId.getBytes(StandardCharsets.UTF_8));
            field(mac, PROVIDER_ID.getBytes(StandardCharsets.US_ASCII));
            field(mac, "POST".getBytes(StandardCharsets.US_ASCII));
            field(mac, PATH.getBytes(StandardCharsets.US_ASCII));
            field(mac, MEDIA_TYPE.getBytes(StandardCharsets.US_ASCII));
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
