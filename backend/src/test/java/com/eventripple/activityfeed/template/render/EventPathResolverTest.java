package com.eventripple.activityfeed.template.render;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class EventPathResolverTest {

    private final EventPathResolver resolver = new EventPathResolver();
    private final JsonMapper mapper = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    @Test
    void resolvesTopLevelEventFieldsAndHandlesNullOccurredAt() {
        Instant occurred = Instant.parse("2026-12-27T10:00:00Z");
        ActivityEvent event = new ActivityEvent("billing", "e1", "invoice.paid",
                "Asha", "u-1", "INV-1", occurred, null, occurred);

        assertThat(resolver.resolvePath("actor", event, null)).isEqualTo("Asha");
        assertThat(resolver.resolvePath("actorId", event, null)).isEqualTo("u-1");
        assertThat(resolver.resolvePath("subject", event, null)).isEqualTo("INV-1");
        assertThat(resolver.resolvePath("source", event, null)).isEqualTo("billing");
        assertThat(resolver.resolvePath("type", event, null)).isEqualTo("invoice.paid");
        assertThat(resolver.resolvePath("occurredAt", event, null)).isEqualTo("2026-12-27T10:00:00Z");
        assertThat(resolver.resolvePath("unknown", event, null)).isNull();

        ActivityEvent noOccurred = new ActivityEvent("billing", "e2", "invoice.paid",
                null, null, null, null, null, occurred);
        assertThat(resolver.resolvePath("occurredAt", noOccurred, null)).isNull();
    }

    @Test
    void resolvesNestedDataTypesAndMissingOrNonObjectPaths() {
        Instant now = Instant.parse("2026-12-27T10:00:00Z");
        ActivityEvent event = new ActivityEvent("billing", "e1", "invoice.paid",
                "Asha", "u-1", "INV-1", now, null, now);
        JsonNode data = mapper.readTree("""
                {
                  "amount": 123.45,
                  "flag": true,
                  "label": "VIP",
                  "empty": null,
                  "items": [1, 2],
                  "meta": { "mode": "UPI" }
                }
                """);

        assertThat(resolver.resolvePath("data.amount", event, null)).isNull();
        assertThat(resolver.resolvePath("data.amount", event, mapper.nullNode())).isNull();
        assertThat(resolver.resolvePath("data.amount", event, data)).isEqualTo(new BigDecimal("123.45"));
        assertThat(resolver.resolvePath("data.flag", event, data)).isEqualTo(true);
        assertThat(resolver.resolvePath("data.label", event, data)).isEqualTo("VIP");
        assertThat(resolver.resolvePath("data.empty", event, data)).isNull();
        assertThat(resolver.resolvePath("data.items", event, data)).isEqualTo("[1,2]");
        assertThat(resolver.resolvePath("data.meta.mode", event, data)).isEqualTo("UPI");
        assertThat(resolver.resolvePath("data.label.nested", event, data)).isNull();
        assertThat(resolver.resolvePath("data.missing.deep", event, data)).isNull();
    }
}
