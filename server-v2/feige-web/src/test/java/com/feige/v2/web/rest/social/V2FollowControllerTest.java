package com.feige.v2.web.rest.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.FollowApplicationService;
import com.feige.v2.social.application.SocialCommandContext;

/**
 * 关注交付面行为：{@code GET/POST /api/v2/follows} 各覆盖 happy path、未认证 401、一条领域错误。
 *
 * <p>关注列表与被隐私策略拒绝的关注动作都<em>必须</em>保持领域给出的错误码：把 403 兜成空列表，
 * 等于让"对方是否把主页设了私"变成可由响应形状反推的信号。
 */
@DisplayName("社交 · 关注")
class V2FollowControllerTest {

    private static final PublicId TARGET_ID = PublicId.random();

    private FollowApplicationService follows;
    private StudentVerificationApplicationService profiles;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        follows = mock(FollowApplicationService.class);
        profiles = V2SocialEndpointHarness.profiles();
        mvc = V2SocialEndpointHarness.mvc(new V2FollowController(follows, profiles));
    }

    private static FollowApplicationService.FollowEntry entry(PublicId userId, String handle) {
        return entry(userId, handle, false);
    }

    private static FollowApplicationService.FollowEntry entry(PublicId userId, String handle, boolean viewerFollows) {
        return new FollowApplicationService.FollowEntry(userId, handle, VerificationStatus.VERIFIED,
                V2SocialEndpointHarness.T0, viewerFollows);
    }

    // ------------------------------------------------------------------ GET 列表

    @Test
    @DisplayName("GET /follows：缺省 relation=FOLLOWING、target=当前用户，条目翻成契约 Follow")
    void listsMyFollowing() throws Exception {
        // total 与 items 长度刻意不等：隐私过滤会让人不进 items，但关系仍计入总数（论坛 P3-8）
        when(follows.entries(any(), any(), eq(false), isNull(), anyInt()))
                .thenReturn(new FollowApplicationService.FollowListResult(List.of(entry(TARGET_ID, "肥哥", true)),
                        null, false, 137));

        mvc.perform(get("/api/v2/follows")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].userId").value(TARGET_ID.value()))
                .andExpect(jsonPath("$.items[0].userId").isString())
                .andExpect(jsonPath("$.items[0].handle").value("肥哥"))
                .andExpect(jsonPath("$.items[0].verification").value("VERIFIED"))
                .andExpect(jsonPath("$.items[0].followedAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.items[0].followedAt").isString())
                .andExpect(jsonPath("$.items[0].avatarUrl").doesNotExist())
                .andExpect(jsonPath("$.items[0].viewerFollows").value(true))
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.total").value(137))
                .andExpect(jsonPath("$.total").isNumber());

        ArgumentCaptor<ViewerAccess> viewer = ArgumentCaptor.forClass(ViewerAccess.class);
        verify(follows).entries(viewer.capture(), eq(V2SocialEndpointHarness.STUDENT), eq(false), isNull(), eq(20));
        assertThat(viewer.getValue().actorId()).isEqualTo(V2SocialEndpointHarness.STUDENT);
        assertThat(viewer.getValue().activeTenantId()).isEqualTo(V2SocialEndpointHarness.TENANT_A);
        assertThat(viewer.getValue().verification()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(viewer.getValue().policyVersion()).isEqualTo(7L);
    }

    @Test
    @DisplayName("GET /follows?relation=FOLLOWERS&userId=…：查他人粉丝集合时 target 取查询参数")
    void listsFollowersOfAnotherUser() throws Exception {
        when(follows.entries(any(), any(), eq(true), any(), anyInt()))
                .thenReturn(new FollowApplicationService.FollowListResult(
                        List.of(entry(V2SocialEndpointHarness.STUDENT, "我自己", false)), "cursor-2", true, 2048));

        mvc.perform(get("/api/v2/follows")
                        .header("Authorization", "Bearer student-token")
                        .param("relation", "FOLLOWERS")
                        .param("userId", TARGET_ID.value())
                        .param("cursor", "cursor-1")
                        .param("limit", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].userId").value(V2SocialEndpointHarness.STUDENT.value()))
                .andExpect(jsonPath("$.items[0].viewerFollows").value(false))
                .andExpect(jsonPath("$.nextCursor").value("cursor-2"))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.total").value(2048));

        verify(follows).entries(any(), eq(TARGET_ID), eq(true), eq("cursor-1"), eq(50));
    }

    @Test
    @DisplayName("GET /follows：目标用户主页不可见 → 领域 ACCESS_DENIED 出 403，不兜成空页")
    void privateProfileKeepsDomainError() throws Exception {
        when(follows.entries(any(), any(), anyBoolean(), any(), anyInt()))
                .thenThrow(ErrorCode.ACCESS_DENIED.of("该用户主页不可见"));

        mvc.perform(get("/api/v2/follows")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("GET /follows：userId 非 UUIDv7 → 400，不透传进领域")
    void malformedUserIdIsRejected() throws Exception {
        mvc.perform(get("/api/v2/follows")
                        .header("Authorization", "Bearer student-token")
                        .param("userId", "42"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(follows);
    }

    // ------------------------------------------------------------------ POST 关注/取关

    @Test
    @DisplayName("POST /follows：契约是 200（关系状态被设定），响应回当前关系")
    void followsUser() throws Exception {
        when(follows.setFollow(any(), any(), eq(true)))
                .thenReturn(new FollowApplicationService.FollowStateView(TARGET_ID, true,
                        V2SocialEndpointHarness.T0));

        mvc.perform(post("/api/v2/follows")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET_ID.value() + "\",\"follow\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetUserId").value(TARGET_ID.value()))
                .andExpect(jsonPath("$.targetUserId").isString())
                .andExpect(jsonPath("$.following").value(true))
                .andExpect(jsonPath("$.following").isBoolean())
                .andExpect(jsonPath("$.followedAt").value("2026-03-01T00:00:00Z"));

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        verify(follows).setFollow(ctx.capture(), eq(TARGET_ID), eq(true));
        assertThat(ctx.getValue().actorId()).isEqualTo(V2SocialEndpointHarness.STUDENT);
        assertThat(ctx.getValue().tenantId()).isEqualTo(V2SocialEndpointHarness.TENANT_A);
        assertThat(ctx.getValue().idempotencyKey()).isNotNull();
    }

    @Test
    @DisplayName("POST /follows（follow=false）：取关回 following=false 且不带 followedAt")
    void unfollowsUser() throws Exception {
        when(follows.setFollow(any(), any(), eq(false)))
                .thenReturn(new FollowApplicationService.FollowStateView(TARGET_ID, false, null));

        mvc.perform(post("/api/v2/follows")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET_ID.value() + "\",\"follow\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.following").value(false))
                .andExpect(jsonPath("$.followedAt").doesNotExist());
    }

    @Test
    @DisplayName("POST /follows：隐私策略不允许关注 → 领域 ACCESS_DENIED 出 403")
    void forbiddenFollowKeepsDomainError() throws Exception {
        when(follows.setFollow(any(), any(), eq(true)))
                .thenThrow(ErrorCode.ACCESS_DENIED.of("不允许关注该用户"));

        mvc.perform(post("/api/v2/follows")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET_ID.value() + "\",\"follow\":true}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("POST /follows：目标用户不存在 → 领域 RESOURCE_NOT_FOUND 出 404（契约声明了 404）")
    void missingTargetUserIsNotFound() throws Exception {
        when(follows.setFollow(any(), any(), eq(true)))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在"));

        mvc.perform(post("/api/v2/follows")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET_ID.value() + "\",\"follow\":true}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    // ------------------------------------------------------------------ 横切：认证与幂等

    @Test
    @DisplayName("未认证：两条路由都 401 TENANT_CONTEXT_MISSING，不进 Controller")
    void unauthenticatedIsRejectedOnEveryRoute() throws Exception {
        mvc.perform(get("/api/v2/follows"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(post("/api/v2/follows")
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET_ID.value() + "\",\"follow\":true}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(follows);
    }

    @Test
    @DisplayName("POST /follows 缺 Idempotency-Key 或缺 follow 字段 → 400")
    void writeRequiresIdempotencyKeyAndBothFields() throws Exception {
        mvc.perform(post("/api/v2/follows")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET_ID.value() + "\",\"follow\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/follows")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET_ID.value() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(follows);
    }
}
