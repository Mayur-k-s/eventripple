package com.eventripple.activityfeed.event.mapper;

import com.eventripple.activityfeed.event.dto.EventAcceptedResponse;
import com.eventripple.activityfeed.event.dto.EventRequest;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.entity.EventStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class EventMapperTest {

    private final EventMapper mapper = new EventMapper();

    @Test
    void mapsRequestToEntityAndBackToAcceptedResponse() {
        EventRequest request = new EventRequest(
                "evt-1",
                "billing",
                "invoice.created",
                "2026-12-25T15:30:00.123+05:30",
                "Asha",
                "u-1",
                "INV-104",
                null
        );
        Instant occurredAt = Instant.parse("2026-12-25T10:00:00.123Z");
        Instant receivedAt = Instant.parse("2026-12-25T10:00:01.000Z");

        ActivityEvent entity = mapper.toEntity(request, "evt-1", occurredAt, "{\"amount\":10.50}", receivedAt);

        assertThat(entity.getSource()).isEqualTo("billing");
        assertThat(entity.getExternalId()).isEqualTo("evt-1");
        assertThat(entity.getType()).isEqualTo("invoice.created");
        assertThat(entity.getActor()).isEqualTo("Asha");
        assertThat(entity.getActorId()).isEqualTo("u-1");
        assertThat(entity.getSubject()).isEqualTo("INV-104");
        assertThat(entity.getOccurredAt()).isEqualTo(occurredAt);
        assertThat(entity.getReceivedAt()).isEqualTo(receivedAt);
        assertThat(entity.getData()).isEqualTo("{\"amount\":10.50}");
        assertThat(entity.getStatus()).isEqualTo(EventStatus.RECEIVED);
        assertThat(entity.getAttempts()).isZero();

        EventAcceptedResponse response = mapper.toAcceptedResponse(entity);
        assertThat(response.status()).isEqualTo(EventStatus.RECEIVED);
    }
}
