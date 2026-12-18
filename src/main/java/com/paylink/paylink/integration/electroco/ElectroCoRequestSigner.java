package com.paylink.paylink.integration.electroco;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** HMAC helper for the explicitly provisional ElectroCo mock request protocol. */
final class ElectroCoRequestSigner {
    private static final String ALGORITHM = "HmacSHA256";

    private ElectroCoRequestSigner() { }

    static String sign(byte[] body, String secret) {
        if (body == null || secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("Request body and signing secret are required");
        }
        try {
            var mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (NoSuchAlgorithmException | java.security.InvalidKeyException exception) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", exception);
        }
    }

    static boolean verify(byte[] body, String secret, String signature) {
        if (signature == null || !signature.matches("[0-9a-f]{64}")) {
            return false;
        }
        return MessageDigest.isEqual(sign(body, secret).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII));
    }
}
