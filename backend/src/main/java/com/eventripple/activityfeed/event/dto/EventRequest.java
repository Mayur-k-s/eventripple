package com.eventripple.activityfeed.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

@JsonIgnoreProperties(ignoreUnknown = true)
public record EventRequest(
        @Size(max = 128, message = "must be at most 128 characters")
        @Pattern(regexp = "^.*\\S.*$", message = "must not be blank when provided")
        String id,

        @NotBlank(message = "is required")
        @Size(max = 64, message = "must be at most 64 characters")
        String source,

        @NotBlank(message = "is required")
        @Size(max = 100, message = "must be at most 100 characters")
        @Pattern(
                regexp = "^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$",
                message = "must be lowercase dotted segments such as invoice.created or ticket.status_changed"
        )
        String type,

        @NotBlank(message = "is required")
        String occurredAt,

        @Size(max = 128, message = "must be at most 128 characters")
        String actor,

        @Size(max = 128, message = "must be at most 128 characters")
        String actorId,

        @Size(max = 255, message = "must be at most 255 characters")
        String subject,

        JsonNode data
) {
    @AssertTrue(message = "must be a JSON object")
    public boolean isDataObjectOrNull() {
        return data == null || data.isNull() || data.isObject();
    }

    @AssertTrue(message = "must be a valid ISO-8601 timestamp with offset")
    public boolean isOccurredAtValidOffsetTimestamp() {
        if (occurredAt == null || occurredAt.isBlank()) {
            return true;
        }
        try {
            OffsetDateTime.parse(occurredAt);
            return true;
        } catch (DateTimeParseException ex) {
            return false;
        }
    }
}
