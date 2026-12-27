package com.eventripple.activityfeed;

import com.eventripple.activityfeed.common.ApiError;
import com.eventripple.activityfeed.common.ErrorResponseWriter;
import com.eventripple.activityfeed.common.MaxBodySizeFilter;
import com.eventripple.activityfeed.common.MysqlErrors;
import com.eventripple.activityfeed.common.PageResponse;
import com.eventripple.activityfeed.config.MessagingProperties;
import com.eventripple.activityfeed.config.RabbitConfig;
import com.eventripple.activityfeed.config.SecurityProperties;
import com.eventripple.activityfeed.event.dto.EventRequest;
import com.eventripple.activityfeed.event.entity.ActivityEvent;
import com.eventripple.activityfeed.feed.dto.FacetActorResponse;
import com.eventripple.activityfeed.feed.dto.FeedCursor;
import com.eventripple.activityfeed.feed.dto.FeedFacetsResponse;
import com.eventripple.activityfeed.feed.dto.FeedFilter;
import com.eventripple.activityfeed.feed.dto.FeedItemResponse;
import com.eventripple.activityfeed.feed.dto.FeedPageResponse;
import com.eventripple.activityfeed.feed.dto.FeedUpdatesResponse;
import com.eventripple.activityfeed.feed.stream.FeedItemCreatedEvent;
import com.eventripple.activityfeed.feed.stream.FeedLiveConsumer;
import com.eventripple.activityfeed.feed.stream.FeedLivePublisher;
import com.eventripple.activityfeed.feed.stream.FeedStreamRegistry;
import com.eventripple.activityfeed.feed.stream.SseProperties;
import com.eventripple.activityfeed.notify.service.MockFeedNotifier;
import com.eventripple.activityfeed.template.dto.TemplatePreviewRequest;
import com.eventripple.activityfeed.template.entity.FeedTemplate;
import com.eventripple.activityfeed.template.mapper.FeedTemplateMapper;
import com.eventripple.activityfeed.template.render.EventPathResolver;
import com.eventripple.activityfeed.template.render.MoneyFormatter;
import com.eventripple.activityfeed.template.render.TemplateRenderer;
import com.eventripple.activityfeed.template.render.TemplateValueFormatter;
import com.eventripple.activityfeed.template.render.TitleCaseFormatter;
import jakarta.servlet.ServletInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class BranchCoverageUnitTest {

    private final Instant now = Instant.parse("2026-12-27T10:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final JsonMapper jsonMapper = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    @Test
    void dtoCompactConstructorsNormalizeNullLists() {
        FeedFacetsResponse emptyFacets = new FeedFacetsResponse(null, null, null);
        assertThat(emptyFacets.types()).isEmpty();
        assertThat(emptyFacets.sources()).isEmpty();
        assertThat(emptyFacets.actors()).isEmpty();

        FeedFacetsResponse populatedFacets = new FeedFacetsResponse(
                List.of("invoice.created"), List.of("billing"), List.of(new FacetActorResponse("actor_id", "u-1", "Asha")));
        assertThat(populatedFacets.types()).hasSize(1);
        assertThat(populatedFacets.sources()).hasSize(1);
        assertThat(populatedFacets.actors()).hasSize(1);

        assertThat(new FeedPageResponse(null, null, 0L).items()).isEmpty();
        assertThat(new FeedUpdatesResponse(null, 0L, false).items()).isEmpty();
        assertThat(new ApiError(now, 400, "CODE", "msg", null).fieldErrors()).isEmpty();
        assertThat(new PageResponse<>(null, 0, 10, 0L, 0).items()).isEmpty();
    }

    @Test
    void securityPropertiesAndRabbitRetryFallbacks() {
        SecurityProperties secProps = new SecurityProperties();
        secProps.setCorsAllowedOrigins(null);
        assertThat(secProps.getCorsAllowedOrigins()).isEmpty();
        secProps.setCorsAllowedOrigins(List.of("http://localhost:3000"));
        assertThat(secProps.getCorsAllowedOrigins()).containsExactly("http://localhost:3000");

        RabbitConfig rabbitConfig = new RabbitConfig();
        MessagingProperties msgProps = new MessagingProperties();
        msgProps.setRetryDelaysMs(null);
        assertThat(rabbitConfig.retryQueue1(msgProps).getArguments()).containsEntry("x-message-ttl", 5000L);
        msgProps.setRetryDelaysMs(java.util.Arrays.asList((Long) null));
        assertThat(rabbitConfig.retryQueue1(msgProps).getArguments()).containsEntry("x-message-ttl", 5000L);
        assertThat(rabbitConfig.retryQueue2(msgProps).getArguments()).containsEntry("x-message-ttl", 30000L);
        msgProps.setRetryDelaysMs(List.of(123L, 456L, 789L));
        assertThat(rabbitConfig.retryQueue1(msgProps).getArguments()).containsEntry("x-message-ttl", 123L);
    }

    @Test
    void mockFeedNotifierAndFeedLiveConsumerAndPublisherEdgeCases() {
        MockFeedNotifier mockNotifier = new MockFeedNotifier();
        assertThatCode(() -> mockNotifier.send(null)).doesNotThrowAnyException();
        assertThatCode(() -> mockNotifier.send("hello")).doesNotThrowAnyException();

        FeedStreamRegistry registry = mock(FeedStreamRegistry.class);
        FeedLiveConsumer consumer = new FeedLiveConsumer(registry, jsonMapper);
        consumer.onMessage(new Message("{\"id\":42}".getBytes(StandardCharsets.UTF_8), new MessageProperties()));
        verify(registry).broadcast("42", "{\"id\":42}");
        consumer.onMessage(new Message("{\"other\":1}".getBytes(StandardCharsets.UTF_8), new MessageProperties()));
        verify(registry).broadcast("", "{\"other\":1}");
        consumer.onMessage(new Message("not-json".getBytes(StandardCharsets.UTF_8), new MessageProperties()));

        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        SseProperties sseProps = new SseProperties();
        sseProps.setEnabled(false);
        FeedLivePublisher publisher = new FeedLivePublisher(rabbitTemplate, jsonMapper, sseProps);
        FeedItemCreatedEvent evt = new FeedItemCreatedEvent(new FeedItemResponse(
                1L, 1L, now, "billing", "invoice.created", "Asha", "u-1", "INV-1", "text", null, false));
        publisher.onFeedItemCreated(evt);
        verify(rabbitTemplate, never()).send(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
        sseProps.setEnabled(true);
        publisher.onFeedItemCreated(evt);
        verify(rabbitTemplate).send(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void templateRendererMoneyAndMapperEdgeCases() {
        EventPathResolver resolver = new EventPathResolver();
        MoneyFormatter money = new MoneyFormatter();
        TitleCaseFormatter title = new TitleCaseFormatter();

        assertThatThrownBy(() -> new TemplateRenderer(jsonMapper, resolver, List.of(title, title)))
                .isInstanceOf(IllegalStateException.class);

        TemplateValueFormatter custom = new TemplateValueFormatter() {
            @Override
            public String name() {
                return "upper";
            }

            @Override
            public String format(Object raw, String arg, ActivityEvent event, JsonNode data, EventPathResolver r) {
                return raw.toString().toUpperCase();
            }
        };
        TemplateRenderer renderer = new TemplateRenderer(jsonMapper, resolver, List.of(title, money, custom));

        ActivityEvent event = new ActivityEvent("billing", "e1", "invoice.created", "   ", null, "", now, "   ", now);
        assertThat(renderer.render(event, Optional.empty()).text()).isEqualTo("\u2014 \u00b7 invoice.created \u00b7 \u2014");
        assertThat(TemplateRenderer.truncate(null, 10)).isNull();
        assertThat(TemplateRenderer.truncate("short", 10)).isEqualTo("short");

        FeedTemplate tpl = new FeedTemplate("invoice.created", "{{actor|unknown}} {{source|upper}} {{data.amt|money}}", null, false, now);
        ActivityEvent event2 = new ActivityEvent("billing", "e2", "invoice.created", "Asha", "u-1", "INV", now, "{\"amt\":10}", now);
        assertThat(renderer.render(event2, Optional.of(tpl)).text()).isEqualTo("Asha BILLING 10");

        ActivityEvent blankMoney = new ActivityEvent("billing", "e3", "invoice.created", "Asha", "u-1", "INV", now, "{\"amt\":10,\"cur\":\"   \"}", now);
        assertThat(money.format(10, "   ", blankMoney, jsonMapper.readTree("{\"amt\":10,\"cur\":\"   \"}"), resolver)).isEqualTo("10");
        assertThat(money.format(10, "data.cur", blankMoney, jsonMapper.readTree("{\"amt\":10,\"cur\":\"   \"}"), resolver)).isEqualTo("10");
        assertThat(money.format(10, null, blankMoney, null, resolver)).isEqualTo("10");

        FeedTemplateMapper templateMapper = new FeedTemplateMapper();
        ActivityEvent sampleDefaults = templateMapper.toSampleEvent(
                new TemplatePreviewRequest("billing", null, null, "Asha", "u-1", "INV-1", jsonMapper.nullNode()),
                tpl, now);
        assertThat(sampleDefaults.getType()).isEqualTo("invoice.created");
        assertThat(sampleDefaults.getData()).isNull();
        assertThat(sampleDefaults.getOccurredAt()).isEqualTo(now);

        ActivityEvent sampleCustom = templateMapper.toSampleEvent(
                new TemplatePreviewRequest("billing", "custom.type", "2026-12-27T09:00:00Z", "Asha", "u-1", "INV-1", jsonMapper.readTree("{\"x\":1}")),
                tpl, now);
        assertThat(sampleCustom.getType()).isEqualTo("custom.type");
        assertThat(sampleCustom.getData()).isEqualTo("{\"x\":1}");
    }

    @Test
    void mysqlErrorsFilterCursorAndEventRequestEdgeCases() throws Exception {
        assertThat(MysqlErrors.hasErrorCode(new RuntimeException("no sql"), 1062)).isFalse();
        assertThat(MysqlErrors.hasDuplicateKey(new SQLException((String) null, "23000", 1062), "uq_x")).isFalse();
        assertThat(MysqlErrors.hasDuplicateKey(new RuntimeException("no sql"), "uq_x")).isFalse();

        assertThatThrownBy(() -> FeedCursor.decode(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FeedCursor.decode("   ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FeedCursor.decode(java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("100:0".getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FeedCursor.decode(java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("100:-5".getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FeedCursor.decode(java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("100:".getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FeedCursor.decode(java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("100:2:3".getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalArgumentException.class);

        FeedFilter f = FeedFilter.fromParams("   ", "billing", null, "   ", "2026-12-27T09:00:00Z", "   ");
        assertThat(f.type()).isNull();
        assertThat(f.source()).isEqualTo("billing");
        assertThat(f.actor()).isNull();
        assertThat(f.from()).isEqualTo(Instant.parse("2026-12-27T09:00:00Z"));
        assertThat(f.to()).isNull();

        EventRequest nullDataReq = new EventRequest(null, "billing", "invoice.created", "   ", null, null, null, null);
        assertThat(nullDataReq.isDataObjectOrNull()).isTrue();
        assertThat(nullDataReq.isOccurredAtValidOffsetTimestamp()).isTrue();
        EventRequest nullNodeReq = new EventRequest(null, "billing", "invoice.created", null, null, null, null, jsonMapper.nullNode());
        assertThat(nullNodeReq.isDataObjectOrNull()).isTrue();
        assertThat(nullNodeReq.isOccurredAtValidOffsetTimestamp()).isTrue();
        EventRequest arrayDataReq = new EventRequest(null, "billing", "invoice.created", "bad", null, null, null, jsonMapper.readTree("[1]"));
        assertThat(arrayDataReq.isDataObjectOrNull()).isFalse();
        assertThat(arrayDataReq.isOccurredAtValidOffsetTimestamp()).isFalse();

        MaxBodySizeFilter filter = new MaxBodySizeFilter(new ErrorResponseWriter(jsonMapper, clock));
        MockHttpServletRequest getReq = new MockHttpServletRequest("GET", "/api/feed");
        MockHttpServletResponse getRes = new MockHttpServletResponse();
        filter.doFilter(getReq, getRes, new MockFilterChain());

        MockHttpServletRequest postReq = new MockHttpServletRequest("POST", "/api/events");
        postReq.setContent("{\"ok\":true}".getBytes(StandardCharsets.UTF_8));
        filter.doFilter(postReq, new MockHttpServletResponse(), (req, res) -> {
            assertThat(req.getContentLengthLong()).isEqualTo(11L);
            ServletInputStream is = req.getInputStream();
            assertThat(is.isReady()).isTrue();
            assertThat(is.isFinished()).isFalse();
            assertThat(req.getReader().readLine()).isEqualTo("{\"ok\":true}");
            ServletInputStream is2 = req.getInputStream();
            while (is2.read() != -1) {
                // drain
            }
            assertThat(is2.isFinished()).isTrue();
            is2.setReadListener(null);
        });

        MockHttpServletRequest encodedReq = new MockHttpServletRequest("POST", "/api/events");
        encodedReq.setCharacterEncoding("UTF-8");
        encodedReq.setContent("hi".getBytes(StandardCharsets.UTF_8));
        filter.doFilter(encodedReq, new MockHttpServletResponse(), (req, res) -> {
            assertThat(req.getReader().readLine()).isEqualTo("hi");
        });
    }
}
