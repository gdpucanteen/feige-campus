package com.feige.v2.web.rest.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * GET /api/v2/sse/remind（契约 {@code openRemindStream}）的交付面行为：
 * <ul>
 *   <li>事件按 {@code ReminderStreamEvent}（type/eventId/occurredAt）成帧：SSE {@code id:} 承载
 *       eventId，{@code event:} 承载类型；同连接重复 eventId 去重（重复投递不得渲染两条）；</li>
 *   <li>{@code Last-Event-ID} 透传给端口做断线续推（回放从 durable 事件序恢复，端口职责）；</li>
 *   <li>带 eventId 的 {@code heartbeat} 事件按周期下发；</li>
 *   <li>租户隔离：端口收到的是服务端验签的 {@code ActiveTenant}，回放按收件人过滤；</li>
 *   <li>端口关停/订阅失效时干净收流（complete），订阅随之关闭，之后的事件被丢弃。</li>
 * </ul>
 * reminder.due 的生产者与 durable outbox 在事件传输轮（Agent B/E）接入。
 */
@DisplayName("GET /api/v2/sse/remind（提醒 SSE 通道）")
class V2RemindSseStreamTest {

    private static final PublicId STUDENT = PublicId.random();
    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    private TenantApplicationService tenants;
    private FakeReminderStreamPort port;
    private java.util.concurrent.ScheduledExecutorService heartbeat;
    private MockMvc mvc;

    /** 假端口：记录订阅入参，测试线程直接驱动监听器。 */
    private static final class FakeReminderStreamPort implements ReminderStreamPort {

        ActiveTenant recipient;
        String lastEventId;
        ReminderListener listener;
        final List<TestSubscription> subscriptions = new ArrayList<>();
        boolean closed;

        @Override
        public ReminderSubscription subscribe(ActiveTenant recipient, String lastEventId,
                                              ReminderListener listener) {
            this.recipient = recipient;
            this.lastEventId = lastEventId;
            this.listener = listener;
            TestSubscription subscription = new TestSubscription();
            subscriptions.add(subscription);
            return subscription;
        }

        void closeAll() {
            closed = true;
            listener.onStreamClosed();
        }
    }

    private static final class TestSubscription implements ReminderStreamPort.ReminderSubscription {

        final AtomicBoolean closed = new AtomicBoolean();

        @Override
        public void close() {
            closed.set(true);
        }
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(STUDENT, TENANT, TENANT, ActorRole.STUDENT, 1L, null),
                new TokenClaims("token-1", STUDENT, PublicId.random(), TENANT, 1L, TENANT, ActorRole.STUDENT,
                        T0, T0.plusSeconds(900))));
        port = new FakeReminderStreamPort();

        ObjectMapper viewMapper = new ObjectMapper()
                .registerModule(new V2ValueJsonModule())
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .setSerializationInclusion(JsonInclude.Include.NON_NULL);
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new ObjectMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        ObjectProvider<ReminderStreamPort> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(port);
        heartbeat = mock(java.util.concurrent.ScheduledExecutorService.class);
        when(heartbeat.scheduleWithFixedDelay(any(), anyLong(), anyLong(), any()))
                .thenAnswer(inv -> mock(ScheduledFuture.class));
        mvc = MockMvcBuilders.standaloneSetup(
                        new V2RemindStreamController(provider, heartbeat, 15_000L, 30_000L))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new StringHttpMessageConverter(StandardCharsets.UTF_8),
                        new MappingJackson2HttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    @AfterEach
    void tearDown() {
        port.subscriptions.forEach(TestSubscription::close);
    }

    private MvcResult openStream(String lastEventId) throws Exception {
        var request = get("/api/v2/sse/remind")
                .header("Authorization", "Bearer student-token")
                .accept("text/event-stream");
        if (lastEventId != null) {
            request = request.header("Last-Event-ID", lastEventId);
        }
        MvcResult started = mvc.perform(request)
                .andExpect(request().asyncStarted())
                .andExpect(status().isOk())
                .andReturn();
        return started;
    }

    private String closeAndCollect(MvcResult started) throws Exception {
        port.closeAll();
        MvcResult done = mvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/event-stream"))
                .andReturn();
        return done.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("reminder 事件按契约成帧：id 承载 eventId、event 承载类型；同 eventId 去重")
    void reminderEventsStreamWithSseIdsAndDedup() throws Exception {
        MvcResult started = openStream(null);
        String dueId = PublicId.random().value();
        String cancelId = PublicId.random().value();

        port.listener.onEvent(new ReminderStreamPort.ReminderStreamEvent(
                dueId, "reminder.due", T0));
        port.listener.onEvent(new ReminderStreamPort.ReminderStreamEvent(
                cancelId, "reminder.cancelled", T0.plusSeconds(1)));
        // 重复投递：同 eventId 必须被去重
        port.listener.onEvent(new ReminderStreamPort.ReminderStreamEvent(
                dueId, "reminder.due", T0));

        String body = closeAndCollect(started);

        assertThat(body).contains("event:reminder.due");
        assertThat(body).contains("event:reminder.cancelled");
        assertThat(body).contains("id:" + dueId);
        assertThat(body).contains("id:" + cancelId);
        assertThat(body).contains("\"type\":\"reminder.due\"");
        assertThat(body).contains("\"eventId\":\"" + dueId + "\"");
        assertThat(body.split("id:", -1).length - 1).isEqualTo(2);
        // 订阅随收流关闭
        assertThat(port.subscriptions.get(0).closed).isTrue();
    }

    @Test
    @DisplayName("Last-Event-ID 透传端口做断线续推；缺省为 null")
    void lastEventIdPassesThroughForResume() throws Exception {
        String resumeFrom = PublicId.random().value();
        MvcResult withHeader = openStream(resumeFrom);
        assertThat(port.lastEventId).isEqualTo(resumeFrom);
        closeAndCollect(withHeader);

        port.lastEventId = null;
        MvcResult withoutHeader = openStream(null);
        assertThat(port.lastEventId).isNull();
        closeAndCollect(withoutHeader);
    }

    @Test
    @DisplayName("租户隔离：端口收到的是服务端验签的 ActiveTenant")
    void portReceivesVerifiedTenant() throws Exception {
        MvcResult started = openStream(null);

        assertThat(port.recipient.actorId()).isEqualTo(STUDENT);
        assertThat(port.recipient.tenantId()).isEqualTo(TENANT);
        closeAndCollect(started);
    }

    @Test
    @DisplayName("心跳按周期成帧：type=heartbeat 且每帧带新鲜 eventId")
    void heartbeatFramesAreScheduled() throws Exception {
        ArgumentCaptor<Runnable> heartbeatTask = ArgumentCaptor.forClass(Runnable.class);
        MvcResult started = openStream(null);
        verify(heartbeat).scheduleWithFixedDelay(heartbeatTask.capture(), eq(15_000L), eq(15_000L),
                eq(TimeUnit.MILLISECONDS));

        heartbeatTask.getValue().run();
        heartbeatTask.getValue().run();
        String body = closeAndCollect(started);

        assertThat(body.split("event:heartbeat", -1).length - 1).isEqualTo(2);
        assertThat(body).contains("\"type\":\"heartbeat\"");
    }

    @Test
    @DisplayName("非法 Last-Event-ID 400：续推锚必须是 UuidV7")
    void invalidLastEventIdIs400() throws Exception {
        mvc.perform(get("/api/v2/sse/remind")
                        .header("Authorization", "Bearer student-token")
                        .header("Last-Event-ID", "not-a-uuid")
                        .accept("text/event-stream"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(port.subscriptions).isEmpty();
    }

    @Test
    @DisplayName("未登录 401：SSE 通道不做匿名降级")
    void unauthenticatedIs401() throws Exception {
        mvc.perform(get("/api/v2/sse/remind")
                        .accept("text/event-stream"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }

    @Test
    @DisplayName("端口未装配 fail-closed 503：不假装通道可用")
    void portUnwiredIs503() throws Exception {
        ObjectMapper viewMapper = new ObjectMapper().registerModule(new V2ValueJsonModule());
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new ObjectMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        ObjectProvider<ReminderStreamPort> empty = mock(ObjectProvider.class);
        when(empty.getIfAvailable()).thenReturn(null);
        MockMvc unwired = MockMvcBuilders.standaloneSetup(
                        new V2RemindStreamController(empty, mock(
                                java.util.concurrent.ScheduledExecutorService.class), 15_000L, 30_000L))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new StringHttpMessageConverter(StandardCharsets.UTF_8),
                        new MappingJackson2HttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();

        unwired.perform(get("/api/v2/sse/remind")
                        .header("Authorization", "Bearer student-token")
                        .accept("text/event-stream"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
    }

    @Test
    @DisplayName("收流后到达的事件被丢弃：closed 连接不再写帧")
    void eventsAfterCloseAreDropped() throws Exception {
        MvcResult started = openStream(null);
        port.closeAll();
        // 端口在关停后又投递（迟到的消费者线程）：必须被静默丢弃，不得抛异常
        port.listener.onEvent(new ReminderStreamPort.ReminderStreamEvent(
                PublicId.random().value(), "reminder.due", T0.plusSeconds(2)));

        String body = closeAndCollect(started);
        assertThat(body.split("id:", -1).length - 1).isEqualTo(0);
    }
}
