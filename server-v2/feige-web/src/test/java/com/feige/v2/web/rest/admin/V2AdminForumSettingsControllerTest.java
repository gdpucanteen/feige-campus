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
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.ForumSettingsService;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 论坛设置中心：{@code GET /api/v2/admin/forum/settings}、{@code PUT .../forum/settings}
 * 与 {@code GET .../forum/settings/history}。
 *
 * <p>覆盖：读取投影（values/version）、保存走乐观锁并带回执（version 前进 + reason/updatedBy）、
 * 理由过短 400、非管理角色 403、未认证 401、版本冲突由服务抛 CONFLICT 时出 409。
 *
 * <p>W2-T-P1-001 补的两条：保存必须**另写一行审计**（before 是改之前的值、after 是改之后的值，
 * 只带本批改动键）；历史端点把审计行投影成 items，并且**不是**按操作者收窄的查询。
 */
@DisplayName("管理端 · 论坛设置中心")
class V2AdminForumSettingsControllerTest {

    private static final Map<String, Object> VALUES = Map.of(
            "reaction.publicKinds", "LIKE,AGREE,INSIGHTFUL,FUNNY,SAD",
            "reaction.primaryKind", "LIKE");
    private static final Map<String, Object> VALUES_BEFORE = Map.of(
            "reaction.publicKinds", "LIKE,AGREE,INSIGHTFUL,FUNNY,SAD",
            "reaction.primaryKind", "LIKE",
            "social.commentPageSize", 20);
    private static final Map<String, Object> VALUES_AFTER = Map.of(
            "reaction.publicKinds", "LIKE,AGREE,INSIGHTFUL,FUNNY,SAD",
            "reaction.primaryKind", "LIKE",
            "social.commentPageSize", 30);

    private ForumSettingsService settings;
    private AdminAuditService adminAudit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        settings = mock(ForumSettingsService.class);
        adminAudit = mock(AdminAuditService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminForumSettingsController(settings, adminAudit),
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
        when(settings.applyChange(any(), eq(3L), anyString(), eq(V2AdminEndpointHarness.ADMIN.value())))
                .thenReturn(new ForumSettingsService.Change(VALUES_BEFORE, 4L, VALUES_AFTER));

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
        verify(settings).applyChange(overrides.capture(), eq(3L), eq("调整评论页大小"),
                eq(V2AdminEndpointHarness.ADMIN.value()));
        org.assertj.core.api.Assertions.assertThat(overrides.getValue())
                .containsEntry("social.commentPageSize", 30);
    }

    @Test
    @DisplayName("PUT：一次保存必须留下审计行，before 是改之前的值（否则历史里全是“没变”）")
    void updateWritesAuditRowWithRealBeforeValue() throws Exception {
        when(settings.applyChange(any(), anyLong(), anyString(), anyString()))
                .thenReturn(new ForumSettingsService.Change(VALUES_BEFORE, 4L, VALUES_AFTER));

        mvc.perform(put("/api/v2/admin/forum/settings")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":3,\"reason\":\"调整评论页大小\","
                                + "\"overrides\":{\"social.commentPageSize\":30}}"))
                .andExpect(status().isOk());

        ArgumentCaptor<String> before = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(adminAudit).record(any(), eq(AdminAuditService.SensitiveAction.FORUM_SETTINGS_UPDATE),
                eq("forum_setting"), eq(null), eq("调整评论页大小"), eq(null),
                before.capture(), after.capture(), any(), any());
        org.assertj.core.api.Assertions.assertThat(before.getValue())
                .isEqualTo("social.commentPageSize=20");
        org.assertj.core.api.Assertions.assertThat(after.getValue())
                .startsWith("social.commentPageSize=30")
                .contains("version=4");
    }

    @Test
    @DisplayName("PUT：保存失败（版本冲突）不得写审计行")
    void failedUpdateWritesNoAudit() throws Exception {
        when(settings.applyChange(any(), anyLong(), anyString(), anyString()))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("设置已被他人修改，请刷新后重试"));

        mvc.perform(put("/api/v2/admin/forum/settings")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1,\"reason\":\"调整评论页大小\","
                                + "\"overrides\":{\"social.commentPageSize\":30}}"))
                .andExpect(status().isConflict());

        verifyNoInteractions(adminAudit);
    }

    @Test
    @DisplayName("GET /admin/forum/settings/history：把审计行投影成 items（含改之前/改之后）")
    void historyListsChanges() throws Exception {
        PublicId entryId = PublicId.random();
        PublicId actor = PublicId.random();
        OperationAuditGateway.OperationAuditEntry entry = new OperationAuditGateway.OperationAuditEntry(
                entryId, 1L, actor, ActorRole.PLATFORM_ADMIN, "FORUM_SETTINGS_UPDATE", "forum_setting",
                null, "social.commentPageSize=20", "social.commentPageSize=30;version=4",
                "调整评论页大小", null, "trace-1", "10.0.0.0/24", Instant.parse("2026-11-10T04:00:00Z"),
                OperationAuditGateway.Outcome.ALLOWED);
        when(adminAudit.listGlobalChanges(eq(AdminAuditService.SensitiveAction.FORUM_SETTINGS_UPDATE),
                eq("forum_setting"), eq(null), eq(20)))
                .thenReturn(CursorPage.of(List.of(entry), null));

        mvc.perform(get("/api/v2/admin/forum/settings/history").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(entryId.value()))
                .andExpect(jsonPath("$.items[0].actorRole").value("PLATFORM_ADMIN"))
                .andExpect(jsonPath("$.items[0].reason").value("调整评论页大小"))
                .andExpect(jsonPath("$.items[0].before").value("social.commentPageSize=20"))
                .andExpect(jsonPath("$.items[0].after").value("social.commentPageSize=30;version=4"))
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    @DisplayName("PUT：表态档位是字符串键，也必须能经写入口进来（原 ? extends Number 会把它挡成 400）")
    void updatesStringReactionKeys() throws Exception {
        when(settings.applyChange(any(), eq(3L), anyString(), anyString()))
                .thenReturn(new ForumSettingsService.Change(VALUES, 5L, VALUES));

        mvc.perform(put("/api/v2/admin/forum/settings")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":3,\"reason\":\"精简表态面板\","
                                + "\"overrides\":{\"reaction.publicKinds\":\"LIKE,AGREE\","
                                + "\"reaction.primaryKind\":\"AGREE\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(5));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> overrides = ArgumentCaptor.forClass(Map.class);
        verify(settings).applyChange(overrides.capture(), eq(3L), eq("精简表态面板"),
                eq(V2AdminEndpointHarness.ADMIN.value()));
        org.assertj.core.api.Assertions.assertThat(overrides.getValue())
                .containsEntry("reaction.publicKinds", "LIKE,AGREE")
                .containsEntry("reaction.primaryKind", "AGREE");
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
        when(settings.applyChange(any(), anyLong(), anyString(), anyString()))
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
