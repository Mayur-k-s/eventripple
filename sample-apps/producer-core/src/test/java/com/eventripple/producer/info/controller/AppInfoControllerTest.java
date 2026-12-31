package com.eventripple.producer.info.controller;

import com.eventripple.producer.config.ProducerProperties;
import com.eventripple.producer.info.dto.AppInfoResponse;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AppInfoControllerTest {

    @Test
    void mapsKnownSourcesToDisplayNames() {
        assertThat(fetch("billing")).isEqualTo(new AppInfoResponse("billing", "Billing"));
        assertThat(fetch("crm")).isEqualTo(new AppInfoResponse("crm", "CRM"));
        assertThat(fetch("support")).isEqualTo(new AppInfoResponse("support", "Support"));
        assertThat(fetch("mail")).isEqualTo(new AppInfoResponse("mail", "Mail"));
        assertThat(fetch("hr")).isEqualTo(new AppInfoResponse("hr", "HR"));
        assertThat(fetch("warehouse")).isEqualTo(new AppInfoResponse("warehouse", "Warehouse"));
    }

    private AppInfoResponse fetch(String source) {
        ProducerProperties props = new ProducerProperties();
        props.setSource(source);
        return new AppInfoController(props).getAppInfo();
    }
}
