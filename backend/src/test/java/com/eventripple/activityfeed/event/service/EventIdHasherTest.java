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
}
