package com.feige.v2.web.sse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.admin.V2AdminReviewNotificationController;
import com.feige.v2.web.security.V2AuthenticationFilter;

import tools.jackson.databind.json.JsonMapper;

/**
 * 人工审核队列推送（V82）：SSE 扇出枢纽与订阅口的最小回归。
 *
 * <p>覆盖三件事：订阅注册/摘除生命周期、事件按租户扇出（同步执行器直驱，无竞速）、
 * 订阅口的鉴权边界（401/403 在流开始前以真实状态码到达）+ 订阅成功回 connected 注释帧。
 * 台架自含（{@code V2AdminEndpointHarness} 是 rest.admin 包内类）：token 语义与它一致——
 * "admin-token"=101 校 SCHOOL_ADMIN，"student-token"=101 学生。
 * 真机跨副本行为是已知限制（per-replica only），不在这层测。
 */
@DisplayName("人工审核推送 · SSE 扇出与订阅口")
class AdminReviewNotificationHubTest {

    private static final PublicId ADMIN = PublicId.random();
    private static final PublicId STUDENT = PublicId.random();
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    private AdminReviewNotificationHub hub;

    @AfterEach
    void tearDown() {
        if (hub != null) {
            hub.clearAll();
        }
    }

    private static TenantApplicationService tenants() {
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("admin-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(ADMIN, 101L, 101L, ActorRole.SCHOOL_ADMIN, 1L, null),
                claims(ADMIN, 101L, ActorRole.SCHOOL_ADMIN)));
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(STUDENT, 101L, 101L, ActorRole.STUDENT, 1L, null),
                claims(STUDENT, 101L, ActorRole.STUDENT)));
        return tenants;
    }

    private static TokenClaims claims(PublicId actor, long tenantId, ActorRole role) {
        return new TokenClaims("token-1", actor, PublicId.random(), tenantId, 1L, tenantId, role, T0,
                T0.plusSeconds(900));
    }

    private MockMvc mvc() {
        V2GatewayProperties properties = new V2GatewayProperties(null, false, null, null, null);
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants(),
                new JsonMapper(), properties.publicPaths());
        return org.springframework.test.web.servlet.setup.MockMvcBuilders
                .standaloneSetup(new V2AdminReviewNotificationController(hub))
                .setControllerAdvice(new RestErrorHandler())
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    @Test
    @DisplayName("subscribe 按租户注册；扇出在调用线程完成；complete 后摘除；未初始化 emitter 走缓冲")
    void subscribeBroadcastAndRemoval() {
        hub = new AdminReviewNotificationHub(Runnable::run);
        SseEmitter mine = hub.subscribe(101L);
        SseEmitter otherTenant = hub.subscribe(202L);

        assertThat(hub.subscriberCount(101L)).isEqualTo(1);
        assertThat(hub.subscriberCount(202L)).isEqualTo(1);

        // 未初始化的 emitter send 进缓冲区不抛 IO 异常：对在线订阅者是一次成功投递（帧随初始化 flush）。
        hub.contentEnteredHumanReview(101L, PublicId.random());
        assertThat(hub.subscriberCount(101L)).isEqualTo(1);
        assertThat(hub.subscriberCount(202L)).isEqualTo(1);

        mine.complete();
        assertThat(hub.subscriberCount(101L)).as("onCompletion 回调必须摘除").isEqualTo(0);

        // 对另一租户扇出是独立集合：互不惊动（租户隔离）。
        hub.contentEnteredHumanReview(202L, PublicId.random());
        assertThat(hub.subscriberCount(202L)).isEqualTo(1);
    }

    @Test
    @DisplayName("订阅口：管理员拿到 SSE 流（connected 帧）；学生 403；未认证 401")
    void streamEndpointAuthAndWiring() throws Exception {
        hub = new AdminReviewNotificationHub(Runnable::run);
        MockMvc mvc = mvc();

        // 未认证 401 / 学生 403：都必须在流开始前以真实状态码到达（本方法调用栈内同步判定）。
        mvc.perform(get("/api/v2/admin/review-notifications/stream"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/admin/review-notifications/stream")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());

        // 管理员：进入异步流；首帧是 connected 注释（保活通道可用的确认）。
        MvcResult asyncResult = mvc.perform(get("/api/v2/admin/review-notifications/stream")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(request().asyncStarted())
                .andReturn();
        mvc.perform(asyncDispatch(asyncResult))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/event-stream"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("connected")));
        assertThat(hub.subscriberCount(101L)).isEqualTo(1);
    }
}
