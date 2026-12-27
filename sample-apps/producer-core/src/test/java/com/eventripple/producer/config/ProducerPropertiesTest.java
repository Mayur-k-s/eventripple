package com.eventripple.producer.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProducerPropertiesTest {

    @Test
    void rejectsBatchTimeoutsExceedingOrMatchingLease() {
        ProducerProperties props = new ProducerProperties();
        props.setSource("billing");
        props.setBatchSize(10);
        props.setConnectTimeoutMs(2000);
        props.setReadTimeoutMs(4000);
        props.setLeaseSeconds(60); // 10 * 6000 = 60000ms == lease -> invalid

        assertThatThrownBy(props::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("strictly less than leaseSeconds");
    }

    @Test
    void acceptsDefaultsSafelyBelowLease() {
        ProducerProperties props = new ProducerProperties();
        props.setSource("billing");
        // Default: 5 * (2000 + 3000) = 25000ms < 60000ms
        assertThatCode(props::validate).doesNotThrowAnyException();
    }
}