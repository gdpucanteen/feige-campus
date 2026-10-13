package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.application.SensitiveWordService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 管理端本地敏感词库端点（V82）：{@code /api/v2/admin/sensitive-words**} 的列表 / 批量添加 /
 * 启停 / 删除，与"全部写动作落 operation_audit"的承诺。角色口径是校级管理员档：
 * student-token（内置学生）403、未认证 401，服务 mock 一层都不进。
 *
 * <p>审计用真的 {@code AdminAuditService} 套 RecordingAudit（见台架）：断言动作码、
 * 理由与"一次请求 = 一行审计"，mock 审计服务就只剩自说自话。
 */
@DisplayName("管理端 · 本地敏感词库")
class V2AdminSensitiveWordControllerTest {

    private static final PublicId WORD_ID = PublicId.random();
    private static final Instant T0 = V2AdminEndpointHarness.T0;

    private SensitiveWordService words;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private org.springframework.test.web.servlet.MockMvc mvc;

    @BeforeEach
    void setUp() {
        words = mock(SensitiveWordService.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        AdminAuditService adminAudit = V2AdminEndpointHarness.adminAudit(audit);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminSensitiveWordController(words, adminAudit),
                V2AdminEndpointHarness.tenants());
    }

    private static SensitiveWordService.WordView view(String word) {
        return new SensitiveWordService.WordView(WORD_ID.value(), word, true, 0L, T0, T0);
    }

    @Test
    @DisplayName("GET /admin/sensitive-words：列表透传 enabled 过滤与租户谓词")
    void listsWords() throws Exception {
        when(words.list(eq(V2AdminEndpointHarness.TENANT_A), isNull(), eq(200)))
                .thenReturn(List.of(view("刷单")));
        when(words.list(eq(V2AdminEndpointHarness.TENANT_A), eq(false), eq(50)))
                .thenReturn(List.of());

        mvc.perform(get("/api/v2/admin/sensitive-words")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(WORD_ID.value()))
                .andExpect(jsonPath("$.items[0].word").value("刷单"))
                .andExpect(jsonPath("$.items[0].enabled").value(true));

        mvc.perform(get("/api/v2/admin/sensitive-words")
                        .header("Authorization", "Bearer admin-token")
                        .param("enabled", "false")
                        .param("limit", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    @DisplayName("POST /admin/sensitive-words：批量添加回执 + SENSITIVE_WORD_ADD 审计一行（理由随行）")
    void addsWordsWithAudit() throws Exception {
        when(words.addWords(eq(V2AdminEndpointHarness.TENANT_A), anyList()))
                .thenReturn(new SensitiveWordService.AddResult(List.of(view("刷单")), List.of("代写")));

        mvc.perform(post("/api/v2/admin/sensitive-words")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"words\":[\"刷单\",\"代写\"],\"reason\":\"封禁通告新增话术\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].word").value("刷单"))
                .andExpect(jsonPath("$.duplicateWords[0]").value("代写"));

        assertThat(audit.appended).hasSize(1);
        OperationAuditGateway.OperationAuditEntry entry = audit.appended.get(0);
        assertThat(entry.action()).isEqualTo(AdminAuditService.SensitiveAction.SENSITIVE_WORD_ADD.actionCode());
        assertThat(entry.reason()).isEqualTo("封禁通告新增话术");
        assertThat(entry.targetType()).isEqualTo("sensitive_word");
        assertThat(entry.afterSummary()).contains("新增 1 个").contains("重复跳过 1 个");
    }

    @Test
    @DisplayName("POST /admin/sensitive-words/{id}/state：启停走版本 CAS，审计按影响方向归档")
    void togglesStateWithCasAndAudit() throws Exception {
        when(words.setEnabled(eq(V2AdminEndpointHarness.TENANT_A), eq(WORD_ID), eq(false), eq(3L)))
                .thenReturn(new SensitiveWordService.WordView(WORD_ID.value(), "刷单", false, 4L, T0, T0));

        mvc.perform(post("/api/v2/admin/sensitive-words/" + WORD_ID.value() + "/state")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"enabled\":false,\"expectedRevision\":3,\"reason\":\"误报停用观察\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(WORD_ID.value()))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.revision").value(4));

        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.SENSITIVE_WORD_REMOVE.actionCode());
    }

    @Test
    @DisplayName("DELETE /admin/sensitive-words/{id}：204 + SENSITIVE_WORD_REMOVE 审计；行不在 404 不留审计")
    void removesWordWithAudit() throws Exception {
        when(words.find(V2AdminEndpointHarness.TENANT_A, WORD_ID)).thenReturn(Optional.of(view("刷单")));
        when(words.find(V2AdminEndpointHarness.TENANT_A, PublicId.random())).thenReturn(Optional.empty());

        mvc.perform(delete("/api/v2/admin/sensitive-words/" + WORD_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "词表清理，改用平台级词库"))
                .andExpect(status().isNoContent());

        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.SENSITIVE_WORD_REMOVE.actionCode());
        assertThat(audit.appended.get(0).beforeSummary()).contains("刷单");
    }

    @Test
    @DisplayName("角色与校验边界：学生 403 / 未认证 401 / 理由缺失 400，一律不进服务、不留审计")
    void authorizationAndValidationBoundaries() throws Exception {
        mvc.perform(get("/api/v2/admin/sensitive-words")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v2/admin/sensitive-words"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        // 批量添加理由缺失：@Valid 校验先挡（400），服务与审计零交互。
        mvc.perform(post("/api/v2/admin/sensitive-words")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"words\":[\"刷单\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        // 删除理由缺失：审计服务的理由闸（400），同样动作不生效。
        mvc.perform(delete("/api/v2/admin/sensitive-words/" + WORD_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(words);
        assertThat(audit.appended).isEmpty();
    }
}
