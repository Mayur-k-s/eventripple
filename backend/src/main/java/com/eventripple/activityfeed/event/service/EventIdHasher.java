package com.eventripple.activityfeed.event.service;

import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;

@Component
public class EventIdHasher {

    private final ObjectMapper objectMapper;

    public EventIdHasher() {
        this.objectMapper = JsonMapper.builder()
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .build();
    }

    public JsonNode normalizeData(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return sortKeys(node);
    }

    public String toCanonicalJson(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return objectMapper.writeValueAsString(sortKeys(node));
    }

    public JsonNode parseJson(String json) {
        if (json == null) {
            return null;
        }
        return objectMapper.readTree(json);
    }

    public boolean jsonEquals(JsonNode left, JsonNode right) {
        boolean leftNull = left == null || left.isNull();
        boolean rightNull = right == null || right.isNull();
        if (leftNull && rightNull) {
            return true;
        }
        if (leftNull || rightNull) {
            return false;
        }
        if (left.isObject() && right.isObject()) {
            if (left.size() != right.size()) {
                return false;
            }
            for (Map.Entry<String, JsonNode> entry : left.properties()) {
                JsonNode otherValue = right.get(entry.getKey());
                if (otherValue == null || !jsonEquals(entry.getValue(), otherValue)) {
                    return false;
                }
            }
            return true;
        }
        if (left.isArray() && right.isArray()) {
            if (left.size() != right.size()) {
                return false;
            }
            for (int i = 0; i < left.size(); i++) {
                if (!jsonEquals(left.get(i), right.get(i))) {
                    return false;
                }
            }
            return true;
        }
        if (left.isNumber() && right.isNumber()) {
            BigDecimal a = left.decimalValue();
            BigDecimal b = right.decimalValue();
            return a.compareTo(b) == 0;
        }
        return left.equals(right);
    }

    public String hash(
            String source,
            String type,
            String actor,
            String actorId,
            String subject,
            Instant occurredAtUtcMillis,
            JsonNode normalizedData
    ) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            updateField(digest, source);
            updateField(digest, type);
            updateField(digest, actor);
            updateField(digest, actorId);
            updateField(digest, subject);
            updateField(digest, occurredAtUtcMillis.toString());
            updateField(digest, toCanonicalJson(normalizedData));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    private void updateField(MessageDigest digest, String value) {
        if (value == null) {
            digest.update("-1;".getBytes(StandardCharsets.UTF_8));
            return;
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update((bytes.length + ":").getBytes(StandardCharsets.UTF_8));
        digest.update(bytes);
        digest.update((byte) ';');
    }

    private JsonNode sortKeys(JsonNode node) {
        if (node.isObject()) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                sorted.put(entry.getKey(), sortKeys(entry.getValue()));
            }
            ObjectNode result = objectMapper.createObjectNode();
            sorted.forEach(result::set);
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = objectMapper.createArrayNode();
            Iterator<JsonNode> elements = node.iterator();
            while (elements.hasNext()) {
                result.add(sortKeys(elements.next()));
            }
            return result;
        }
        return node;
    }
}
