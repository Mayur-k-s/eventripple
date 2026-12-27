package com.eventripple.activityfeed.template.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@JsonIgnoreProperties(ignoreUnknown = true)
public record FeedTemplateRequest(
        @Schema(example = "invoice.paid")
        @NotBlank(message = "is required")
        @Size(max = 100, message = "must be at most 100 characters")
        @Pattern(
                regexp = "^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$",
                message = "must be lowercase dotted segments such as invoice.created or ticket.status_changed"
        )
        String eventType,

        @Schema(example = "{{actor|title}} paid {{subject}} ({{data.amount|money:data.currency}})")
        @NotBlank(message = "is required")
        @Size(max = 500, message = "must be at most 500 characters")
        String template,

        @Schema(example = "CreditCard")
        @Size(max = 32, message = "must be at most 32 characters")
        String icon,

        @Schema(example = "true")
        boolean notable
) {
}
