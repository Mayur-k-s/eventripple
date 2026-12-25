package com.eventripple.activityfeed.template.render;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

class TemplateRendererTest {

    private final TemplateRenderer renderer = new TemplateRenderer();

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

    private FeedTemplate mockTemplate(String eventType, String text, String icon, boolean notable) {
        FeedTemplate template = Mockito.mock(FeedTemplate.class);
        when(template.getEventType()).thenReturn(eventType);
        when(template.getTemplate()).thenReturn(text);
        when(template.getIcon()).thenReturn(icon);
        when(template.isNotable()).thenReturn(notable);
        return template;
    }
}
