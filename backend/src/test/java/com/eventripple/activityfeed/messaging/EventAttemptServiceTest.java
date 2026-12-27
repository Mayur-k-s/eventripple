package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.config.MessagingProperties;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.entity.EventStatus;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.failedevent.service.FailedEventService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EventAttemptServiceTest {

    @Test
    void handlesMissingTerminalRetryAndExhaustedEvents() {
        ActivityEventRepository repo = mock(ActivityEventRepository.class);
        FailedEventService failedService = mock(FailedEventService.class);
        MessagingProperties props = new MessagingProperties();
        props.setMaxAttempts(2);
        EventAttemptService service = new EventAttemptService(repo, failedService, props);

        when(repo.findByIdForUpdate(1L)).thenReturn(Optional.empty());
        assertThat(service.recordFailure(1L, new RuntimeException("x")).alreadyTerminal()).isTrue();

        ActivityEvent processed = new ActivityEvent("b", "e1", "a.b", null, null, "s",
                Instant.now(), null, Instant.now());
        processed.markProcessed();
        when(repo.findByIdForUpdate(2L)).thenReturn(Optional.of(processed));
        assertThat(service.recordFailure(2L, new RuntimeException("x"))).isEqualTo(
                new EventAttemptService.AttemptOutcome(0, false, true));

        ActivityEvent event = new ActivityEvent("b", "e2", "a.b", null, null, "s",
                Instant.now(), null, Instant.now());
        when(repo.findByIdForUpdate(3L)).thenReturn(Optional.of(event));

        EventAttemptService.AttemptOutcome first = service.recordFailure(3L, new IllegalStateException("first"));
        assertThat(first.attempts()).isEqualTo(1);
        assertThat(first.markedFailed()).isFalse();
        assertThat(first.alreadyTerminal()).isFalse();
        verify(failedService, never()).recordForEvent(any(), any());

        EventAttemptService.AttemptOutcome second = service.recordFailure(3L, new IllegalStateException("second"));
        assertThat(second.attempts()).isEqualTo(2);
        assertThat(second.markedFailed()).isTrue();
        assertThat(event.getStatus()).isEqualTo(EventStatus.FAILED);
        assertThat(event.getFailureReason()).contains("IllegalStateException: second");
        verify(failedService).recordForEvent(eq(event), eq("IllegalStateException: second"));
    }
}
