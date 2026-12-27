package com.eventripple.activityfeed.notify.service;

import com.eventripple.activityfeed.common.PageResponse;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.notify.dto.NotificationResponse;
import com.eventripple.activityfeed.notify.entity.NotificationDelivery;
import com.eventripple.activityfeed.notify.entity.NotificationStatus;
import com.eventripple.activityfeed.notify.mapper.NotificationMapper;
import com.eventripple.activityfeed.notify.repository.NotificationDeliveryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationServiceTest {

    @Test
    void listsAllAndFilteredNotificationsAndValidatesBounds() {
        NotificationDeliveryRepository repo = mock(NotificationDeliveryRepository.class);
        NotificationService service = new NotificationService(repo, new NotificationMapper());

        ActivityEvent event = mock(ActivityEvent.class);
        when(event.getId()).thenReturn(1L);
        when(event.getSource()).thenReturn("billing");
        when(event.getType()).thenReturn("invoice.paid");

        NotificationDelivery delivery = mock(NotificationDelivery.class);
        when(delivery.getId()).thenReturn(5L);
        when(delivery.getEvent()).thenReturn(event);
        when(delivery.getMessage()).thenReturn("Paid");
        when(delivery.getStatus()).thenReturn(NotificationStatus.PENDING);
        when(delivery.getAttempts()).thenReturn(0);
        when(delivery.getNextAttemptAt()).thenReturn(Instant.parse("2026-12-27T12:00:00Z"));

        when(repo.findAllByOrderByIdDesc(any(PageRequest.class))).thenReturn(new PageImpl<>(List.of(delivery)));
        when(repo.findByStatusOrderByIdDesc(any(), any(PageRequest.class))).thenReturn(new PageImpl<>(List.of(delivery)));

        PageResponse<NotificationResponse> all = service.list(null, 0, 20);
        assertThat(all.items()).hasSize(1);
        assertThat(all.items().get(0).eventSource()).isEqualTo("billing");
        assertThat(service.list(null, 0, 1).items()).hasSize(1);
        assertThat(service.list(null, 0, 100).items()).hasSize(1);

        PageResponse<NotificationResponse> filtered = service.list(NotificationStatus.PENDING, 0, 10);
        assertThat(filtered.items()).hasSize(1);
        org.mockito.Mockito.verify(repo).findByStatusOrderByIdDesc(NotificationStatus.PENDING, PageRequest.of(0, 10));

        assertThatThrownBy(() -> service.list(null, -1, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list(null, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list(null, 0, 101)).isInstanceOf(IllegalArgumentException.class);
    }
}
