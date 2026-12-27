package com.eventripple.activityfeed.event.service;

import com.eventripple.activityfeed.event.dto.EventAcceptedResponse;
import com.eventripple.activityfeed.event.dto.EventRequest;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.entity.EventStatus;
import com.eventripple.activityfeed.event.mapper.EventMapper;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.event.repository.OutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.json.JsonMapper;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EventIngestServiceUnitTest {

    private final Instant now = Instant.parse("2026-12-27T12:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void ingestsValidEventRejectsFutureAndHandlesDuplicatesAndDeadlocks() {
        ActivityEventRepository eventRepo = mock(ActivityEventRepository.class);
        OutboxRepository outboxRepo = mock(OutboxRepository.class);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        EventIngestService service = new EventIngestService(
                eventRepo, outboxRepo, new EventMapper(), new EventIdHasher(), clock, tx);

        // Future timestamp (> 5m ahead) rejected.
        EventRequest futureReq = new EventRequest("e-fut", "billing", "invoice.created",
                "2026-12-27T12:05:01Z", "Asha", "u-1", "INV-1", null);
        assertThatThrownBy(() -> service.ingest(futureReq)).isInstanceOf(IllegalArgumentException.class);

        // Happy path without id hashes externalId.
        EventRequest noIdReq = new EventRequest(null, "billing", "invoice.created",
                "2026-12-27T12:00:00Z", "Asha", "u-1", "INV-1", mapper.readTree("{\"amount\":10}"));
        when(eventRepo.saveAndFlush(any(ActivityEvent.class))).thenAnswer(inv -> inv.getArgument(0));
        EventAcceptedResponse ok = service.ingest(noIdReq);
        assertThat(ok.status()).isEqualTo(EventStatus.RECEIVED);

        // Duplicate matching constraint returns existing row (both same & differing payload).
        EventRequest dupReq = new EventRequest("evt-dup", "billing", "invoice.created",
                "2026-12-27T12:00:00Z", "Asha", "u-1", "INV-1", mapper.readTree("{\"amount\":10}"));
        SQLException dupKey = new SQLException("Duplicate entry for 'activity_event.uq_activity_event_source_external_id'", "23000", 1062);
        when(eventRepo.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup", dupKey));
        ActivityEvent existing = new ActivityEvent("billing", "evt-dup", "invoice.created",
                "Asha", "u-1", "INV-1", now, "{\"amount\":10}", now);
        when(eventRepo.findBySourceAndExternalId("billing", "evt-dup")).thenReturn(Optional.of(existing));
        assertThat(service.ingest(dupReq).status()).isEqualTo(EventStatus.RECEIVED);

        // Duplicate with different payload still returns existing row.
        EventRequest diffReq = new EventRequest("evt-dup", "billing", "invoice.created",
                "2026-12-27T12:00:00Z", "Other", "u-1", "INV-1", mapper.readTree("{\"amount\":10}"));
        assertThat(service.ingest(diffReq).status()).isEqualTo(EventStatus.RECEIVED);

        // Duplicate when existing row missing throws IllegalStateException.
        when(eventRepo.findBySourceAndExternalId("billing", "evt-dup")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.ingest(dupReq)).isInstanceOf(IllegalStateException.class);

        // Non-matching unique constraint rethrows.
        SQLException otherDup = new SQLException("Duplicate entry for 'other_key'", "23000", 1062);
        doThrow(new DataIntegrityViolationException("other", otherDup)).when(eventRepo).saveAndFlush(any());
        assertThatThrownBy(() -> service.ingest(dupReq)).isInstanceOf(DataIntegrityViolationException.class);

        // Deadlock retries and succeeds on attempt 2.
        clearInvocations(eventRepo);
        SQLException deadlock = new SQLException("Deadlock found", "40001", 1213);
        doThrow(new TransientDataAccessResourceException("dl", deadlock))
                .doAnswer(inv -> inv.getArgument(0))
                .when(eventRepo).saveAndFlush(any());
        assertThat(service.ingest(dupReq).status()).isEqualTo(EventStatus.RECEIVED);
        verify(eventRepo, times(2)).saveAndFlush(any());

        // Non-deadlock DataAccessException rethrows immediately.
        doThrow(new TransientDataAccessResourceException("other", new SQLException("x", "HY000", 9999)))
                .when(eventRepo).saveAndFlush(any());
        assertThatThrownBy(() -> service.ingest(dupReq)).isInstanceOf(TransientDataAccessResourceException.class);
    }
}
