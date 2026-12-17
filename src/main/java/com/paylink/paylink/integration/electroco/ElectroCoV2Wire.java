package com.paylink.paylink.integration.electroco;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Academic outbound protocol. Every operation uses a signed JSON body, including status reads. */
@Component
@Profile("electroco-v2 & provider-mocks & !prod & !production")
class ElectroCoV2Wire {
    private final ObjectMapper mapper;
    private final byte[] key;

    ElectroCoV2Wire(ObjectMapper mapper, @Value("${electroco.v2.secret:}") String secret) {
        this.mapper = mapper;
        key = secret.getBytes(StandardCharsets.UTF_8);
        if (secret.isBlank() || key.length < 32) {
            throw new IllegalArgumentException("ElectroCo V2 requires an independent mock secret");
        }
    }

    ElectroCoV1Adapter.Reply send(HttpClient client, URI uri, String path, ObjectNode body, Duration timeout)
            throws IOException, InterruptedException {
        var data = body == null ? mapper.createObjectNode() : body.deepCopy();
        if (body == null) {
            data.put("correlation", path.substring("/v1/payments/".length()));
        }
        var request = mapper.createObjectNode();
        request.put("operation", body == null ? "status" : path.equals("/v1/inquiries") ? "inquiry" : "payment");
        request.set("data", convert(data, true));
        var bytes = mapper.writeValueAsBytes(request);
        var http = HttpRequest.newBuilder(uri.resolve("/v2/operations")).timeout(timeout)
                .header("Content-Type", "application/json").header("X-ElectroCo-Mock-Signature", signature(bytes))
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
        var response = client.send(http, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            return new ElectroCoV1Adapter.Reply(response.statusCode(), "");
        }
        var node = mapper.readTree(response.body());
        if (!(node instanceof ObjectNode result)) {
            throw new IllegalArgumentException("Expected ElectroCo response object");
        }
        return new ElectroCoV1Adapter.Reply(200, mapper.writeValueAsString(convert(result, false)));
    }

    private ObjectNode convert(ObjectNode data, boolean outbound) {
        var result = mapper.createObjectNode();
        for (var field : data.properties()) {
            var value = field.getValue();
            var name = field.getKey();
            if (outbound && name.equals("principal")) {
                result.put("amountPiastres", new BigDecimal(value.asText()).movePointRight(2).toBigIntegerExact());
            } else if (!outbound && name.equals("amountPiastres") && value.isIntegralNumber()) {
                result.put("principal", new BigDecimal(value.bigIntegerValue(), 2).toPlainString());
            } else {
                if (!outbound && (name.equals("principal") || name.equals("amountPiastres")
                        || name.equals("correlation") || name.equals("meterNumber"))) {
                    throw new IllegalArgumentException("Invalid V2 field");
                }
                var target = switch (name) {
                    case "correlation" -> "transactionId";
                    case "meterNumber" -> "meterId";
                    case "transactionId" -> "correlation";
                    case "meterId" -> "meterNumber";
                    default -> name;
                };
                result.set(target, value instanceof ObjectNode nested ? convert(nested, outbound) : value);
            }
        }
        return result;
    }

    private String signature(byte[] bytes) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(bytes));
        } catch (java.security.GeneralSecurityException failure) {
            throw new IllegalStateException("HMAC unavailable", failure);
        }
    }
}
