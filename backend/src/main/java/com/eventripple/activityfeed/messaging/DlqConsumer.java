package com.eventripple.activityfeed.messaging;

import com.eventripple.activityfeed.config.RabbitConfig;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.event.entity.EventStatus;
import com.eventripple.activityfeed.event.repository.ActivityEventRepository;
import com.eventripple.activityfeed.failedevent.service.FailedEventService;
import com.eventripple.activityfeed.observability.EventRippleMetrics;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
@ConditionalOnProperty(name = "eventripple.messaging.dlq-consumer-enabled", havingValue = "true", matchIfMissing = true)
public class DlqConsumer {

    private static final Logger log = LoggerFactory.getLogger(DlqConsumer.class);
    static final String DELIVERY_LIMIT_REASON = "Exceeded RabbitMQ delivery limit (dead-lettered)";
    static final String BROKEN_MESSAGE_REASON = "Malformed/unparseable message received in DLQ";
    static final String RECORDED_HEADER = "x-failed-event-recorded";

    private final ActivityEventRepository activityEventRepository;
    private final FailedEventService failedEventService;
    private final ConfirmedRabbitPublisher publisher;
    private final EventRippleMetrics metrics;
    private final TransactionTemplate txTemplate;

    public DlqConsumer(
            ActivityEventRepository activityEventRepository,
            FailedEventService failedEventService,
            ConfirmedRabbitPublisher publisher,
            EventRippleMetrics metrics,
            PlatformTransactionManager transactionManager
    ) {
        this.activityEventRepository = activityEventRepository;
        this.failedEventService = failedEventService;
        this.publisher = publisher;
        this.metrics = metrics;
        this.txTemplate = new TransactionTemplate(transactionManager);
        this.txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @RabbitListener(queues = RabbitConfig.DLQ_QUEUE)
    public void onDeadLetter(Message message, Channel channel) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        String contentType = message.getMessageProperties().getContentType();
        byte[] rawBody = message.getBody();
        String bodyText = new String(rawBody, StandardCharsets.UTF_8).trim();
        boolean alreadyRecorded = Boolean.TRUE.equals(message.getMessageProperties().getHeader(RECORDED_HEADER));

        Long parsedEventId = parseEventId(bodyText);
        String mdcId = parsedEventId != null ? Long.toString(parsedEventId) : "invalid";

        try (var _ = MDC.putCloseable("eventId", mdcId)) {
            boolean recordedBroken = alreadyRecorded;
            if (parsedEventId != null) {
                try {
                    markFailedIfReceived(parsedEventId);
                } catch (Exception dbEx) {
                    log.warn("DLQ consumer could not update eventId={}; delaying retry to avoid tight loop: {}",
                            parsedEventId, dbEx.getClass().getSimpleName());
                    delayOrNackRequeue(rawBody, contentType, deliveryTag, channel, false);
                    return;
                }
            } else {
                log.warn("DLQ received unparseable message; recording in failed_event and parking for inspection");
                if (!alreadyRecorded) {
                    try {
                        failedEventService.recordBrokenMessage(bodyText, BROKEN_MESSAGE_REASON);
                        recordedBroken = true;
                    } catch (Exception dbEx) {
                        log.warn("DLQ consumer could not record broken message; delaying retry to avoid tight loop: {}",
                                dbEx.getClass().getSimpleName());
                        delayOrNackRequeue(rawBody, contentType, deliveryTag, channel, false);
                        return;
                    }
                }
            }

            boolean parked = publisher.publishRawAndConfirm(
                    RabbitConfig.DLX_EXCHANGE,
                    RabbitConfig.DLQ_PARKING_ROUTING_KEY,
                    rawBody,
                    contentType
            );
            if (parked) {
                metrics.recordDlqMessage();
                channel.basicAck(deliveryTag, false);
            } else {
                log.warn("DLQ parking publish not confirmed; delaying retry to avoid tight loop");
                delayOrNackRequeue(rawBody, contentType, deliveryTag, channel, recordedBroken);
            }
        }
    }

    private void delayOrNackRequeue(
            byte[] rawBody,
            String contentType,
            long deliveryTag,
            Channel channel,
            boolean markRecordedHeader
    ) throws IOException {
        boolean delayed = markRecordedHeader
                ? publisher.publishRawAndConfirmWithHeader(
                        RabbitConfig.DLX_EXCHANGE,
                        RabbitConfig.DLQ_RETRY_ROUTING_KEY,
                        rawBody,
                        contentType,
                        RECORDED_HEADER,
                        Boolean.TRUE
                )
                : publisher.publishRawAndConfirm(
                        RabbitConfig.DLX_EXCHANGE,
                        RabbitConfig.DLQ_RETRY_ROUTING_KEY,
                        rawBody,
                        contentType
                );
        if (delayed) {
            channel.basicAck(deliveryTag, false);
        } else {
            channel.basicNack(deliveryTag, false, true);
        }
    }

    private void markFailedIfReceived(long eventId) {
        txTemplate.executeWithoutResult(status -> {
            ActivityEvent event = activityEventRepository.findByIdForUpdate(eventId).orElse(null);
            if (event == null) {
                return;
            }
            if (event.getStatus() == EventStatus.RECEIVED) {
                event.markFailed(DELIVERY_LIMIT_REASON);
                failedEventService.recordForEvent(event, DELIVERY_LIMIT_REASON);
                log.warn("Marked eventId={} FAILED after delivery-limit dead-letter", eventId);
            }
        });
    }

    private Long parseEventId(String text) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
