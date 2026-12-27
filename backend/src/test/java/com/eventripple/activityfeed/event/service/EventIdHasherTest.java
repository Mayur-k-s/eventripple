package com.eventripple.activityfeed.event.service;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class EventIdHasherTest {

    private final EventIdHasher hasher = new EventIdHasher();
    private final Instant occurredAt = Instant.parse("2026-12-25T10:00:00.123Z");

    @Test
    void hashIsDeterministicAcrossObjectKeyOrder() {
        JsonNode a = hasher.parseJson("{\"z\":1,\"a\":{\"d\":2,\"c\":3}}");
        JsonNode b = hasher.parseJson("{\"a\":{\"c\":3,\"d\":2},\"z\":1}");

        String hashA = hasher.hash("billing", "invoice.created", "Asha", "u-1", "INV-1", occurredAt, a);
        String hashB = hasher.hash("billing", "invoice.created", "Asha", "u-1", "INV-1", occurredAt, b);

        assertThat(hashA).isEqualTo(hashB);
        assertThat(hashA).hasSize(64);
    }

    @Test
    void hashPreventsFieldBoundaryCollisionsAndDistinguishesNullFromEmpty() {
        String h1 = hasher.hash("ab", "c.d", null, null, null, occurredAt, null);
        String h2 = hasher.hash("a", "bc.d", null, null, null, occurredAt, null);
        String hNull = hasher.hash("billing", "invoice.created", null, null, null, occurredAt, null);
        String hEmpty = hasher.hash("billing", "invoice.created", "", null, null, occurredAt, null);

        assertThat(h1).isNotEqualTo(h2);
        assertThat(hNull).isNotEqualTo(hEmpty);

        // Changing any individual field must produce a distinct hash.
        String base = hasher.hash("billing", "invoice.created", "Asha", "u-1", "INV-1", occurredAt, hasher.parseJson("{\"a\":1}"));
        assertThat(hasher.hash("crm", "invoice.created", "Asha", "u-1", "INV-1", occurredAt, hasher.parseJson("{\"a\":1}"))).isNotEqualTo(base);
        assertThat(hasher.hash("billing", "invoice.paid", "Asha", "u-1", "INV-1", occurredAt, hasher.parseJson("{\"a\":1}"))).isNotEqualTo(base);
        assertThat(hasher.hash("billing", "invoice.created", "Rohan", "u-1", "INV-1", occurredAt, hasher.parseJson("{\"a\":1}"))).isNotEqualTo(base);
        assertThat(hasher.hash("billing", "invoice.created", "Asha", "u-2", "INV-1", occurredAt, hasher.parseJson("{\"a\":1}"))).isNotEqualTo(base);
        assertThat(hasher.hash("billing", "invoice.created", "Asha", "u-1", "INV-2", occurredAt, hasher.parseJson("{\"a\":1}"))).isNotEqualTo(base);
        assertThat(hasher.hash("billing", "invoice.created", "Asha", "u-1", "INV-1", occurredAt.plusSeconds(1), hasher.parseJson("{\"a\":1}"))).isNotEqualTo(base);
        assertThat(hasher.hash("billing", "invoice.created", "Asha", "u-1", "INV-1", occurredAt, hasher.parseJson("{\"a\":2}"))).isNotEqualTo(base);
    }

    @Test
    void jsonEqualsPreservesBigDecimalAndIgnoresKeyOrder() {
        JsonNode left = hasher.parseJson("{\"amount\":12345678901234567890.1234,\"currency\":\"INR\"}");
        JsonNode right = hasher.parseJson("{\"currency\":\"INR\",\"amount\":12345678901234567890.12340}");
        JsonNode different = hasher.parseJson("{\"currency\":\"INR\",\"amount\":12345678901234567890.1235}");

        assertThat(left.get("amount").decimalValue())
                .isEqualByComparingTo(new BigDecimal("12345678901234567890.1234"));
        assertThat(hasher.jsonEquals(left, right)).isTrue();
        assertThat(hasher.jsonEquals(left, different)).isFalse();
    }

    @Test
    void coversNullsObjectsArraysPrimitivesAndNormalization() {
        assertThat(hasher.normalizeData(null)).isNull();
        assertThat(hasher.normalizeData(hasher.parseJson("null"))).isNull();
        assertThat(hasher.toCanonicalJson(null)).isNull();
        assertThat(hasher.toCanonicalJson(hasher.parseJson("null"))).isNull();
        assertThat(hasher.parseJson(null)).isNull();

        JsonNode normalizedArr = hasher.normalizeData(hasher.parseJson("[{\"b\":2,\"a\":1},\"x\"]"));
        assertThat(hasher.toCanonicalJson(normalizedArr)).isEqualTo("[{\"a\":1,\"b\":2},\"x\"]");

        assertThat(hasher.jsonEquals(null, null)).isTrue();
        assertThat(hasher.jsonEquals(hasher.parseJson("null"), null)).isTrue();
        assertThat(hasher.jsonEquals(null, hasher.parseJson("1"))).isFalse();
        assertThat(hasher.jsonEquals(hasher.parseJson("1"), null)).isFalse();
        assertThat(hasher.jsonEquals(hasher.parseJson("1"), hasher.parseJson("null"))).isFalse();

        // Object size mismatch & missing key
        assertThat(hasher.jsonEquals(hasher.parseJson("{\"a\":1}"), hasher.parseJson("{\"a\":1,\"b\":2}"))).isFalse();
        assertThat(hasher.jsonEquals(hasher.parseJson("{\"a\":1}"), hasher.parseJson("{\"b\":1}"))).isFalse();

        // Arrays equal, size mismatch, element mismatch
        assertThat(hasher.jsonEquals(hasher.parseJson("[1,{\"b\":2,\"a\":1}]"), hasher.parseJson("[1.0,{\"a\":1,\"b\":2}]"))).isTrue();
        assertThat(hasher.jsonEquals(hasher.parseJson("[1,2]"), hasher.parseJson("[1]"))).isFalse();
        assertThat(hasher.jsonEquals(hasher.parseJson("[1,2]"), hasher.parseJson("[1,3]"))).isFalse();

        // Mismatched types and primitives
        assertThat(hasher.jsonEquals(hasher.parseJson("\"a\""), hasher.parseJson("\"a\""))).isTrue();
        assertThat(hasher.jsonEquals(hasher.parseJson("\"a\""), hasher.parseJson("\"b\""))).isFalse();
        assertThat(hasher.jsonEquals(hasher.parseJson("1"), hasher.parseJson("\"1\""))).isFalse();
        assertThat(hasher.jsonEquals(hasher.parseJson("{\"a\":1}"), hasher.parseJson("[1]"))).isFalse();
        assertThat(hasher.jsonEquals(hasher.parseJson("[1]"), hasher.parseJson("1"))).isFalse();
    }
}
