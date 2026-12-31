package com.eventripple.producer.common;

import ch.qos.logback.classic.pattern.MessageConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

/**
 * Logback converter that redacts secrets from formatted log messages.
 */
public class ProducerRedactingMessageConverter extends MessageConverter {

    @Override
    public String convert(ILoggingEvent event) {
        return ProducerLogRedactor.redact(super.convert(event));
    }
}
