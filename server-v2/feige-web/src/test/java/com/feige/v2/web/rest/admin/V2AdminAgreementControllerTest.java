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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AgreementDocument;
import com.feige.v2.platform.operation.AgreementDirectory;
import com.feige.v2.platform.operation.AgreementDocumentPage;
import com.feige.v2.platform.operation.AgreementService;
import com.feige.v2.platform.operation.AgreementActionPolicy;
import com.feige.v2.platform.operation.AgreementActionPolicyService;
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
    private IdempotentRequestLog idempotency;
    private AgreementActionPolicyService actionPolicies;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        agreements = mock(AgreementService.class);
        auditGateway = new V2AdminEndpointHarness.RecordingAudit();
        idempotency = mock(IdempotentRequestLog.class);
        actionPolicies = mock(AgreementActionPolicyService.class);
        when(idempotency.tryReserve(any(), any(), any())).thenReturn(true);
        AdminAuditService audit = V2AdminEndpointHarness.adminAudit(auditGateway);
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminAgreementController(agreements, audit,
                        com.feige.v2.kernel.tx.UnitOfWork.passthrough(), idempotency, actionPolicies),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    void platformAdminCanReadTheActionPolicy() throws Exception {
        when(actionPolicies.get(AgreementActionPolicy.SECONDHAND_ORDER_CREATE)).thenReturn(
                new AgreementActionPolicy(AgreementActionPolicy.SECONDHAND_ORDER_CREATE, 1,
                        List.of(new AgreementActionPolicy.Clause("TRADING_RULES", false)), "admin-1", T0));

        mvc.perform(get("/api/v2/admin/agreements/actions/SECONDHAND_ORDER_CREATE")
                        .header("Authorization", "Bearer platform-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.editRevision").value(1))
                .andExpect(jsonPath("$.clauses[0].docKey").value("TRADING_RULES"))
                .andExpect(jsonPath("$.clauses[0].explicitConsentRequired").value(false));
    }

    @Test
    void platformAdminCanUpdateTheActionPolicyWithAudit() throws Exception {
        when(actionPolicies.replace(eq(AgreementActionPolicy.SECONDHAND_ORDER_CREATE), eq(1L), any(), any()))
                .thenReturn(new AgreementActionPolicy(AgreementActionPolicy.SECONDHAND_ORDER_CREATE, 2,
                        List.of(new AgreementActionPolicy.Clause("TRADING_RULES", true)), "admin-1", T0));

        mvc.perform(put("/api/v2/admin/agreements/actions/SECONDHAND_ORDER_CREATE")
                        .header("Authorization", "Bearer platform-token")
                        .header("Idempotency-Key", "policy-save-001")
                        .contentType("application/json")
                        .content("{\"editRevision\":1,\"clauses\":[{\"docKey\":\"TRADING_RULES\","
                                + "\"explicitConsentRequired\":true}],\"reason\":\"确认交易规则\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.editRevision").value(2))
                .andExpect(jsonPath("$.clauses[0].explicitConsentRequired").value(true));
        org.assertj.core.api.Assertions.assertThat(auditGateway.appended)
                .anySatisfy(entry -> {
                    org.assertj.core.api.Assertions.assertThat(entry.action())
                            .isEqualTo("AGREEMENT_ACTION_POLICY_UPDATE");
                    org.assertj.core.api.Assertions.assertThat(entry.afterSummary())
                            .contains("actionKey=SECONDHAND_ORDER_CREATE");
                });
    }

    @Test
    @DisplayName("GET /admin/agreements：返回瘦身列表（不含正文）")
    void listReturnsSummaries() throws Exception {
        when(agreements.listAll(null, 50)).thenReturn(new AgreementDocumentPage(List.of(
                new AgreementDocument.Summary(AgreementDocument.KEY_USER_AGREEMENT, "用户协议",
                        "v0.1", AgreementDocument.Status.DRAFT, "system", T0, 0L),
                new AgreementDocument.Summary(AgreementDocument.KEY_PRIVACY_POLICY, "隐私政策",
                        "v1.0", AgreementDocument.Status.PUBLISHED, "admin-1", T0, 3L, true, 4L)), null, false));

        mvc.perform(get("/api/v2/admin/agreements").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].docKey").value("USER_AGREEMENT"))
                .andExpect(jsonPath("$.items[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.items[0].editRevision").value(0))
                .andExpect(jsonPath("$.items[1].docKey").value("PRIVACY_POLICY"))
                .andExpect(jsonPath("$.items[1].status").value("PUBLISHED"))
                .andExpect(jsonPath("$.items[1].editRevision").value(3))
                .andExpect(jsonPath("$.items[1].hasDraft").value(true))
                .andExpect(jsonPath("$.items[1].draftEditRevision").value(4));
    }

    @Test
    void listIncludesRegisteredTradingRules() throws Exception {
        when(agreements.listAll(null, 50)).thenReturn(new AgreementDocumentPage(List.of(new AgreementDocument.Summary(
                AgreementDocument.KEY_TRADING_RULES, "二手交易规则", "v1.0",
                AgreementDocument.Status.PUBLISHED, "admin-1", T0, 1L)), null, false));

        mvc.perform(get("/api/v2/admin/agreements").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].docKey").value("TRADING_RULES"));
    }

    @Test
    void platformAdminCanCreateAnArticleDraftWithAudit() throws Exception {
        when(agreements.createArticle(eq("教材交易规则"), eq("<p>请检查成色</p>"), eq("v1.0"), any(),
                eq(AgreementDirectory.DEFAULT)))
                .thenReturn(sample("ARTICLE_01A23B65_5381_7000_AE88_8DC2C6FC54FE", "教材交易规则",
                        "<p>请检查成色</p>", "v1.0", AgreementDocument.Status.DRAFT, "admin-1"));

        mvc.perform(post("/api/v2/admin/agreements")
                        .header("Authorization", "Bearer platform-token")
                        .header("Idempotency-Key", "article-create-001")
                        .contentType("application/json")
                        .content("{\"title\":\"教材交易规则\",\"content\":\"<p>请检查成色</p>\","
                                + "\"version\":\"v1.0\",\"reason\":\"新增教材规则\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.docKey").value("ARTICLE_01A23B65_5381_7000_AE88_8DC2C6FC54FE"))
                .andExpect(jsonPath("$.status").value("DRAFT"));
        assertThatAuditContains("AGREEMENT_CREATE", "ARTICLE_01A23B65_5381_7000_AE88_8DC2C6FC54FE");
    }

    @Test
    void articleCreateRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/admin/agreements")
                        .header("Authorization", "Bearer platform-token")
                        .contentType("application/json")
                        .content("{\"title\":\"规则\",\"content\":\"<p>规则</p>\","
                                + "\"version\":\"v1\",\"reason\":\"新增规则\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(agreements);
    }

    @Test
    void articleCreateRejectsAnIncompleteDirectoryUpdate() throws Exception {
        mvc.perform(post("/api/v2/admin/agreements")
                        .header("Authorization", "Bearer platform-token")
                        .header("Idempotency-Key", "article-directory-001")
                        .contentType("application/json")
                        .content("""
                                {"title":"教材交易规则","content":"<p>正文</p>","version":"v1.0",
                                 "reason":"新增教材规则","directory":{"summary":"目录摘要"}}
                                """))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(agreements);
    }

    @Test
    void articleCreateReplaysTheExistingDocumentWithoutRepeatingAudit() throws Exception {
        String key = "article-create-001";
        String body = "{\"title\":\"教材交易规则\",\"content\":\"<p>请检查成色</p>\","
                + "\"version\":\"v1.0\",\"reason\":\"新增教材规则\"}";
        when(idempotency.tryReserve(any(), any(), any())).thenReturn(false);
        when(idempotency.find(any())).thenReturn(Optional.of(new IdempotentRequestLog.RecordedResult(
                fingerprint("教材交易规则", "<p>请检查成色</p>", "v1.0", "新增教材规则"),
                "{\"docKey\":\"ARTICLE_01A23B65_5381_7000_AE88_8DC2C6FC54FE\","
                        + "\"title\":\"教材交易规则\",\"content\":\"<p>请检查成色</p>\","
                        + "\"version\":\"v1.0\",\"status\":\"DRAFT\",\"updatedBy\":\"admin-1\","
                        + "\"updatedAt\":\"2026-10-25T08:00:00Z\",\"createdAt\":\"2026-10-25T08:00:00Z\","
                        + "\"editRevision\":0}", T0)));

        mvc.perform(post("/api/v2/admin/agreements")
                        .header("Authorization", "Bearer platform-token")
                        .header("Idempotency-Key", key)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.docKey").value("ARTICLE_01A23B65_5381_7000_AE88_8DC2C6FC54FE"))
                .andExpect(jsonPath("$.title").value("教材交易规则"));
        verify(agreements, org.mockito.Mockito.never()).getByKey(any());
        verify(agreements, org.mockito.Mockito.never()).createArticle(any(), any(), any(), any(), any());
        org.assertj.core.api.Assertions.assertThat(auditGateway.appended).isEmpty();
    }

    @Test
    void articleCreateRejectsReusingKeyWithDifferentBody() throws Exception {
        when(idempotency.find(any())).thenReturn(Optional.of(new IdempotentRequestLog.RecordedResult(
                "different-body-fingerprint", "ARTICLE_01A23B65_5381_7000_AE88_8DC2C6FC54FE", T0)));
        mvc.perform(post("/api/v2/admin/agreements")
                        .header("Authorization", "Bearer platform-token")
                        .header("Idempotency-Key", "article-create-001")
                        .contentType("application/json")
                        .content("{\"title\":\"新规则\",\"content\":\"<p>不同内容</p>\","
                                + "\"version\":\"v1\",\"reason\":\"另一个规则\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENT_KEY_REUSED"));
        verify(agreements, org.mockito.Mockito.never()).createArticle(any(), any(), any(), any(), any());
    }

    @Test
    void schoolAdminCannotCreateGlobalArticle() throws Exception {
        mvc.perform(post("/api/v2/admin/agreements")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"规则\",\"content\":\"<p>规则</p>\","
                                + "\"version\":\"v1\",\"reason\":\"新增规则\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(agreements);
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
                .andExpect(jsonPath("$.editRevision").value(0))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void publishedHistoryHasAnAdminOnlyReadPath() throws Exception {
        when(agreements.listPublishedRevisions("USER_AGREEMENT", null)).thenReturn(
                new com.feige.v2.platform.operation.AgreementRevisionPage(List.of(
                new com.feige.v2.platform.operation.AgreementPublishedRevision(
                        "018d359e-7825-7000-8000-000000000001", "USER_AGREEMENT", "v1.0",
                        "旧版", "", "admin-1", T0)), null, false));
        mvc.perform(get("/api/v2/admin/agreements/USER_AGREEMENT/revisions")
                        .header("Authorization", "Bearer platform-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].version").value("v1.0"))
                .andExpect(jsonPath("$.items[0].content").doesNotExist());

        when(agreements.getPublishedRevision("USER_AGREEMENT", "018d359e-7825-7000-8000-000000000001"))
                .thenReturn(new com.feige.v2.platform.operation.AgreementPublishedRevision(
                        "018d359e-7825-7000-8000-000000000001", "USER_AGREEMENT", "v1.0",
                        "旧版", "<p>旧正文</p>", "admin-1", T0));
        mvc.perform(get("/api/v2/admin/agreements/USER_AGREEMENT/revisions/018d359e-7825-7000-8000-000000000001")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>旧正文</p>"));

        mvc.perform(get("/api/v2/agreements/USER_AGREEMENT/revisions"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v2/admin/agreements/USER_AGREEMENT/revisions"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/admin/agreements/USER_AGREEMENT/revisions/018d359e-7825-7000-8000-000000000001"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("PUT /admin/agreements/{docKey}：改写后落 AGREEMENT_UPDATE 审计")
    void updateRecordsAudit() throws Exception {
        when(agreements.update(eq("USER_AGREEMENT"), eq("用户协议 v1"), eq("<p>新</p>"),
                eq("v1.0"), eq(0L), any(), org.mockito.ArgumentMatchers.isNull())).thenReturn(sample("USER_AGREEMENT", "用户协议 v1",
                "<p>新</p>", "v1.0", AgreementDocument.Status.DRAFT, "admin-1"));

        mvc.perform(put("/api/v2/admin/agreements/USER_AGREEMENT")
                        .header("Authorization", "Bearer platform-token")
                        .contentType("application/json")
                        .content("{\"title\":\"用户协议 v1\",\"content\":\"<p>新</p>\","
                                + "\"version\":\"v1.0\",\"editRevision\":0,\"reason\":\"法务定稿\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value("v1.0"));

        assertThatAuditContains("AGREEMENT_UPDATE", "USER_AGREEMENT");
    }

    @Test
    @DisplayName("校级管理员不能改写全平台协议草稿")
    void schoolAdminCannotUpdateGlobalAgreement() throws Exception {
        mvc.perform(put("/api/v2/admin/agreements/USER_AGREEMENT")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"用户协议 v1\",\"content\":\"<p>新</p>\","
                                + "\"version\":\"v1.0\",\"editRevision\":0,\"reason\":\"法务定稿\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verifyNoInteractions(agreements);
        org.assertj.core.api.Assertions.assertThat(auditGateway.appended).isEmpty();
    }

    @Test
    @DisplayName("PUT：reason 过短在契约层 400，不进服务")
    void shortReasonRejected() throws Exception {
        mvc.perform(put("/api/v2/admin/agreements/USER_AGREEMENT")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"t\",\"content\":\"<p>c</p>\",\"version\":\"v1\",\"editRevision\":0,\"reason\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(agreements);
    }

    @Test
    @DisplayName("PUT：缺少 editRevision 时在请求校验层拒绝，不调用服务")
    void missingEditRevisionRejected() throws Exception {
        mvc.perform(put("/api/v2/admin/agreements/USER_AGREEMENT")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"t\",\"content\":\"<p>c</p>\","
                                + "\"version\":\"v1\",\"reason\":\"变更\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(agreements);
    }

    @Test
    @DisplayName("发布缺少 editRevision 时拒绝，避免从过期列表盲目发布")
    void publishWithoutEditRevisionRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/agreements/USER_AGREEMENT/publish")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"法务审定通过\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(agreements);
    }

    @Test
    @DisplayName("POST /admin/agreements/{docKey}/publish：发布后落 AGREEMENT_PUBLISH 审计")
    void publishRecordsAudit() throws Exception {
        when(agreements.publish(eq("USER_AGREEMENT"), eq(0L), any()))
                .thenReturn(sample("USER_AGREEMENT", "用户协议", "<p>c</p>", "v1.0",
                        AgreementDocument.Status.PUBLISHED, "admin-1"));

        mvc.perform(post("/api/v2/admin/agreements/USER_AGREEMENT/publish")
                        .header("Authorization", "Bearer platform-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"法务审定通过\",\"editRevision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        assertThatAuditContains("AGREEMENT_PUBLISH", "USER_AGREEMENT");
    }

    @Test
    @DisplayName("POST /admin/agreements/{docKey}/offline：下线后落 AGREEMENT_OFFLINE 审计")
    void offlineRecordsAudit() throws Exception {
        when(agreements.offline(eq("PRIVACY_POLICY"), eq(0L), any()))
                .thenReturn(sample("PRIVACY_POLICY", "隐私政策", "<p>c</p>", "v1.0",
                        AgreementDocument.Status.OFFLINE, "admin-1"));

        mvc.perform(post("/api/v2/admin/agreements/PRIVACY_POLICY/offline")
                        .header("Authorization", "Bearer platform-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"合规整改下线\",\"editRevision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OFFLINE"));

        assertThatAuditContains("AGREEMENT_OFFLINE", "PRIVACY_POLICY");
    }

    @Test
    void offlineWithReplacementRecordsBothDocumentKeys() throws Exception {
        when(agreements.offline(eq("PRIVACY_POLICY"), eq(2L), any(), eq("NEW_POLICY")))
                .thenReturn(sample("PRIVACY_POLICY", "隐私政策", "<p>c</p>", "v1.0",
                        AgreementDocument.Status.OFFLINE, "admin-1"));

        mvc.perform(post("/api/v2/admin/agreements/PRIVACY_POLICY/offline")
                        .header("Authorization", "Bearer platform-token")
                        .contentType("application/json")
                        .content("""
                                {"reason":"替换政策","editRevision":2,"replacementDocKey":"NEW_POLICY"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OFFLINE"));

        assertThatAuditContains("AGREEMENT_OFFLINE", "PRIVACY_POLICY");
        org.assertj.core.api.Assertions.assertThat(auditGateway.appended)
                .anySatisfy(entry -> org.assertj.core.api.Assertions.assertThat(entry.afterSummary())
                        .contains("replacementDocKey=NEW_POLICY"));
    }

    @Test
    @DisplayName("校级管理员不能发布或下线全平台协议，即使未装配权限拦截器")
    void schoolAdminCannotPublishOrOffline() throws Exception {
        mvc.perform(post("/api/v2/admin/agreements/USER_AGREEMENT/publish")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"法务审定通过\",\"editRevision\":0}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(post("/api/v2/admin/agreements/PRIVACY_POLICY/offline")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"合规整改下线\",\"editRevision\":0}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verifyNoInteractions(agreements);
        org.assertj.core.api.Assertions.assertThat(auditGateway.appended).isEmpty();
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

    private static String fingerprint(String... parts) throws Exception {
        StringBuilder canonical = new StringBuilder();
        for (String part : parts) canonical.append(part.length()).append(':').append(part);
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
    }
}
