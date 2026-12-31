package com.eventripple.producer.common;

import ch.qos.logback.classic.pattern.ExtendedThrowableProxyConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

/**
 * Logback converter that preserves full stack traces and causes while redacting secrets.
 */
public class ProducerRedactingThrowableProxyConverter extends ExtendedThrowableProxyConverter {

    @Override
    public String convert(ILoggingEvent event) {
        return ProducerLogRedactor.redact(super.convert(event));
    }
}
