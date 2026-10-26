package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AgreementDocument;
import com.feige.v2.platform.operation.AgreementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 协议/政策文档管理端（V109）：{@code /api/v2/admin/agreements/**}。
 *
 * <p>覆盖：列表形状、详情、改写落审计、发布/下线落审计、reason 过短 400、非管理 403、
 * 未登录 401。状态机合法性在 {@code AgreementServiceTest} 单测。
 */
@DisplayName("管理端 · 协议/政策文档（V109）")
class V2AdminAgreementControllerTest {

    private static final Instant T0 = Instant.parse("2026-10-25T08:00:00Z");

    private AgreementService agreements;
    private V2AdminEndpointHarness.RecordingAudit auditGateway;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        agreements = mock(AgreementService.class);
        auditGateway = new V2AdminEndpointHarness.RecordingAudit();
        AdminAuditService audit = V2AdminEndpointHarness.adminAudit(auditGateway);
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminAgreementController(agreements, audit),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET /admin/agreements：返回瘦身列表（不含正文）")
    void listReturnsSummaries() throws Exception {
        when(agreements.listAll()).thenReturn(List.of(
                new AgreementDocument.Summary(AgreementDocument.KEY_USER_AGREEMENT, "用户协议",
                        "v0.1", AgreementDocument.Status.DRAFT, "system", T0),
                new AgreementDocument.Summary(AgreementDocument.KEY_PRIVACY_POLICY, "隐私政策",
                        "v1.0", AgreementDocument.Status.PUBLISHED, "admin-1", T0)));

        mvc.perform(get("/api/v2/admin/agreements").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].docKey").value("USER_AGREEMENT"))
                .andExpect(jsonPath("$.items[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.items[1].docKey").value("PRIVACY_POLICY"))
                .andExpect(jsonPath("$.items[1].status").value("PUBLISHED"));
    }

    @Test
    @DisplayName("GET /admin/agreements/{docKey}：返回含正文的详情")
    void detailReturnsFullDoc() throws Exception {
        when(agreements.getByKey("USER_AGREEMENT")).thenReturn(sample("USER_AGREEMENT",
                "用户协议", "<h1>用户协议</h1>", "v0.1", AgreementDocument.Status.DRAFT, "system"));

        mvc.perform(get("/api/v2/admin/agreements/USER_AGREEMENT").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.docKey").value("USER_AGREEMENT"))
                .andExpect(jsonPath("$.title").value("用户协议"))
                .andExpect(jsonPath("$.content").value("<h1>用户协议</h1>"))
                .andExpect(jsonPath("$.version").value("v0.1"))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    @DisplayName("PUT /admin/agreements/{docKey}：改写后落 AGREEMENT_UPDATE 审计")
    void updateRecordsAudit() throws Exception {
        when(agreements.update(eq("USER_AGREEMENT"), eq("用户协议 v1"), eq("<p>新</p>"),
                eq("v1.0"), any())).thenReturn(sample("USER_AGREEMENT", "用户协议 v1",
                "<p>新</p>", "v1.0", AgreementDocument.Status.DRAFT, "admin-1"));

        mvc.perform(put("/api/v2/admin/agreements/USER_AGREEMENT")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"用户协议 v1\",\"content\":\"<p>新</p>\","
                                + "\"version\":\"v1.0\",\"reason\":\"法务定稿\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value("v1.0"));

        assertThatAuditContains("AGREEMENT_UPDATE", "USER_AGREEMENT");
    }

    @Test
    @DisplayName("PUT：reason 过短在契约层 400，不进服务")
    void shortReasonRejected() throws Exception {
        mvc.perform(put("/api/v2/admin/agreements/USER_AGREEMENT")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"t\",\"content\":\"<p>c</p>\",\"version\":\"v1\",\"reason\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(agreements);
    }

    @Test
    @DisplayName("POST /admin/agreements/{docKey}/publish：发布后落 AGREEMENT_PUBLISH 审计")
    void publishRecordsAudit() throws Exception {
        when(agreements.publish(eq("USER_AGREEMENT"), any()))
                .thenReturn(sample("USER_AGREEMENT", "用户协议", "<p>c</p>", "v1.0",
                        AgreementDocument.Status.PUBLISHED, "admin-1"));

        mvc.perform(post("/api/v2/admin/agreements/USER_AGREEMENT/publish")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"法务审定通过\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        assertThatAuditContains("AGREEMENT_PUBLISH", "USER_AGREEMENT");
    }

    @Test
    @DisplayName("POST /admin/agreements/{docKey}/offline：下线后落 AGREEMENT_OFFLINE 审计")
    void offlineRecordsAudit() throws Exception {
        when(agreements.offline(eq("PRIVACY_POLICY"), any()))
                .thenReturn(sample("PRIVACY_POLICY", "隐私政策", "<p>c</p>", "v1.0",
                        AgreementDocument.Status.OFFLINE, "admin-1"));

        mvc.perform(post("/api/v2/admin/agreements/PRIVACY_POLICY/offline")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"合规整改下线\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OFFLINE"));

        assertThatAuditContains("AGREEMENT_OFFLINE", "PRIVACY_POLICY");
    }

    @Test
    @DisplayName("非管理角色 403；未认证 401，都不进服务")
    void authorizationBoundaries() throws Exception {
        mvc.perform(get("/api/v2/admin/agreements").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v2/admin/agreements"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(agreements);
    }

    // ------------------------------------------------------------------ 私有

    private static AgreementDocument sample(String key, String title, String content, String version,
                                            AgreementDocument.Status status, String updatedBy) {
        return new AgreementDocument(key, title, content, version, status, updatedBy, T0, T0);
    }

    private void assertThatAuditContains(String action, String docKey) {
        org.assertj.core.api.Assertions.assertThat(auditGateway.appended)
                .anySatisfy(entry -> {
                    org.assertj.core.api.Assertions.assertThat(entry.action()).isEqualTo(action);
                    org.assertj.core.api.Assertions.assertThat(entry.afterSummary())
                            .contains("docKey=" + docKey);
                });
    }
}
