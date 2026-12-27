package com.eventripple.activityfeed.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

@JsonIgnoreProperties(ignoreUnknown = true)
@Schema(description = "Incoming activity event payload")
public record EventRequest(
        @Schema(example = "evt-inv-104", description = "Optional sender event id (SHA-256 derived if omitted)")
        @Size(max = 128, message = "must be at most 128 characters")
        @Pattern(regexp = "^.*\\S.*$", message = "must not be blank when provided")
        String id,

        @Schema(example = "billing")
        @NotBlank(message = "is required")
        @Size(max = 64, message = "must be at most 64 characters")
        String source,

        @Schema(example = "invoice.created")
        @NotBlank(message = "is required")
        @Size(max = 100, message = "must be at most 100 characters")
        @Pattern(
                regexp = "^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$",
                message = "must be lowercase dotted segments such as invoice.created or ticket.status_changed"
        )
        String type,

        @Schema(example = "2026-12-27T15:30:00.123+05:30")
        @NotBlank(message = "is required")
        String occurredAt,

        @Schema(example = "Asha Rao")
        @Size(max = 128, message = "must be at most 128 characters")
        String actor,

        @Schema(example = "u-1")
        @Size(max = 128, message = "must be at most 128 characters")
        String actorId,

        @Schema(example = "INV-104")
        @Size(max = 255, message = "must be at most 255 characters")
        String subject,

        @Schema(example = "{\"amount\": 12000.50, \"currency\": \"INR\"}")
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
