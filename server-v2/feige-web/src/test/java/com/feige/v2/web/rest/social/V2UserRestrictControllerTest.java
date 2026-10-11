package com.feige.v2.web.rest.social;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.UserRestrictApplicationService;
import com.feige.v2.social.domain.UserRestrict;

/**
 * 用户限制交付面：{@code GET /api/v2/users/restricts} 与 {@code POST /api/v2/users/restricts}。
 *
 * <p>与拉黑同型（一个 POST 表达限制/取消，200），但方向语义不同：限制是静默单向的收件过滤。
 * 覆盖：限制/取消两向、列表投影、缺 Idempotency-Key 400、未认证 401、领域 404。
 */
@DisplayName("社交 · 用户限制")
class V2UserRestrictControllerTest {

    private static final PublicId TARGET = PublicId.random();
    private static final PublicId RESTRICT_ID = PublicId.random();
    private static final long TENANT_A = V2SocialEndpointHarness.TENANT_A;

    private UserRestrictApplicationService restricts;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        restricts = mock(UserRestrictApplicationService.class);
        mvc = V2SocialEndpointHarness.mvc(
                new V2UserRestrictController(restricts, V2SocialEndpointHarness.profiles()));
    }

    @Test
    @DisplayName("POST /users/restricts：restricted=true 返回 200 + 状态与时间戳")
    void restrictsTarget() throws Exception {
        when(restricts.restrict(any(), eq(TARGET)))
                .thenReturn(UserRestrict.create(RESTRICT_ID, TENANT_A, V2SocialEndpointHarness.STUDENT, TARGET,
                        V2SocialEndpointHarness.T0));

        mvc.perform(post("/api/v2/users/restricts")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET.value() + "\",\"restricted\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetUserId").value(TARGET.value()))
                .andExpect(jsonPath("$.restricted").value(true))
                .andExpect(jsonPath("$.restrictedAt").value("2026-03-01T00:00:00Z"));
    }

    @Test
    @DisplayName("POST /users/restricts：restricted=false 走取消，返回 200，不携带时间戳")
    void unrestrictsTarget() throws Exception {
        mvc.perform(post("/api/v2/users/restricts")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET.value() + "\",\"restricted\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.restricted").value(false))
                .andExpect(jsonPath("$.restrictedAt").doesNotExist());
    }

    @Test
    @DisplayName("GET /users/restricts：投影 userId/restrictedAt，游标与 hasMore 透传")
    void listsRestrictedUsers() throws Exception {
        when(restricts.listMine(any(), eq(TENANT_A), eq("cur-0"), eq(20)))
                .thenReturn(new CursorPage<>(List.of(UserRestrict.create(RESTRICT_ID, TENANT_A,
                        V2SocialEndpointHarness.STUDENT, TARGET, V2SocialEndpointHarness.T0)), "cur-1", true));

        mvc.perform(get("/api/v2/users/restricts").param("cursor", "cur-0")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].userId").value(TARGET.value()))
                .andExpect(jsonPath("$.items[0].restrictedAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.nextCursor").value("cur-1"))
                .andExpect(jsonPath("$.hasMore").value(true));
    }

    @Test
    @DisplayName("POST /users/restricts：目标不存在 → 领域 RESOURCE_NOT_FOUND 出 404")
    void restrictingMissingTargetIsNotFound() throws Exception {
        when(restricts.restrict(any(), eq(TARGET))).thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在"));

        mvc.perform(post("/api/v2/users/restricts")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET.value() + "\",\"restricted\":true}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("缺 Idempotency-Key → 400；未认证 → 401，都不进服务")
    void writeRequiresKeyAndAuth() throws Exception {
        String body = "{\"targetUserId\":\"" + TARGET.value() + "\",\"restricted\":true}";
        mvc.perform(post("/api/v2/users/restricts")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/users/restricts")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json").content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(restricts);
    }
}
