package com.eventripple.activityfeed.template.dto;

import com.eventripple.activityfeed.common.ValidEventType;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@JsonIgnoreProperties(ignoreUnknown = true)
@Schema(description = "Preview request for an unsaved template and sample event")
public record TemplateDraftPreviewRequest(
        @Schema(example = "invoice.paid")
        @Size(max = 100, message = "must be at most 100 characters")
        @ValidEventType
        String eventType,

        @Schema(example = "Payment of {{data.amount|money:data.currency}} received from {{subject}}")
        @NotBlank(message = "is required")
        @Size(max = 500, message = "must be at most 500 characters")
        String template,

        @Schema(example = "CreditCard")
        @Size(max = 32, message = "must be at most 32 characters")
        String icon,

        @Schema(example = "true")
        boolean notable,

        @NotNull(message = "is required")
        @Valid
        TemplatePreviewRequest sample
) {
}
