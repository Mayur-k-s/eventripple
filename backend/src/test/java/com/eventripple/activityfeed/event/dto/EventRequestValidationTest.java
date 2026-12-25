package com.eventripple.activityfeed.event.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class EventRequestValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void acceptsValidEventIncludingUnderscoreType() {
        JsonNode data = mapper.readTree("{\"amount\":12.50}");
        EventRequest request = new EventRequest(
                "evt-1",
                "support",
                "ticket.status_changed",
                "2026-12-25T10:00:00Z",
                "Asha",
                "u-1",
                "T-42",
                data
        );
        assertThat(validator.validate(request)).isEmpty();
    }

    @Test
    void rejectsInvalidTypeFormats() {
        for (String badType : new String[]{"Invoice.created", "invoice", "invoice..created", "_invoice.created", "invoice._created", "invoice.created."}) {
            EventRequest req = new EventRequest(null, "billing", badType, "2026-12-25T10:00:00Z", null, null, null, null);
            Set<ConstraintViolation<EventRequest>> violations = validator.validate(req);
            assertThat(violations).as("type=%s", badType).isNotEmpty();
        }
    }

    @Test
    void rejectsTimestampWithoutOffset() {
        EventRequest req = new EventRequest(null, "billing", "invoice.created", "2026-12-25T10:00:00", null, null, null, null);
        assertThat(validator.validate(req)).isNotEmpty();
    }

    @Test
    void rejectsBlankIdAndNonObjectData() {
        EventRequest blankId = new EventRequest("   ", "billing", "invoice.created", "2026-12-25T10:00:00Z", null, null, null, null);
        assertThat(validator.validate(blankId)).isNotEmpty();

        JsonNode arrayData = mapper.readTree("[1,2,3]");
        EventRequest badData = new EventRequest(null, "billing", "invoice.created", "2026-12-25T10:00:00Z", null, null, null, arrayData);
        assertThat(validator.validate(badData)).isNotEmpty();
    }

    @Test
    void rejectsOverLongFields() {
        assertThat(validator.validate(new EventRequest("x".repeat(129), "billing", "invoice.created", "2026-12-25T10:00:00Z", null, null, null, null))).isNotEmpty();
        assertThat(validator.validate(new EventRequest(null, "x".repeat(65), "invoice.created", "2026-12-25T10:00:00Z", null, null, null, null))).isNotEmpty();
        assertThat(validator.validate(new EventRequest(null, "billing", "a." + "b".repeat(99), "2026-12-25T10:00:00Z", null, null, null, null))).isNotEmpty();
        assertThat(validator.validate(new EventRequest(null, "billing", "invoice.created", "2026-12-25T10:00:00Z", "x".repeat(129), null, null, null))).isNotEmpty();
        assertThat(validator.validate(new EventRequest(null, "billing", "invoice.created", "2026-12-25T10:00:00Z", null, "x".repeat(129), null, null))).isNotEmpty();
        assertThat(validator.validate(new EventRequest(null, "billing", "invoice.created", "2026-12-25T10:00:00Z", null, null, "x".repeat(256), null))).isNotEmpty();
    }
}
