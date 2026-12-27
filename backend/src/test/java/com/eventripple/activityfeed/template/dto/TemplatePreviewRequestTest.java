package com.eventripple.activityfeed.template.dto;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class TemplatePreviewRequestTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void validatesDataObjectAndOccurredAtTimestamp() {
        TemplatePreviewRequest valid = new TemplatePreviewRequest(
                "billing", "invoice.created", "2026-12-27T10:00:00Z", "Asha", "u-1", "INV-1",
                mapper.readTree("{\"amount\":10}"));
        assertThat(valid.isDataObjectOrNull()).isTrue();
        assertThat(valid.isOccurredAtValidOffsetTimestamp()).isTrue();

        TemplatePreviewRequest nulls = new TemplatePreviewRequest(null, null, null, null, null, null, null);
        assertThat(nulls.isDataObjectOrNull()).isTrue();
        assertThat(nulls.isOccurredAtValidOffsetTimestamp()).isTrue();

        TemplatePreviewRequest blankAndNullNode = new TemplatePreviewRequest(
                null, null, "   ", null, null, null, mapper.nullNode());
        assertThat(blankAndNullNode.isDataObjectOrNull()).isTrue();
        assertThat(blankAndNullNode.isOccurredAtValidOffsetTimestamp()).isTrue();

        TemplatePreviewRequest invalid = new TemplatePreviewRequest(
                null, null, "not-a-date", null, null, null, mapper.readTree("[1,2]"));
        assertThat(invalid.isDataObjectOrNull()).isFalse();
        assertThat(invalid.isOccurredAtValidOffsetTimestamp()).isFalse();
    }
}
