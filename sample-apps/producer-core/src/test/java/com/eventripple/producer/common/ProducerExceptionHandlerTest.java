package com.eventripple.producer.common;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.eventripple.producer.auth.service.ProducerAuthService;
import com.eventripple.producer.auth.service.ProducerRateLimitService;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ProducerExceptionHandlerTest {

    private final ProducerExceptionHandler handler = new ProducerExceptionHandler(
            Clock.fixed(Instant.parse("2026-12-27T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void mapsKnownErrors() {
        assertThat(handler.handleDuplicate(new ProducerAuthService.DuplicateAccountException("exists")).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(handler.handleInvalidCredentials(new ProducerAuthService.InvalidCredentialsException("bad")).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(handler.handleRateLimited(new ProducerRateLimitService.RateLimitExceededException("slow", 12)).getStatusCode())
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(handler.handleNotReadable(mock(HttpMessageNotReadableException.class)).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(handler.handleBadRequest(new IllegalArgumentException("bad")).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void unexpected500LogsCauseOnceRedactsSecretsAndOmitsStackTraceFromResponse() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(ProducerExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String rawToken = "tok-sample-secret-12345";
            IllegalStateException cause = new IllegalStateException("downstream failed token=" + rawToken);
            RuntimeException outer = new RuntimeException("unexpected boom", cause);

            ResponseEntity<ApiError> response = handler.handleUnexpected(outer);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            String json = new ObjectMapper().writeValueAsString(response.getBody());
            assertThat(json)
                    .contains("INTERNAL_ERROR")
                    .contains("An unexpected error occurred")
                    .doesNotContain("stackTrace")
                    .doesNotContain("RuntimeException")
                    .doesNotContain(rawToken);

            assertThat(appender.list).hasSize(1);
            ILoggingEvent logged = appender.list.get(0);
            assertThat(logged.getLevel()).isEqualTo(Level.ERROR);
            assertThat(logged.getThrowableProxy().getCause().getClassName())
                    .isEqualTo(IllegalStateException.class.getName());

            String xml = new String(
                    getClass().getResourceAsStream("/logback-spring.xml").readAllBytes(),
                    StandardCharsets.UTF_8
            );
            Matcher matcher = Pattern.compile(
                    "<property name=\"LOG_PATTERN\"\\s+value=\"([^\"]+)\"/>",
                    Pattern.DOTALL
            ).matcher(xml);
            assertThat(matcher.find()).isTrue();
            assertThat(ProducerLogRedactor.redact(null)).isNull();
            assertThat(ProducerLogRedactor.redact("")).isEmpty();

            PatternLayout layout = new PatternLayout();
            layout.setContext((LoggerContext) LoggerFactory.getILoggerFactory());
            layout.getInstanceConverterMap().put("redactMsg", ProducerRedactingMessageConverter::new);
            layout.getInstanceConverterMap().put("redactEx", ProducerRedactingThrowableProxyConverter::new);
            layout.setPattern(matcher.group(1));
            layout.start();

            String formatted = layout.doLayout(logged);
            assertThat(formatted)
                    .contains("Caused by: java.lang.IllegalStateException")
                    .contains("[REDACTED]")
                    .doesNotContain(rawToken);
        } finally {
            logger.detachAppender(appender);
        }
    }
}
