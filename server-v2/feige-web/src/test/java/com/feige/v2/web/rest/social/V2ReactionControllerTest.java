package com.feige.v2.web.rest.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.ReactionApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;

/**
 * 表态交付面行为：{@code POST /api/v2/reactions} 与 {@code DELETE /api/v2/reactions/{id}}
 * 各覆盖 happy path、未认证 401、一条领域错误，外加"取值域只能到契约枚举"这一条——
 * 收藏与转发各有自己的入口，本路由不得成为写 FAVORITE/REPOST 事实的后门。
 */
@DisplayName("社交 · 表态")
class V2ReactionControllerTest {

    private static final PublicId TARGET_ID = PublicId.random();
    private static final PublicId REACTION_ID = PublicId.random();
    private static final Instant CREATED_AT = V2SocialEndpointHarness.T0;

    private ReactionApplicationService reactions;
    private com.feige.v2.social.application.ReactionDisplayAdjustmentApplicationService adjustments;
    private StudentVerificationApplicationService profiles;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reactions = mock(ReactionApplicationService.class);
        adjustments = mock(com.feige.v2.social.application.ReactionDisplayAdjustmentApplicationService.class);
        when(adjustments.get(anyLong(), any(), any())).thenReturn(
                new com.feige.v2.social.application.ReactionDisplayAdjustmentApplicationService.AdjustmentView(5L, 2L, 7L, 1L));
        profiles = V2SocialEndpointHarness.profiles();
        mvc = V2SocialEndpointHarness.mvc(new V2ReactionController(reactions, adjustments, profiles));
    }

    private static ReactionApplicationService.ReactionFactView fact(boolean created) {
        return new ReactionApplicationService.ReactionFactView(REACTION_ID, ReactionTargetType.CONTENT, TARGET_ID,
                ReactionKind.LIKE, 7L, CREATED_AT, created);
    }

    // ------------------------------------------------------------------ POST 表态

    @Test
    @DisplayName("POST /reactions：201 返回表态事实本身，targetId/kind 与请求一致")
    void createsReaction() throws Exception {
        when(reactions.apply(any(), any(), any(), any())).thenReturn(fact(true));

        mvc.perform(post("/api/v2/reactions")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetType\":\"CONTENT\",\"targetId\":\"" + TARGET_ID.value()
                                + "\",\"kind\":\"LIKE\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(REACTION_ID.value()))
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.targetId").value(TARGET_ID.value()))
                .andExpect(jsonPath("$.targetId").isString())
                .andExpect(jsonPath("$.targetType").value("CONTENT"))
                .andExpect(jsonPath("$.kind").value("LIKE"))
                .andExpect(jsonPath("$.totalCounter").value(7))
                .andExpect(jsonPath("$.totalCounter").isNumber())
                .andExpect(jsonPath("$.actualReactionCount").value(5))
                .andExpect(jsonPath("$.reactionCount").value(7))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.created").doesNotExist());

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        verify(reactions).apply(ctx.capture(), eq(TARGET_ID), eq(ReactionTargetType.CONTENT), eq(ReactionKind.LIKE));
        assertThat(ctx.getValue().actorId()).isEqualTo(V2SocialEndpointHarness.STUDENT);
        assertThat(ctx.getValue().role()).isEqualTo(ActorRole.STUDENT);
        assertThat(ctx.getValue().tenantId()).isEqualTo(V2SocialEndpointHarness.TENANT_A);
        assertThat(ctx.getValue().policyVersion()).isEqualTo(7L);
        assertThat(ctx.getValue().idempotencyKey()).isNotNull();
    }

    @Test
    @DisplayName("POST /reactions 幂等重放：视图取领域回传的首次事实，不回显请求里的档位")
    void replaysExistingReaction() throws Exception {
        when(reactions.apply(any(), any(), any(), any())).thenReturn(fact(false));

        mvc.perform(post("/api/v2/reactions")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetType\":\"COMMENT\",\"targetId\":\"" + TARGET_ID.value()
                                + "\",\"kind\":\"INSIGHTFUL\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(REACTION_ID.value()))
                .andExpect(jsonPath("$.targetType").value("CONTENT"))
                .andExpect(jsonPath("$.kind").value("LIKE"));
    }

    @Test
    @DisplayName("POST /reactions：契约只承认五个公开档位 → FAVORITE 被 Jackson 拒成 400，不进领域")
    void favoriteKindIsOutOfContractRange() throws Exception {
        mvc.perform(post("/api/v2/reactions")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetType\":\"CONTENT\",\"targetId\":\"" + TARGET_ID.value()
                                + "\",\"kind\":\"FAVORITE\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(reactions);
    }

    @Test
    @DisplayName("POST /reactions：USER 目标不在契约取值域内 → 400")
    void userTargetIsOutOfContractRange() throws Exception {
        mvc.perform(post("/api/v2/reactions")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetType\":\"USER\",\"targetId\":\"" + TARGET_ID.value()
                                + "\",\"kind\":\"LIKE\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(reactions);
    }

    @Test
    @DisplayName("POST /reactions：读不到就做不到的判定留在领域 → CONTENT_VISIBILITY_DENIED 出 403")
    void deniedTargetKeepsDomainError() throws Exception {
        when(reactions.apply(any(), any(), any(), any()))
                .thenThrow(ErrorCode.CONTENT_VISIBILITY_DENIED.of("当前身份不能对该目标作出反应"));

        mvc.perform(post("/api/v2/reactions")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetType\":\"CONTENT\",\"targetId\":\"" + TARGET_ID.value()
                                + "\",\"kind\":\"AGREE\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CONTENT_VISIBILITY_DENIED"));
    }

    @Test
    @DisplayName("POST /reactions：目标是他校内容 → 领域 TENANT_MISMATCH 出 403")
    void crossTenantTargetIsDenied() throws Exception {
        when(reactions.apply(any(), any(), any(), any()))
                .thenThrow(ErrorCode.TENANT_MISMATCH.of("目标记录租户 202 与当前租户 101 不一致"));

        mvc.perform(post("/api/v2/reactions")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetType\":\"CONTENT\",\"targetId\":\"" + TARGET_ID.value()
                                + "\",\"kind\":\"LIKE\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_MISMATCH"));
    }

    // ------------------------------------------------------------------ DELETE 撤回

    @Test
    @DisplayName("DELETE /reactions/{id}：204 无响应体，按事实 ID 撤回自己的生效表态")
    void deletesReaction() throws Exception {
        when(reactions.cancelById(any(), any())).thenReturn(true);

        mvc.perform(delete("/api/v2/reactions/{id}", REACTION_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(reactions).cancelById(any(), eq(REACTION_ID));
    }

    @Test
    @DisplayName("DELETE /reactions/{id}：事实不存在或不属于本人 → 领域 RESOURCE_NOT_FOUND 出 404")
    void missingReactionIsNotFound() throws Exception {
        when(reactions.cancelById(any(), any()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("表态不存在或已撤回"));

        mvc.perform(delete("/api/v2/reactions/{id}", REACTION_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    // ------------------------------------------------------------------ 横切：认证与幂等

    @Test
    @DisplayName("未认证：两条路由都 401 TENANT_CONTEXT_MISSING，不进 Controller")
    void unauthenticatedIsRejectedOnEveryRoute() throws Exception {
        mvc.perform(post("/api/v2/reactions")
                        .contentType("application/json")
                        .content("{\"targetType\":\"CONTENT\",\"targetId\":\"" + TARGET_ID.value()
                                + "\",\"kind\":\"LIKE\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(delete("/api/v2/reactions/{id}", REACTION_ID.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(reactions);
    }

    @Test
    @DisplayName("缺 Idempotency-Key：POST 与 DELETE 都 400（契约声明该头对写操作必填）")
    void writesRequireIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/reactions")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"targetType\":\"CONTENT\",\"targetId\":\"" + TARGET_ID.value()
                                + "\",\"kind\":\"LIKE\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(delete("/api/v2/reactions/{id}", REACTION_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(reactions);
    }

    @Test
    @DisplayName("路径 ID 非 UUIDv7 → 400；坏令牌在过滤器就被拒 401")
    void malformedInputStaysAtTheEdge() throws Exception {
        mvc.perform(delete("/api/v2/reactions/{id}", "not-a-uuid")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(delete("/api/v2/reactions/{id}", REACTION_ID.value())
                        .header("Authorization", "Bearer stale-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_REVOKED"));
        verifyNoInteractions(reactions);
    }

    // ------------------------------------------------------------------ GET 互动明细（作者可见）

    @Test
    @DisplayName("GET actors：投影分页三元组，handle/kind 原样透传；kind 过滤参数到达服务")
    void listsActorsForAuthor() throws Exception {
        PublicId actorId = PublicId.random();
        when(reactions.pageOfActors(any(), any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new com.feige.v2.kernel.pagination.CursorPage<>(
                        List.of(new ReactionApplicationService.ReactionActorView(actorId, ReactionKind.LIKE,
                                "同学甲", CREATED_AT)),
                        "cursor-1", true));

        mvc.perform(get("/api/v2/reactions/{targetType}/{targetId}/actors", "CONTENT", TARGET_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].actorId").value(actorId.value()))
                .andExpect(jsonPath("$.items[0].kind").value("LIKE"))
                .andExpect(jsonPath("$.items[0].handle").value("同学甲"))
                .andExpect(jsonPath("$.items[0].createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.nextCursor").value("cursor-1"))
                .andExpect(jsonPath("$.hasMore").value(true));

        mvc.perform(get("/api/v2/reactions/{targetType}/{targetId}/actors", "CONTENT", TARGET_ID.value())
                        .param("kind", "AGREE")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk());
        verify(reactions).pageOfActors(any(), eq(ReactionTargetType.CONTENT), eq(TARGET_ID),
                eq(ReactionKind.AGREE), isNull(), eq(20));
    }

    @Test
    @DisplayName("GET actors：非作者 403 由服务裁决出 403；未认证 401 不进 Controller")
    void actorsAuthorizationBoundaries() throws Exception {
        when(reactions.pageOfActors(any(), any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenThrow(ErrorCode.ACCESS_DENIED.of("只有作者可以查看互动明细"));

        mvc.perform(get("/api/v2/reactions/{targetType}/{targetId}/actors", "CONTENT", TARGET_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        mvc.perform(get("/api/v2/reactions/{targetType}/{targetId}/actors", "CONTENT", TARGET_ID.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }
}
