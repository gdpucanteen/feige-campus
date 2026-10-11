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
import com.feige.v2.social.application.UserBlockApplicationService;
import com.feige.v2.social.domain.UserBlock;

/**
 * 用户拉黑交付面：{@code GET /api/v2/users/blocks} 与 {@code POST /api/v2/users/blocks}。
 *
 * <p>状态设置范式：一个 POST 同时表达拉黑与解除，都是 200（幂等状态语义，不是 201）。
 * 覆盖：拉黑/解除两向、列表投影、缺 Idempotency-Key 400、未认证 401、领域 404（目标不存在）。
 */
@DisplayName("社交 · 用户拉黑")
class V2UserBlockControllerTest {

    private static final PublicId TARGET = PublicId.random();
    private static final PublicId BLOCK_ID = PublicId.random();
    private static final long TENANT_A = V2SocialEndpointHarness.TENANT_A;

    private UserBlockApplicationService blocks;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        blocks = mock(UserBlockApplicationService.class);
        mvc = V2SocialEndpointHarness.mvc(new V2UserBlockController(blocks, V2SocialEndpointHarness.profiles()));
    }

    @Test
    @DisplayName("POST /users/blocks：blocked=true 返回 200 + 状态与时间戳")
    void blocksTarget() throws Exception {
        when(blocks.block(any(), eq(TARGET)))
                .thenReturn(UserBlock.create(BLOCK_ID, TENANT_A, V2SocialEndpointHarness.STUDENT, TARGET,
                        V2SocialEndpointHarness.T0));

        mvc.perform(post("/api/v2/users/blocks")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET.value() + "\",\"blocked\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetUserId").value(TARGET.value()))
                .andExpect(jsonPath("$.blocked").value(true))
                .andExpect(jsonPath("$.blockedAt").value("2026-03-01T00:00:00Z"));
    }

    @Test
    @DisplayName("POST /users/blocks：blocked=false 走解除，返回 200，不携带时间戳（NON_NULL 省略）")
    void unblocksTarget() throws Exception {
        mvc.perform(post("/api/v2/users/blocks")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET.value() + "\",\"blocked\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetUserId").value(TARGET.value()))
                .andExpect(jsonPath("$.blocked").value(false))
                .andExpect(jsonPath("$.blockedAt").doesNotExist());
    }

    @Test
    @DisplayName("GET /users/blocks：投影 userId/blockedAt，游标与 hasMore 透传")
    void listsBlockedUsers() throws Exception {
        when(blocks.listMine(any(), eq(TENANT_A), eq("cur-0"), eq(20)))
                .thenReturn(new CursorPage<>(List.of(UserBlock.create(BLOCK_ID, TENANT_A,
                        V2SocialEndpointHarness.STUDENT, TARGET, V2SocialEndpointHarness.T0)), "cur-1", true));

        mvc.perform(get("/api/v2/users/blocks").param("cursor", "cur-0")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].userId").value(TARGET.value()))
                .andExpect(jsonPath("$.items[0].blockedAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.nextCursor").value("cur-1"))
                .andExpect(jsonPath("$.hasMore").value(true));
    }

    @Test
    @DisplayName("POST /users/blocks：目标不存在 → 领域 RESOURCE_NOT_FOUND 出 404")
    void blockingMissingTargetIsNotFound() throws Exception {
        when(blocks.block(any(), eq(TARGET))).thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在"));

        mvc.perform(post("/api/v2/users/blocks")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetUserId\":\"" + TARGET.value() + "\",\"blocked\":true}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("缺 Idempotency-Key → 400；未认证 → 401，都不进服务")
    void writeRequiresKeyAndAuth() throws Exception {
        String body = "{\"targetUserId\":\"" + TARGET.value() + "\",\"blocked\":true}";
        mvc.perform(post("/api/v2/users/blocks")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/users/blocks")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json").content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(blocks);
    }
}
