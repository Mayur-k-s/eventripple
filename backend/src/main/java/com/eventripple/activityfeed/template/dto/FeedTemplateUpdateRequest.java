package com.eventripple.activityfeed.template.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@JsonIgnoreProperties(ignoreUnknown = true)
public record FeedTemplateUpdateRequest(
        @NotBlank(message = "is required")
        @Size(max = 100, message = "must be at most 100 characters")
        @Pattern(
                regexp = "^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$",
                message = "must be lowercase dotted segments such as invoice.created or ticket.status_changed"
        )
        String eventType,

        @NotBlank(message = "is required")
        @Size(max = 500, message = "must be at most 500 characters")
        String template,

        @Size(max = 32, message = "must be at most 32 characters")
        String icon,

        boolean notable,

        @NotNull(message = "is required")
        Long version
) {
}
