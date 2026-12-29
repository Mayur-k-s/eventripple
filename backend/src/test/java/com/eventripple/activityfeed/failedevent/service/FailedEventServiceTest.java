package com.eventripple.activityfeed.failedevent.service;

import com.eventripple.activityfeed.common.ConflictException;
import com.eventripple.activityfeed.common.PageResponse;
import com.eventripple.activityfeed.common.ResourceNotFoundException;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.entity.EventStatus;
import com.eventripple.activityfeed.event.entity.OutboxEntry;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.event.repository.OutboxRepository;
import com.eventripple.activityfeed.failedevent.dto.FailedEventResponse;
import com.eventripple.activityfeed.failedevent.dto.ReplayFailedEventResponse;
import com.eventripple.activityfeed.failedevent.entity.FailedEvent;
import com.eventripple.activityfeed.failedevent.entity.FailedEventStatus;
import com.eventripple.activityfeed.failedevent.mapper.FailedEventMapper;
import com.eventripple.activityfeed.failedevent.repository.FailedEventRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FailedEventServiceTest {

    private final Instant now = Instant.parse("2026-12-27T12:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    @Test
    void recordListAndReplayPaths() {
        FailedEventRepository failedRepo = mock(FailedEventRepository.class);
        ActivityEventRepository eventRepo = mock(ActivityEventRepository.class);
        OutboxRepository outboxRepo = mock(OutboxRepository.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        FailedEventService service = new FailedEventService(
                failedRepo, eventRepo, outboxRepo, new FailedEventMapper(), jdbc, clock);

        ActivityEvent event = new ActivityEvent("billing", "evt-1", "invoice.created",
                "Asha", "u-1", "INV-1", now, null, now);
        event.markFailed("Boom");
        service.recordForEvent(event, "");
        verify(jdbc).update(anyString(), any(), any(), any(), eq("Processing failed"), any());
        service.recordForEvent(event, null);
        verify(jdbc, org.mockito.Mockito.times(2)).update(anyString(), any(), any(), any(), eq("Processing failed"), any());
        service.recordForEvent(event, "Custom");
        verify(jdbc).update(anyString(), any(), any(), any(), eq("Custom"), any());

        service.recordBrokenMessage(null, null);
        service.recordBrokenMessage("bad-payload", "   ");
        service.recordBrokenMessage("bad-2", "Parse error");
        ArgumentCaptor<FailedEvent> captor = ArgumentCaptor.forClass(FailedEvent.class);
        verify(failedRepo, org.mockito.Mockito.times(3)).saveAndFlush(captor.capture());
        assertThat(captor.getAllValues().get(0).getPayload()).isEmpty();
        assertThat(captor.getAllValues().get(0).getReason()).isEqualTo("Malformed DLQ message");
        assertThat(captor.getAllValues().get(1).getPayload()).isEqualTo("bad-payload");
        assertThat(captor.getAllValues().get(1).getReason()).isEqualTo("Malformed DLQ message");
        assertThat(captor.getAllValues().get(2).getReason()).isEqualTo("Parse error");

        FailedEvent row = new FailedEvent(10L, "billing", "evt-1", null, "Boom", now);
        FailedEvent brokenRow = new FailedEvent(null, null, null, "bad", "Malformed", now);
        when(failedRepo.findAllByOrderByFailedAtDescIdDesc(any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(brokenRow)));
        PageResponse<FailedEventResponse> brokenPage = service.list(null, 0, 20);
        assertThat(brokenPage.items().get(0).attempts()).isNull();

        when(failedRepo.findAllByOrderByFailedAtDescIdDesc(any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(row)));
        PageResponse<FailedEventResponse> all = service.list(null, 0, 20);
        assertThat(all.items()).hasSize(1);
        assertThat(service.list(null, 0, 1).items()).hasSize(1);
        assertThat(service.list(null, 0, 100).items()).hasSize(1);

        when(failedRepo.findByStatusOrderByFailedAtDescIdDesc(any(), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(row)));
        assertThat(service.list(FailedEventStatus.FAILED, 0, 20).items()).hasSize(1);

        when(failedRepo.findByIdForUpdate(5L)).thenReturn(Optional.of(row));
        when(eventRepo.findByIdForUpdate(10L)).thenReturn(Optional.of(event));
        ReplayFailedEventResponse replayed = service.replay(5L);
        assertThat(replayed.status()).isEqualTo(FailedEventStatus.REPLAYED);
        assertThat(event.getStatus()).isEqualTo(EventStatus.RECEIVED);
        assertThat(event.getAttempts()).isZero();
        assertThat(event.getFailureReason()).isNull();
        verify(outboxRepo).saveAndFlush(any(OutboxEntry.class));
    }

    @Test
    void enforcesValidationNotFoundAndConflictOnReplay() {
        FailedEventRepository failedRepo = mock(FailedEventRepository.class);
        ActivityEventRepository eventRepo = mock(ActivityEventRepository.class);
        OutboxRepository outboxRepo = mock(OutboxRepository.class);
        FailedEventService service = new FailedEventService(
                failedRepo, eventRepo, outboxRepo, new FailedEventMapper(), mock(JdbcTemplate.class), clock);

        assertThatThrownBy(() -> service.list(null, -1, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list(null, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list(null, 0, 101)).isInstanceOf(IllegalArgumentException.class);

        when(failedRepo.findByIdForUpdate(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.replay(99L)).isInstanceOf(ResourceNotFoundException.class);

        FailedEvent broken = new FailedEvent(null, null, null, "bad", "malformed", now);
        when(failedRepo.findByIdForUpdate(1L)).thenReturn(Optional.of(broken));
        assertThatThrownBy(() -> service.replay(1L)).isInstanceOf(ConflictException.class);

        FailedEvent already = new FailedEvent(10L, "billing", "evt-1", null, "Boom", now);
        already.markReplayed(now);
        when(failedRepo.findByIdForUpdate(2L)).thenReturn(Optional.of(already));
        assertThatThrownBy(() -> service.replay(2L)).isInstanceOf(ConflictException.class);

        FailedEvent missingEvent = new FailedEvent(77L, "billing", "evt-77", null, "Boom", now);
        when(failedRepo.findByIdForUpdate(3L)).thenReturn(Optional.of(missingEvent));
        when(eventRepo.findByIdForUpdate(77L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.replay(3L)).isInstanceOf(ResourceNotFoundException.class);
    }
}
