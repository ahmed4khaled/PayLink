package com.paylink.paylink.integration.topupnet;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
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
    private static final Pattern TIMESTAMP = Pattern.compile("(?:0|[1-9][0-9]{0,11})");
    private static final Pattern DELIVERY_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");
    private static final Pattern SIGNATURE = Pattern.compile("v1=[0-9a-f]{64}");
    private final byte[] secret;

    private final byte[] previous;
    private final long freshness;
    private final long start;
    private final long end;

    TopUpNetMockCallbackAuthenticator(String current, Duration window, String old,
            String rotationStart, String rotationPeriod) {
        secret = key(current);
        freshness = seconds(window);
        if (old.isEmpty() && rotationStart.isEmpty() && rotationPeriod.isEmpty()) {
            previous = null;
            start = 0;
            end = 0;
        } else {
            previous = key(old);
            if (MessageDigest.isEqual(secret, previous)) {
                throw new IllegalArgumentException("Rotation requires distinct mock keys");
            }
            start = Instant.parse(rotationStart).getEpochSecond();
            end = Math.addExact(start, seconds(Duration.parse(rotationPeriod)));
        }
    }

    private static long seconds(Duration duration) {
        if (duration.getSeconds() <= 0 || duration.getNano() != 0) {
            throw new IllegalArgumentException("Mock durations require positive whole seconds");
        }
        return duration.getSeconds();
    }

    private static byte[] key(String secret) {
        var bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (secret.isBlank() || bytes.length < 32) {
            throw new IllegalArgumentException("Mock callback secret must contain at least 32 UTF-8 bytes");
        }
        return bytes;
    }

    public boolean authentic(String timestamp, String deliveryId, String signature,
            byte[] rawPayload, long nowEpochSeconds) {
        if (timestamp == null || !TIMESTAMP.matcher(timestamp).matches()
                || deliveryId == null || !DELIVERY_ID.matcher(deliveryId).matches()
                || signature == null || !SIGNATURE.matcher(signature).matches()) {
            return false;
        }
        long sentAt = Long.parseLong(timestamp);
        if (Math.abs(sentAt - nowEpochSeconds) > freshness) {
            return false;
        }
        byte[] supplied = HexFormat.of().parseHex(signature.substring(3));
        boolean valid = MessageDigest.isEqual(hmac(secret, timestamp, deliveryId, rawPayload), supplied);
        if (previous != null && nowEpochSeconds >= start && nowEpochSeconds < end) {
            valid |= MessageDigest.isEqual(hmac(previous, timestamp, deliveryId, rawPayload), supplied);
        }
        return valid;
    }

    private static byte[] hmac(byte[] secret, String timestamp, String deliveryId, byte[] rawPayload) {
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
