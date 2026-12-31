package com.eventripple.producer.outbox.service;

import com.eventripple.producer.client.AggregatorClient;
import com.eventripple.producer.client.AggregatorClient.PermanentFailure;
import com.eventripple.producer.client.AggregatorClient.Retryable;
import com.eventripple.producer.client.AggregatorClient.Sent;
import com.eventripple.producer.config.ProducerProperties;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProducerOutboxSenderTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-28T10:00:00Z"), ZoneOffset.UTC);

    private PlatformTransactionManager stubTxManager() {
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        return tx;
    }

    @Test
    void scheduledSendSkipsWhenDisabledAndSwallowsTickErrors() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AggregatorClient client = mock(AggregatorClient.class);
        ProducerProperties props = new ProducerProperties();
        props.setSenderEnabled(false);

        ProducerOutboxSender sender = new ProducerOutboxSender(jdbc, client, props, FIXED_CLOCK, stubTxManager());
        sender.scheduledSend();
        verify(jdbc, never()).query(anyString(), any(RowMapper.class), any(), any());

        props.setSenderEnabled(true);
        when(jdbc.query(anyString(), any(RowMapper.class), any(), any()))
                .thenThrow(new RuntimeException("db temporarily down"));
        assertThatCode(sender::scheduledSend).doesNotThrowAnyException();
    }

    @Test
    void handlesSentPermanentFailureAndRetryableStatusesWithBackoff() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AggregatorClient client = mock(AggregatorClient.class);
        ProducerProperties props = new ProducerProperties();
        props.setBaseBackoffSeconds(2);
        props.setMaxBackoffSeconds(10);

        var rowSent = new ProducerOutboxSender.ClaimedOutbox(1L, "e-1", "{}", 0);
        var rowPerm = new ProducerOutboxSender.ClaimedOutbox(2L, "e-2", "{}", 0);
        var row401First = new ProducerOutboxSender.ClaimedOutbox(3L, "e-3", "{}", 0);
        var row401Repeat = new ProducerOutboxSender.ClaimedOutbox(4L, "e-4", "{}", 2);
        var row500 = new ProducerOutboxSender.ClaimedOutbox(5L, "e-5", "{}", 5);

        when(jdbc.query(anyString(), any(RowMapper.class), any(), any()))
                .thenReturn(List.of(rowSent, rowPerm, row401First, row401Repeat, row500));
        when(client.postEvent(anyString()))
                .thenReturn(new Sent(202))
                .thenReturn(new PermanentFailure(400, "x".repeat(1200)))
                .thenReturn(new Retryable(401, "expired", null))
                .thenReturn(new Retryable(401, "still expired", null))
                .thenReturn(new Retryable(500, null, 7L));

        ProducerOutboxSender sender = new ProducerOutboxSender(jdbc, client, props, FIXED_CLOCK, stubTxManager());
        int sent = sender.sendDueBatch();

        assertThat(sent).isEqualTo(1);
        verify(jdbc).update(contains("status = 'SENT'"), eq(1), any(), eq(1L));
        verify(jdbc).update(contains("status = 'FAILED'"), eq(1), eq("x".repeat(1000)), eq(2L));
        verify(jdbc).update(contains("status = 'PENDING'"), eq(1), any(), eq("expired"), eq(3L));
        verify(jdbc).update(contains("status = 'PENDING'"), eq(3), any(), eq("still expired"), eq(4L));
        verify(jdbc).update(contains("status = 'PENDING'"), eq(6), any(), eq(null), eq(5L));

        assertThat(sender.computeDelaySeconds(1, 15L)).isEqualTo(15L);
        assertThat(sender.computeDelaySeconds(1, 0L)).isEqualTo(2L);
        assertThat(sender.computeDelaySeconds(10, null)).isEqualTo(10L);
    }
}
