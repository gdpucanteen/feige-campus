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

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.platform.operation.ForumSettingsService;

/**
 * 论坛设置中心：{@code GET /api/v2/admin/forum/settings} 与 {@code PUT .../forum/settings}。
 *
 * <p>覆盖：读取投影（values/version）、保存走乐观锁并带回执（version 前进 + reason/updatedBy）、
 * 理由过短 400、非管理角色 403、未认证 401、版本冲突由服务抛 CONFLICT 时出 409。
 */
@DisplayName("管理端 · 论坛设置中心")
class V2AdminForumSettingsControllerTest {

    private static final Map<String, Object> VALUES = Map.of(
            "reaction.publicKinds", "LIKE,AGREE,INSIGHTFUL,FUNNY,SAD",
            "reaction.primaryKind", "LIKE");

    private ForumSettingsService settings;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        settings = mock(ForumSettingsService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminForumSettingsController(settings),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET /admin/forum/settings：返回当前 values 与 version")
    void readsSettings() throws Exception {
        when(settings.current()).thenReturn(new ForumSettingsService.Resolved(VALUES, 3L));

        mvc.perform(get("/api/v2/admin/forum/settings").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.values['reaction.primaryKind']").value("LIKE"));
    }

    @Test
    @DisplayName("PUT /admin/forum/settings：乐观锁推进版本，回执带 reason 与 updatedBy")
    void updatesSettings() throws Exception {
        when(settings.update(any(), eq(3L), anyString(), eq(V2AdminEndpointHarness.ADMIN.value()))).thenReturn(4L);
        when(settings.current()).thenReturn(new ForumSettingsService.Resolved(VALUES, 4L));

        mvc.perform(put("/api/v2/admin/forum/settings")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":3,\"reason\":\"调整评论页大小\","
                                + "\"overrides\":{\"social.commentPageSize\":30}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.reason").value("调整评论页大小"))
                .andExpect(jsonPath("$.updatedBy").value(V2AdminEndpointHarness.ADMIN.value()));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> overrides = ArgumentCaptor.forClass(Map.class);
        verify(settings).update(overrides.capture(), eq(3L), eq("调整评论页大小"),
                eq(V2AdminEndpointHarness.ADMIN.value()));
        org.assertj.core.api.Assertions.assertThat(overrides.getValue())
                .containsEntry("social.commentPageSize", 30);
    }

    @Test
    @DisplayName("PUT：reason 过短（<2）在契约层 400，不进服务")
    void shortReasonIsValidationFailed() throws Exception {
        mvc.perform(put("/api/v2/admin/forum/settings")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":3,\"reason\":\"x\",\"overrides\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(settings);
    }

    @Test
    @DisplayName("PUT：版本冲突时领域 CONFLICT 出 409")
    void versionConflictIsConflict() throws Exception {
        when(settings.update(any(), anyLong(), anyString(), anyString()))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("设置已被他人修改，请刷新后重试"));

        mvc.perform(put("/api/v2/admin/forum/settings")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1,\"reason\":\"调整评论页大小\","
                                + "\"overrides\":{\"social.commentPageSize\":30}}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    @DisplayName("非管理角色 403；未认证 401，都不进服务")
    void authorizationBoundaries() throws Exception {
        mvc.perform(get("/api/v2/admin/forum/settings").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v2/admin/forum/settings"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(settings);
    }
}
