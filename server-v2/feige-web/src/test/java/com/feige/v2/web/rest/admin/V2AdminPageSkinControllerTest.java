package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Map;

import com.feige.v2.platform.operation.PageSkinService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 原生页皮肤管控（V159）：{@code GET/PUT /api/v2/admin/page-skins}。
 * 覆盖：读取、保存回执（reason/updatedBy）、reason 过短 400、冲突 409、未认证 401。
 * 逐 token 校验在 PageSkinServiceTest（本层只验证控制器边界）。
 */
@DisplayName("管理端 · 原生页皮肤")
class V2AdminPageSkinControllerTest {

    private static final Instant T0 = Instant.parse("2026-11-09T00:00:00Z");
    private static final Map<String, Map<String, String>> SKINS =
            Map.of("feed", Map.of("bg", "#101010", "text", "#ffffff", "radiusMd", "20"));

    private PageSkinService pageSkin;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        pageSkin = mock(PageSkinService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminPageSkinController(pageSkin),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET /admin/page-skins：返回 skins + version")
    void readsCatalog() throws Exception {
        when(pageSkin.current()).thenReturn(new PageSkinService.Resolved(SKINS, 2L, T0));

        mvc.perform(get("/api/v2/admin/page-skins").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.skins.feed.bg").value("#101010"))
                .andExpect(jsonPath("$.skins.feed.radiusMd").value("20"));
    }

    @Test
    @DisplayName("PUT：乐观锁推进，回执带 reason 与 updatedBy")
    void updatesCatalog() throws Exception {
        when(pageSkin.update(any(), eq(1L), eq("首页改深色"), eq(V2AdminEndpointHarness.ADMIN.value())))
                .thenReturn(2L);
        when(pageSkin.current()).thenReturn(new PageSkinService.Resolved(SKINS, 2L, T0));

        mvc.perform(put("/api/v2/admin/page-skins")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1,\"reason\":\"首页改深色\","
                                + "\"skins\":{\"feed\":{\"bg\":\"#101010\",\"text\":\"#ffffff\",\"radiusMd\":\"20\"}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.reason").value("首页改深色"))
                .andExpect(jsonPath("$.updatedBy").value(V2AdminEndpointHarness.ADMIN.value()));
        verify(pageSkin).update(any(), eq(1L), eq("首页改深色"), eq(V2AdminEndpointHarness.ADMIN.value()));
    }

    @Test
    @DisplayName("PUT：reason 过短（<2）契约层 400，不进服务")
    void shortReasonIsValidationFailed() throws Exception {
        mvc.perform(put("/api/v2/admin/page-skins")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1,\"reason\":\"x\","
                                + "\"skins\":{\"feed\":{\"bg\":\"#101010\"}}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(pageSkin);
    }

    @Test
    @DisplayName("PUT：版本冲突领域异常出 409")
    void conflictIsConflict() throws Exception {
        when(pageSkin.update(any(), anyLong(), anyString(), anyString()))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("页面皮肤并发保存冲突"));

        mvc.perform(put("/api/v2/admin/page-skins")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1,\"reason\":\"调整皮肤\","
                                + "\"skins\":{}}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    @DisplayName("未认证 → 401")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(get("/api/v2/admin/page-skins"))
                .andExpect(status().isUnauthorized());
    }
}
