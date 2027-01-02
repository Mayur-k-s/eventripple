package com.eventripple.producer.common;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ProducerRequestIdFilterTest {

    private final ProducerRequestIdFilter filter = new ProducerRequestIdFilter();

    @Test
    void reusesValidIncomingRequestIdAndClearsMdc() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/records");
        req.addHeader(ProducerRequestIdFilter.HEADER_NAME, "sample-req-42");
        MockHttpServletResponse res = new MockHttpServletResponse();
        AtomicReference<String> seen = new AtomicReference<>();

        filter.doFilter(req, res, (request, response) -> seen.set(MDC.get(ProducerRequestIdFilter.MDC_KEY)));

        assertThat(seen.get()).isEqualTo("sample-req-42");
        assertThat(res.getHeader(ProducerRequestIdFilter.HEADER_NAME)).isEqualTo("sample-req-42");
        assertThat(MDC.get(ProducerRequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void generatesUuidWhenMissingOrUnsafe() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/records");
        req.addHeader(ProducerRequestIdFilter.HEADER_NAME, "bad header\r\n");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertThat(res.getHeader(ProducerRequestIdFilter.HEADER_NAME)).isNotBlank().matches("^[0-9a-f-]{36}$");
        assertThat(MDC.get(ProducerRequestIdFilter.MDC_KEY)).isNull();
    }
}
