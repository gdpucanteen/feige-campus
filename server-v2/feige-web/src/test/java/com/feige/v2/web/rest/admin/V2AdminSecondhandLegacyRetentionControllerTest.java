package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.LegacyContentOverdueAuditService;
import com.feige.v2.commerce.application.SecondhandLegacyPolicyApprovalService;
import com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;

class V2AdminSecondhandLegacyRetentionControllerTest {

    private LegacyContentOverdueAuditRepository audits;
    private AdminAuditService adminAudit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        audits = mock(LegacyContentOverdueAuditRepository.class);
        adminAudit = mock(AdminAuditService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminSecondhandLegacyRetentionController(
                mock(SecondhandLegacyPolicyApprovalService.class),
                new LegacyContentOverdueAuditService(audits), adminAudit,
                com.feige.v2.kernel.tx.UnitOfWork.passthrough()), V2AdminEndpointHarness.tenants());
    }

    @Test
    void auditReadRequiresReasonUsesTrustedSchoolAndWritesAdminAudit() throws Exception {
        var itemId = PublicId.random();
        var contentId = PublicId.random();
        var operator = PublicId.random();
        var actedAt = Instant.parse("2026-12-02T00:00:00Z");
        var audit = new LegacyContentOverdueAuditRepository.ActionAudit(101L,
                LegacyContentOverdueAuditRepository.ContentFamily.FORUM_COMMENT, contentId,
                LegacyContentOverdueAuditRepository.Action.SOFT_DELETE, "POLICY_HIDDEN",
                actedAt.minusSeconds(3600), actedAt, actedAt.plusSeconds(1), operator, 4);
        when(audits.page(eq(101L), eq(LegacyContentOverdueAuditRepository.ContentFamily.FORUM_COMMENT),
                any(), any(), eq(null), eq(20)))
                .thenReturn(new CursorPage<>(List.of(new LegacyContentOverdueAuditRepository.AuditRow(itemId, audit)),
                        null, false));

        mvc.perform(get("/api/v2/admin/secondhand/legacy-anonymous-overdue-audits")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "核查匿名内容处置记录")
                        .param("contentFamily", "FORUM_COMMENT")
                        .param("from", "2026-12-01T00:00:00Z")
                        .param("to", "2026-12-31T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].contentFamily").value("FORUM_COMMENT"))
                .andExpect(jsonPath("$.items[0].contentId").value(contentId.value()))
                .andExpect(jsonPath("$.items[0].operatorId").value(operator.value()))
                .andExpect(jsonPath("$.items[0].body").doesNotExist())
                .andExpect(jsonPath("$.items[0].authorId").doesNotExist());

        verify(audits).page(eq(101L), eq(LegacyContentOverdueAuditRepository.ContentFamily.FORUM_COMMENT),
                eq(Instant.parse("2026-12-01T00:00:00Z")), eq(Instant.parse("2026-12-31T00:00:00Z")),
                eq(null), eq(20));
        verify(adminAudit).record(any(),
                eq(AdminAuditService.SensitiveAction.SECONDHAND_LEGACY_OVERDUE_AUDIT_VIEW),
                eq("legacy_content_overdue_audit"), eq(null), eq("核查匿名内容处置记录"),
                eq(null), eq(null), any(), any(), any());
    }

    @Test
    void auditReadRejectsMissingReasonBeforeQuerying() throws Exception {
        mvc.perform(get("/api/v2/admin/secondhand/legacy-anonymous-overdue-audits")
                        .header("Authorization", "Bearer admin-token").param("reason", "短"))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(audits, adminAudit);
    }

    @Test
    void decisionForwardsIdempotencyKeyToApplicationService() throws Exception {
        var approvalId = PublicId.random();
        var reviewerId = V2AdminEndpointHarness.ADMIN;
        var decidedAt = Instant.parse("2026-12-08T00:00:00Z");
        var decided = new com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Approval(
                approvalId, 101L, 4, PublicId.random(), "申请匿名内容策略审批", "a".repeat(64), "b".repeat(64),
                decidedAt.minusSeconds(60), decidedAt.plusSeconds(3600),
                com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.APPROVED,
                reviewerId, "独立复核理由", decidedAt, decidedAt.plusSeconds(90L * 86_400L), 1);
        var approvalService = mock(SecondhandLegacyPolicyApprovalService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminSecondhandLegacyRetentionController(
                approvalService, new LegacyContentOverdueAuditService(audits), adminAudit,
                com.feige.v2.kernel.tx.UnitOfWork.passthrough()),
                V2AdminEndpointHarness.tenants());
        when(approvalService.decide(any(), eq(approvalId),
                eq(com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE),
                eq("独立复核理由"), eq("decision_http_01"))).thenReturn(decided);

        mvc.perform(post("/api/v2/admin/secondhand/legacy-anonymous-policy-approvals/{id}/decision", approvalId.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "decision_http_01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVE\",\"reason\":\"独立复核理由\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPROVED"));

        verify(approvalService).decide(any(), eq(approvalId),
                eq(com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE),
                eq("独立复核理由"), eq("decision_http_01"));
    }
}
