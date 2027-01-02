package com.eventripple.activityfeed.common;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void reusesValidIncomingRequestIdAndClearsMdc() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/feed");
        req.addHeader(RequestIdFilter.HEADER_NAME, "req-123.abc_456");
        MockHttpServletResponse res = new MockHttpServletResponse();
        AtomicReference<String> seen = new AtomicReference<>();

        filter.doFilter(req, res, (request, response) -> seen.set(MDC.get(RequestIdFilter.MDC_KEY)));

        assertThat(seen.get()).isEqualTo("req-123.abc_456");
        assertThat(res.getHeader(RequestIdFilter.HEADER_NAME)).isEqualTo("req-123.abc_456");
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void generatesUuidWhenMissingOrUnsafe() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/feed");
        req.addHeader(RequestIdFilter.HEADER_NAME, "bad\nheader value");
        MockHttpServletResponse res = new MockHttpServletResponse();
        AtomicReference<String> seen = new AtomicReference<>();

        filter.doFilter(req, res, (request, response) -> seen.set(MDC.get(RequestIdFilter.MDC_KEY)));

        assertThat(seen.get()).isNotBlank().matches("^[0-9a-f-]{36}$");
        assertThat(res.getHeader(RequestIdFilter.HEADER_NAME)).isEqualTo(seen.get());
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void generatesUuidWhenAbsent() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/feed");
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(req, res, chain);

        assertThat(res.getHeader(RequestIdFilter.HEADER_NAME)).isNotBlank().matches("^[0-9a-f-]{36}$");
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }
}
