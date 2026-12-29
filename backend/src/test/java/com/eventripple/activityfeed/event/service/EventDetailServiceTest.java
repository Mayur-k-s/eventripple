package com.eventripple.activityfeed.event.service;

import com.eventripple.activityfeed.common.ResourceNotFoundException;
import com.eventripple.activityfeed.event.dto.EventDetailResponse;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.notify.entity.NotificationDelivery;
import com.eventripple.activityfeed.notify.entity.NotificationStatus;
import com.eventripple.activityfeed.notify.repository.NotificationDeliveryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EventDetailServiceTest {

    private final ActivityEventRepository eventRepository = mock(ActivityEventRepository.class);
    private final NotificationDeliveryRepository deliveryRepository = mock(NotificationDeliveryRepository.class);
    private final EventDetailService service = new EventDetailService(
            eventRepository,
            deliveryRepository,
            JsonMapper.builder().build()
    );

    @Test
    void returnsSensitiveFieldsForAdminAndOmitsThemForUser() {
        ActivityEvent event = new ActivityEvent(
                "billing",
                "evt-1",
                "payment.received",
                "Asha",
                "u-1",
                "Acme",
                Instant.parse("2026-12-28T10:00:00Z"),
                "{\"amount\":12000,\"currency\":\"INR\"}",
                Instant.parse("2026-12-28T10:00:01Z")
        );
        ReflectionTestUtils.setField(event, "id", 10L);
        event.markFailed("Webhook timeout");

        NotificationDelivery delivery = mock(NotificationDelivery.class);
        when(delivery.getStatus()).thenReturn(NotificationStatus.FAILED);
        when(delivery.getAttempts()).thenReturn(5);
        when(delivery.getNextAttemptAt()).thenReturn(Instant.parse("2026-12-28T10:00:02Z"));
        when(delivery.getSentAt()).thenReturn(null);
        when(delivery.getLastError()).thenReturn("HTTP 500");

        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(deliveryRepository.findByEventId(10L)).thenReturn(Optional.of(delivery));

        EventDetailResponse adminView = service.getById(10L, true);
        assertThat(adminView.id()).isEqualTo(10L);
        assertThat(adminView.failureReason()).isEqualTo("Webhook timeout");
        assertThat(adminView.data().get("amount").asInt()).isEqualTo(12000);
        assertThat(adminView.notification().lastError()).isEqualTo("HTTP 500");

        EventDetailResponse userView = service.getById(10L, false);
        assertThat(userView.id()).isEqualTo(10L);
        assertThat(userView.failureReason()).isNull();
        assertThat(userView.data()).isNull();
        assertThat(userView.notification()).isNotNull();
        assertThat(userView.notification().status()).isEqualTo(NotificationStatus.FAILED);
        assertThat(userView.notification().attempts()).isEqualTo(5);
        assertThat(userView.notification().lastError()).isNull();
    }

    @Test
    void handlesMissingDataAndMissingNotificationAndNotFound() {
        ActivityEvent event = new ActivityEvent(
                "crm",
                "evt-2",
                "customer.added",
                "Rohan",
                null,
                "Acme",
                Instant.parse("2026-12-28T10:00:00Z"),
                "   ",
                Instant.parse("2026-12-28T10:00:01Z")
        );
        ReflectionTestUtils.setField(event, "id", 20L);
        when(eventRepository.findById(20L)).thenReturn(Optional.of(event));
        when(deliveryRepository.findByEventId(20L)).thenReturn(Optional.empty());

        EventDetailResponse res = service.getById(20L, true);
        assertThat(res.data()).isNull();
        assertThat(res.notification()).isNull();

        when(eventRepository.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getById(99L, true))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void handlesNullDataForAdmin() {
        ActivityEvent event = new ActivityEvent(
                "support",
                "evt-3",
                "ticket.opened",
                "Neha",
                null,
                "TKT-1",
                Instant.parse("2026-12-28T10:00:00Z"),
                null,
                Instant.parse("2026-12-28T10:00:01Z")
        );
        ReflectionTestUtils.setField(event, "id", 30L);
        when(eventRepository.findById(30L)).thenReturn(Optional.of(event));
        when(deliveryRepository.findByEventId(30L)).thenReturn(Optional.empty());

        assertThat(service.getById(30L, true).data()).isNull();
    }
}
