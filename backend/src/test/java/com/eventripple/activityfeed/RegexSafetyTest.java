package com.eventripple.activityfeed;

import com.eventripple.activityfeed.common.EventTypeValidator;
import com.eventripple.activityfeed.event.dto.EventRequest;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.template.render.EventPathResolver;
import com.eventripple.activityfeed.template.render.MoneyFormatter;
import com.eventripple.activityfeed.template.render.TemplateRenderer;
import com.eventripple.activityfeed.template.render.TitleCaseFormatter;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class RegexSafetyTest {

    private static final Pattern ORIGINAL_EVENT_TYPE = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$");

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final TemplateRenderer renderer = new TemplateRenderer(
            jsonMapper,
            new EventPathResolver(),
            List.of(new TitleCaseFormatter(), new MoneyFormatter())
    );
    private final Instant now = Instant.parse("2026-12-27T10:00:00Z");

    @Test
    void eventTypeValidatorMatchesOriginalRegexExactly() {
        List<String> samples = List.of(
                "", "   ", "invoice", "invoice.created", "a.b", "a.b.c",
                "ticket.status_changed", "a1_2.b3_4", "a_.b_",
                "Invoice.created", "invoice.Created", "1a.b", "a.1b", "_a.b", "a._b",
                ".a.b", "a.b.", "a..b", "a.b ", " a.b", "a-b.c", "a.b-c",
                "a.b\nc", "a.b\n", "a\nb.c", "x.y.z_1.w9"
        );
        for (String sample : samples) {
            boolean expected = ORIGINAL_EVENT_TYPE.matcher(sample).matches();
            assertThat(EventTypeValidator.isValidEventType(sample))
                    .as("sample=%r", sample)
                    .isEqualTo(expected);
        }
        assertThat(new EventTypeValidator().isValid(null, null)).isTrue();
        assertThat(EventTypeValidator.isValidEventType(null)).isFalse();
    }

    @Test
    void eventTypeValidatorHandlesVeryLongInputsWithoutStackOverflow() {
        String longValid = "ab.cd".repeat(10_000) + ".ef";
        String longTrailingDot = "ab.cd".repeat(10_000) + ".";
        String longInvalidUpper = "a1_".repeat(15_000) + ".b1_".repeat(10_000) + "Z";

        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            assertThat(EventTypeValidator.isValidEventType(longValid)).isTrue();
            assertThat(EventTypeValidator.isValidEventType("ab." + "cd.".repeat(20_000) + "ef")).isTrue();
            assertThat(EventTypeValidator.isValidEventType(longTrailingDot)).isFalse();
            assertThat(EventTypeValidator.isValidEventType(longInvalidUpper)).isFalse();
        });
    }

    @Test
    void eventRequestIdPatternMatchesOriginalAndHandlesVeryLongInput() {
        List<String> samples = List.of(
                "evt-1", "  evt-1  ", " ", "   ", "\t\f", "a\nb", "  \n  ",
                "a\u00a0", "\u00a0", "  x", "x  ", "a\rb"
        );
        for (String sample : samples) {
            EventRequest req = new EventRequest(sample, "billing", "invoice.created", "2026-12-27T10:00:00Z", null, null, null, null);
            Set<ConstraintViolation<EventRequest>> violations = validator.validateProperty(req, "id");
            boolean accepted = violations.isEmpty();
            boolean expected = hasNonWhitespaceSingleLine(sample);
            assertThat(accepted).as("id=%r", sample).isEqualTo(expected);
        }

        String longSpaces = " ".repeat(50_000);
        String longSpacesThenChar = " ".repeat(50_000) + "x";
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            EventRequest blankReq = new EventRequest(longSpaces, "billing", "invoice.created", "2026-12-27T10:00:00Z", null, null, null, null);
            assertThat(validator.validateProperty(blankReq, "id"))
                    .anyMatch(v -> v.getMessage().equals("must not be blank when provided"));

            EventRequest okReq = new EventRequest(longSpacesThenChar, "billing", "invoice.created", "2026-12-27T10:00:00Z", null, null, null, null);
            assertThat(validator.validateProperty(okReq, "id"))
                    .noneMatch(v -> v.getMessage().equals("must not be blank when provided"));
        });
    }

    @Test
    void templateRendererMatchesEdgeCasesAndHandlesVeryLongAdversarialInputs() {
        ActivityEvent event = new ActivityEvent("billing", "e1", "invoice.created", "asha rao", "u-1", "INV-1", now, "{\"amount\":12,\"currency\":\"INR\"}", now);
        var data = jsonMapper.readTree("{\"amount\":12,\"currency\":\"INR\"}");

        assertThat(renderer.applyTemplate("{{actor|title}} paid {{subject}} ({{data.amount|money:data.currency}})", event, data))
                .isEqualTo("Asha Rao paid INV-1 (\u20b912)");
        assertThat(renderer.applyTemplate("{{   }} {{ actor | }} {{ actor | : arg }}", event, data))
                .isEqualTo("{{   }} {{ actor | }} {{ actor | : arg }}");
        assertThat(renderer.applyTemplate("{{ a } {{actor}}", event, data))
                .isEqualTo("{{ a } asha rao");
        assertThat(renderer.applyTemplate("{{{actor}}}", event, data))
                .isEqualTo("\u2014}");
        assertThat(renderer.applyTemplate("{{ actor | title ", event, data))
                .isEqualTo("{{ actor | title ");

        String unclosedSpaces = "{{ " + " ".repeat(50_000);
        String longFormatterAttempt = "{{ actor | " + " ".repeat(30_000) + ":" + " ".repeat(30_000) + "}}";
        String manyBrokenOpens = "{{ a } ".repeat(10_000) + "{{actor}}";

        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            assertThat(renderer.applyTemplate(unclosedSpaces, event, data)).isEqualTo(unclosedSpaces);
            assertThat(renderer.applyTemplate(longFormatterAttempt, event, data)).isEqualTo(longFormatterAttempt);
            assertThat(renderer.applyTemplate(manyBrokenOpens, event, data)).endsWith("} asha rao");
        });
    }

    private static boolean hasNonWhitespaceSingleLine(String value) {
        if (value == null) {
            return false;
        }
        boolean foundNonSpace = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\r' || c == '\n' || c == '\u0085' || c == '\u2028' || c == '\u2029') {
                return false;
            }
            if (!(c == ' ' || c == '\t' || c == '\u000b' || c == '\f')) {
                foundNonSpace = true;
            }
        }
        return foundNonSpace;
    }
}
