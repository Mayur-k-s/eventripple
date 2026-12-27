package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.config.MessagingProperties;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class ConfirmedRabbitPublisherTest {

    @Test
    void handlesAckNackReturnedExpiredDeadlineAndExceptions() {
        RabbitTemplate template = mock(RabbitTemplate.class);
        MessagingProperties props = new MessagingProperties();
        props.setConfirmTimeoutMs(500);
        ConfirmedRabbitPublisher publisher = new ConfirmedRabbitPublisher(template, props);

        // Acked, not returned -> true
        CorrelationData acked = new CorrelationData("1");
        acked.getFuture().complete(new CorrelationData.Confirm(true, null));
        long futureDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        assertThat(publisher.awaitConfirm(acked, futureDeadline)).isTrue();

        // Expired deadline -> false
        assertThat(publisher.awaitConfirm(acked, System.nanoTime() - 1)).isFalse();

        // Nacked -> false
        CorrelationData nacked = new CorrelationData("2");
        nacked.getFuture().complete(new CorrelationData.Confirm(false, "err"));
        assertThat(publisher.awaitConfirm(nacked, futureDeadline)).isFalse();

        // Null confirm -> false
        CorrelationData nullConfirm = new CorrelationData("3");
        nullConfirm.getFuture().complete(null);
        assertThat(publisher.awaitConfirm(nullConfirm, futureDeadline)).isFalse();

        // Acked but returned (unroutable) -> false
        CorrelationData returned = new CorrelationData("4");
        returned.setReturned(new ReturnedMessage(
                new Message("x".getBytes(StandardCharsets.UTF_8), new MessageProperties()),
                312, "NO_ROUTE", "ex", "rk"));
        returned.getFuture().complete(new CorrelationData.Confirm(true, null));
        assertThat(publisher.awaitConfirm(returned, futureDeadline)).isFalse();

        // Failed future -> false
        CorrelationData failed = new CorrelationData("5");
        failed.getFuture().completeExceptionally(new RuntimeException("boom"));
        assertThat(publisher.awaitConfirm(failed, futureDeadline)).isFalse();

        // publishAndConfirm happy path + exception path
        doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(3);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(template).send(eq("ex"), eq("rk"), any(Message.class), any(CorrelationData.class));
        assertThat(publisher.publishAndConfirm("ex", "rk", 42L)).isTrue();
        assertThat(publisher.publishRawAndConfirm("ex", "rk", "raw".getBytes(StandardCharsets.UTF_8), null)).isTrue();
        assertThat(publisher.publishRawAndConfirmWithHeader(
                "ex", "rk", "raw".getBytes(StandardCharsets.UTF_8), "text/plain", "x-hdr", true)).isTrue();
        assertThat(publisher.publishRawAndConfirmWithHeader(
                "ex", "rk", "raw".getBytes(StandardCharsets.UTF_8), null, null, null)).isTrue();

        doThrow(new RuntimeException("broker down"))
                .when(template).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        assertThat(publisher.publishAndConfirm("ex", "rk", 42L)).isFalse();
        assertThat(publisher.publishRawAndConfirm("ex", "rk", "raw".getBytes(StandardCharsets.UTF_8), "text/plain")).isFalse();
        assertThat(publisher.publishRawAndConfirmWithHeader(
                "ex", "rk", "raw".getBytes(StandardCharsets.UTF_8), "text/plain", "x-hdr", true)).isFalse();
    }

    @Test
    void clearsAndReturnsFalseWhenInterruptedWhileAwaitingConfirm() {
        MessagingProperties props = new MessagingProperties();
        ConfirmedRabbitPublisher publisher = new ConfirmedRabbitPublisher(mock(RabbitTemplate.class), props);
        CorrelationData pending = new CorrelationData("int");
        Thread.currentThread().interrupt();
        try {
            assertThat(publisher.awaitConfirm(pending, System.nanoTime() + TimeUnit.SECONDS.toNanos(5))).isFalse();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
