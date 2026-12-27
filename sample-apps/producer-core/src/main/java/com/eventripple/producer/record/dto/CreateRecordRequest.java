package com.eventripple.producer.record.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

public record CreateRecordRequest(
        @NotBlank @Size(max = 100) String type,
        @NotBlank @Size(max = 255) String subject,
        @Size(max = 128) String actor,
        @Size(max = 128) String actorId,
        String occurredAt,
        JsonNode data
) {
}