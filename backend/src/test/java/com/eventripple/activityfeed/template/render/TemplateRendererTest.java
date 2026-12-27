package com.eventripple.activityfeed.template.render;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

class TemplateRendererTest {

    private final TemplateRenderer renderer = new TemplateRenderer(
            JsonMapper.builder()
                    .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .build(),
            new EventPathResolver(),
            List.of(new TitleCaseFormatter(), new MoneyFormatter())
    );

    @Test
    void rendersTitleMoneyAndNestedPlaceholders() {
        ActivityEvent event = new ActivityEvent(
                "billing",
                "evt-1",
                "payment.received",
                "asha rao",
                "u-1",
                "INV-104",
                Instant.parse("2026-12-25T10:00:00Z"),
                "{\"amount\":12000,\"currency\":\"INR\",\"meta\":{\"mode\":\"UPI\"}}",
                Instant.parse("2026-12-25T10:00:01Z")
        );
        FeedTemplate template = mockTemplate(
                "payment.received",
                "{{actor|title}} paid {{data.amount|money:data.currency}} for {{subject}} via {{data.meta.mode}}",
                "CreditCard",
                true
        );

        RenderedFeed rendered = renderer.render(event, Optional.of(template));

        assertThat(rendered.text()).isEqualTo("Asha Rao paid \u20b912,000 for INV-104 via UPI");
        assertThat(rendered.icon()).isEqualTo("CreditCard");
        assertThat(rendered.notable()).isTrue();
    }

    @Test
    void rendersMissingPlaceholderAsEmDash() {
        ActivityEvent event = new ActivityEvent(
                "billing",
                "evt-2",
                "invoice.created",
                null,
                null,
                "INV-200",
                Instant.parse("2026-12-25T10:00:00Z"),
                "{\"currency\":\"INR\"}",
                Instant.parse("2026-12-25T10:00:01Z")
        );
        FeedTemplate template = mockTemplate(
                "invoice.created",
                "{{actor|title}} created {{subject}} for {{data.amount|money:data.currency}}",
                "File",
                false
        );

        RenderedFeed rendered = renderer.render(event, Optional.of(template));

        assertThat(rendered.text()).isEqualTo("\u2014 created INV-200 for \u2014");
    }

    @Test
    void rendersMoneyWithoutCurrencySymbolWhenCurrencyIsMissing() {
        ActivityEvent event = new ActivityEvent(
                "billing",
                "evt-no-curr",
                "payment.received",
                "Asha",
                "u-1",
                "INV-300",
                Instant.parse("2026-12-25T10:00:00Z"),
                "{\"amount\":12000}",
                Instant.parse("2026-12-25T10:00:01Z")
        );
        FeedTemplate template = mockTemplate(
                "payment.received",
                "Paid {{data.amount|money:data.currency}}",
                "CreditCard",
                false
        );

        RenderedFeed rendered = renderer.render(event, Optional.of(template));

        assertThat(rendered.text()).isEqualTo("Paid 12,000");
    }

    @Test
    void rendersGenericLineForUnknownType() {
        ActivityEvent event = new ActivityEvent(
                "crm",
                "evt-3",
                "lead.archived",
                "Asha",
                "u-1",
                null,
                Instant.parse("2026-12-25T10:00:00Z"),
                null,
                Instant.parse("2026-12-25T10:00:01Z")
        );

        RenderedFeed rendered = renderer.render(event, Optional.empty());

        assertThat(rendered.text()).isEqualTo("Asha \u00b7 lead.archived \u00b7 \u2014");
        assertThat(rendered.icon()).isNull();
        assertThat(rendered.notable()).isFalse();
    }

    @Test
    void truncatesLongTextWithoutSplittingSurrogatePairs() {
        String longSubject = "a".repeat(999) + "\uD83D\uDE80extra";
        String truncated = TemplateRenderer.truncate(longSubject, TemplateRenderer.MAX_RENDERED_LENGTH);

        assertThat(truncated.length()).isLessThanOrEqualTo(TemplateRenderer.MAX_RENDERED_LENGTH);
        assertThat(truncated).hasSize(999);
    }

    @Test
    void preservesExactLargeDecimalWithoutFloatingPointRounding() {
        ActivityEvent event = new ActivityEvent(
                "billing",
                "evt-big-dec",
                "payment.received",
                "Asha",
                "u-1",
                "INV-900",
                Instant.parse("2026-12-25T10:00:00Z"),
                "{\"rawAmount\":999999999999999999.1234,\"currency\":\"INR\"}",
                Instant.parse("2026-12-25T10:00:01Z")
        );
        FeedTemplate template = mockTemplate(
                "payment.received",
                "Raw {{data.rawAmount}}",
                "CreditCard",
                false
        );

        RenderedFeed rendered = renderer.render(event, Optional.of(template));

        assertThat(rendered.text()).isEqualTo("Raw 999999999999999999.1234");
    }

    @Test
    void formatsLargeDecimalMoneyWholeAndFractionalAcrossCurrencies() {
        ActivityEvent usdFractional = new ActivityEvent(
                "billing",
                "evt-usd",
                "payment.received",
                "Asha",
                "u-1",
                "INV-901",
                Instant.parse("2026-12-25T10:00:00Z"),
                "{\"amount\":12345678901234.56,\"currency\":\"USD\"}",
                Instant.parse("2026-12-25T10:00:01Z")
        );
        ActivityEvent inrFourDecimals = new ActivityEvent(
                "billing",
                "evt-inr-4",
                "payment.received",
                "Asha",
                "u-1",
                "INV-902",
                Instant.parse("2026-12-25T10:00:00Z"),
                "{\"amount\":12345.6789,\"currency\":\"inr\"}",
                Instant.parse("2026-12-25T10:00:01Z")
        );
        ActivityEvent wholeWithTrailingZeros = new ActivityEvent(
                "billing",
                "evt-whole",
                "payment.received",
                "Asha",
                "u-1",
                "INV-903",
                Instant.parse("2026-12-25T10:00:00Z"),
                "{\"amount\":150000.00,\"currency\":\"INR\"}",
                Instant.parse("2026-12-25T10:00:01Z")
        );
        ActivityEvent invalidCurrency = new ActivityEvent(
                "billing",
                "evt-bad-curr",
                "payment.received",
                "Asha",
                "u-1",
                "INV-904",
                Instant.parse("2026-12-25T10:00:00Z"),
                "{\"amount\":12500.5,\"currency\":\"INVALID\"}",
                Instant.parse("2026-12-25T10:00:01Z")
        );
        FeedTemplate template = mockTemplate(
                "payment.received",
                "Paid {{data.amount|money:data.currency}}",
                "CreditCard",
                false
        );

        assertThat(renderer.render(usdFractional, Optional.of(template)).text())
                .isEqualTo("Paid $12,345,678,901,234.56");
        assertThat(renderer.render(inrFourDecimals, Optional.of(template)).text())
                .isEqualTo("Paid \u20b912,345.6789");
        assertThat(renderer.render(wholeWithTrailingZeros, Optional.of(template)).text())
                .isEqualTo("Paid \u20b9150,000");
        assertThat(renderer.render(invalidCurrency, Optional.of(template)).text())
                .isEqualTo("Paid 12,500.50");
    }

    @Test
    void returnsRawStringWhenMoneyValueIsNotNumeric() {
        ActivityEvent event = new ActivityEvent(
                "billing",
                "evt-nan",
                "payment.received",
                "Asha",
                "u-1",
                "INV-905",
                Instant.parse("2026-12-25T10:00:00Z"),
                "{\"amount\":\"TBD\",\"currency\":\"INR\"}",
                Instant.parse("2026-12-25T10:00:01Z")
        );
        FeedTemplate template = mockTemplate(
                "payment.received",
                "Amount {{data.amount|money:data.currency}}",
                "CreditCard",
                false
        );

        assertThat(renderer.render(event, Optional.of(template)).text()).isEqualTo("Amount TBD");
    }

    private FeedTemplate mockTemplate(String eventType, String text, String icon, boolean notable) {
        FeedTemplate template = Mockito.mock(FeedTemplate.class);
        when(template.getEventType()).thenReturn(eventType);
        when(template.getTemplate()).thenReturn(text);
        when(template.getIcon()).thenReturn(icon);
        when(template.isNotable()).thenReturn(notable);
        return template;
    }
}
