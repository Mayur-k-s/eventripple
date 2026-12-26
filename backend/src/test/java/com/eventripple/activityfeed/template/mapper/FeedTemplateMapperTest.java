package com.eventripple.activityfeed.template.mapper;

import com.eventripple.activityfeed.template.dto.FeedTemplateResponse;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class FeedTemplateMapperTest {

    private final FeedTemplateMapper mapper = new FeedTemplateMapper();

    @Test
    void mapsEntityFieldsToResponse() {
        Instant now = Instant.parse("2026-12-26T10:00:00.000Z");
        FeedTemplate entity = new FeedTemplate("invoice.created", "{{actor}} created {{subject}}", "File", true, now);

        FeedTemplateResponse response = mapper.toResponse(entity);

        assertThat(response.eventType()).isEqualTo("invoice.created");
        assertThat(response.template()).isEqualTo("{{actor}} created {{subject}}");
        assertThat(response.icon()).isEqualTo("File");
        assertThat(response.notable()).isTrue();
        assertThat(response.version()).isZero();
        assertThat(response.updatedAt()).isEqualTo(now);
    }
}
