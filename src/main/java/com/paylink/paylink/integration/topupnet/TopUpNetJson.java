package com.paylink.paylink.integration.topupnet;

import static com.paylink.paylink.integration.mock.MockEvidence.require;

import java.util.HashMap;
import java.util.Map;

import com.paylink.paylink.shared.ContractValues;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Strict JSON for the PROPOSED TopUpNet mock only. */
final class TopUpNetJson {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private TopUpNetJson() {}

    static String encode(Map<String, Object> request) {
        return JSON.writeValueAsString(request);
    }

    static JsonNode parse(String json) {
        try {
            var node = JSON.readTree(json);
            require(node != null && node.isObject());
            return node;
        } catch (JacksonException invalid) {
            throw new IllegalArgumentException("Invalid TopUpNet JSON");
        }
    }

    static String text(JsonNode node, String key) {
        var value = node.get(key);
        require(value != null && value.isString());
        return value.asString();
    }

    static Map<String, String> fields(JsonNode node) {
        var fields = node.path("subscriberFields");
        require(fields.isObject());
        var result = new HashMap<String, String>();
        for (var entry : fields.properties()) {
            result.put(entry.getKey(), text(fields, entry.getKey()));
        }
        return ContractValues.subscriberFields(result);
    }
}
