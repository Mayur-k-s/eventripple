package com.eventripple.activityfeed.common;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(
            Clock.fixed(Instant.parse("2026-12-27T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void mapsEveryExceptionToExpectedHttpStatusAndApiError() {
        assertThat(handler.handleConstraintViolation(new ConstraintViolationException(Set.of())).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(handler.handleNotReadable(mock(HttpMessageNotReadableException.class)).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(handler.handleUnsupportedMediaType(new HttpMediaTypeNotSupportedException("bad")).getStatusCode())
                .isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(handler.handleMethodNotAllowed(new HttpRequestMethodNotSupportedException("PATCH")).getStatusCode())
                .isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(handler.handleNotFound(mock(NoResourceFoundException.class)).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(handler.handleResourceNotFound(new ResourceNotFoundException("missing")).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(handler.handleConflict(new ConflictException("dup")).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(handler.handleConflict(new ObjectOptimisticLockingFailureException("FeedTemplate", 1L))
                .getBody().message()).contains("modified by another request");
        assertThat(handler.handleMissingParam(new MissingServletRequestParameterException("since", "long")).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(handler.handleTypeMismatch(
                new MethodArgumentTypeMismatchException("abc", Long.class, "id", null, new NumberFormatException()))
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(handler.handlePayloadTooLarge(new PayloadTooLargeException("too big")).getStatusCode())
                .isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(handler.handleServiceUnavailable(new ServiceUnavailableException("full")).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(handler.handleAccessDenied(new AccessDeniedException("denied")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(handler.handleIllegalArgument(new IllegalArgumentException("bad")).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(handler.handleUnexpected(new RuntimeException("boom")).getStatusCode())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        handler.handleClientDisconnect(new AsyncRequestNotUsableException("broken pipe"));
    }

    @Test
    void unexpected500LogsCauseOnceRedactsSecretsAndOmitsStackTraceFromResponse() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String rawPassword = "super-secret-password-999";
            String rawBearer = "tok-abc123XYZ-secret";
            String rawWebhook = "https://hooks.slack.com/services/T000/B000/XXXX";
            String rawJwt = String.join(".", "eyJhbGciOiJIUzI1NiJ9", "eyJzdWIiOiJhQGIuY29tIn0", "signaturePart123");
            IllegalStateException cause = new IllegalStateException(
                    "db failed password=" + rawPassword + " Bearer " + rawBearer + " " + rawWebhook + " " + rawJwt
            );
            RuntimeException outer = new RuntimeException("outer failure", cause);

            ResponseEntity<ApiError> response = handler.handleUnexpected(outer);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            String json = new ObjectMapper().writeValueAsString(response.getBody());
            assertThat(json)
                    .contains("INTERNAL_ERROR")
                    .contains("An unexpected error occurred")
                    .doesNotContain("stackTrace")
                    .doesNotContain("RuntimeException")
                    .doesNotContain("IllegalStateException")
                    .doesNotContain("GlobalExceptionHandler")
                    .doesNotContain(rawPassword)
                    .doesNotContain(rawBearer)
                    .doesNotContain(rawWebhook)
                    .doesNotContain(rawJwt);

            assertThat(appender.list).hasSize(1);
            ILoggingEvent logged = appender.list.get(0);
            assertThat(logged.getLevel()).isEqualTo(Level.ERROR);
            assertThat(logged.getThrowableProxy()).isNotNull();
            assertThat(logged.getThrowableProxy().getCause()).isNotNull();
            assertThat(logged.getThrowableProxy().getCause().getClassName())
                    .isEqualTo(IllegalStateException.class.getName());

            String formatted = formatWithLogbackPattern(logged);
            assertThat(formatted)
                    .contains("RuntimeException: outer failure")
                    .contains("Caused by: java.lang.IllegalStateException")
                    .contains("[REDACTED]")
                    .doesNotContain(rawPassword)
                    .doesNotContain(rawBearer)
                    .doesNotContain(rawWebhook)
                    .doesNotContain(rawJwt);
        } finally {
            logger.detachAppender(appender);
        }
    }

    private String formatWithLogbackPattern(ILoggingEvent event) throws Exception {
        String xml = new String(
                getClass().getResourceAsStream("/logback-spring.xml").readAllBytes(),
                StandardCharsets.UTF_8
        );
        Matcher matcher = Pattern.compile(
                "<property name=\"LOG_PATTERN\"\\s+value=\"([^\"]+)\"/>",
                Pattern.DOTALL
        ).matcher(xml);
        assertThat(matcher.find()).isTrue();
        String pattern = matcher.group(1);

        assertThat(LogRedactor.redact(null)).isNull();
        assertThat(LogRedactor.redact("")).isEmpty();

        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        PatternLayout layout = new PatternLayout();
        layout.setContext(context);
        layout.getInstanceConverterMap().put("redactMsg", () -> new RedactingMessageConverter());
        layout.getInstanceConverterMap().put("redactEx", () -> new RedactingThrowableProxyConverter());
        layout.setPattern(pattern);
        layout.start();
        return layout.doLayout(event);
    }
}
