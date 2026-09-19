package com.feige.v2.web.rest.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.ReportApplicationService.Filing;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;

import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.STUDENT;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.T0;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.TENANT_A;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.snapshot;

/**
 * 内容举报回执的交付面行为：契约理由/状态词汇表翻译、幂等键必填、"看不见就不能举报"由领域裁决。
 */
@DisplayName("内容举报交付面")
class V2ContentReportControllerTest {

    private static final PublicId CONTENT = PublicId.random();
    private static final PublicId REPORT = PublicId.random();

    private ReportApplicationService reports;
    private StudentVerificationApplicationService profiles;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reports = mock(ReportApplicationService.class);
        profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(any(), anyLong())).thenReturn(snapshot());
        mvc = V2ContentEndpointHarness.mvc(
                new V2ContentReportController(reports, profiles), V2ContentEndpointHarness.tenants());
    }

    private static Filing filing(Report.Status status, boolean duplicate) {
        Report report = new Report(REPORT, CONTENT, ReactionTargetType.CONTENT, TENANT_A, STUDENT,
                Report.Reason.SPAM, "广告引流", status, duplicate, T0,
                status == Report.Status.PENDING ? null : T0, null,
                status == Report.Status.PENDING ? null : "自动处理");
        return new Filing(report, duplicate, 3L, status == Report.Status.FOLDED);
    }

    @Test
    @DisplayName("POST /contents/{id}/reports 201：契约理由 ADVERTISEMENT 落领域 SPAM，回执状态翻译为 RECEIVED")
    void filesReport() throws Exception {
        when(reports.file(any(), any(), any(), any(), any())).thenReturn(filing(Report.Status.PENDING, false));

        mvc.perform(post("/api/v2/contents/" + CONTENT.value() + "/reports")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "report-20260301-a1b2")
                        .contentType("application/json")
                        .content("{\"reason\":\"ADVERTISEMENT\",\"detail\":\"广告引流\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reportId").value(REPORT.value()))
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T00:00:00Z"));

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        ArgumentCaptor<Report.Reason> reason = ArgumentCaptor.forClass(Report.Reason.class);
        verify(reports).file(ctx.capture(), eq(CONTENT), eq(ReactionTargetType.CONTENT), reason.capture(),
                eq("广告引流"));
        assertThat(ctx.getValue().tenantId()).isEqualTo(TENANT_A);
        assertThat(ctx.getValue().verification()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(ctx.getValue().idempotencyKey()).isNotNull();
        assertThat(reason.getValue()).isEqualTo(Report.Reason.SPAM);
    }

    @Test
    @DisplayName("POST /contents/{id}/reports：达阈值折叠 → 回执 IN_REVIEW，且不外泄折叠位与举报人数")
    void foldedReportMapsToReview() throws Exception {
        when(reports.file(any(), any(), any(), any(), any())).thenReturn(filing(Report.Status.FOLDED, false));

        mvc.perform(post("/api/v2/contents/" + CONTENT.value() + "/reports")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "report-20260301-c3d4")
                        .contentType("application/json")
                        .content("{\"reason\":\"HARASSMENT\",\"detail\":\"骚扰\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("IN_REVIEW"))
                .andExpect(jsonPath("$.folded").doesNotExist())
                .andExpect(jsonPath("$.distinctReporters").doesNotExist());
    }

    @Test
    @DisplayName("POST /contents/{id}/reports 缺 Idempotency-Key → 400：举报也要防弱网重复计数")
    void reportRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/contents/" + CONTENT.value() + "/reports")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"FRAUD\",\"detail\":\"诈骗引流\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(reports);
    }

    @Test
    @DisplayName("POST /contents/{id}/reports 带证据材料：举报用例没有证据参数 → 503")
    void evidenceFailsHonestly() throws Exception {
        mvc.perform(post("/api/v2/contents/" + CONTENT.value() + "/reports")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "report-20260301-e5f6")
                        .contentType("application/json")
                        .content("{\"reason\":\"OTHER\",\"evidenceMediaIds\":[\""
                                + V2ContentEndpointHarness.MEDIA.value() + "\"]}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        verifyNoInteractions(reports);
    }

    @Test
    @DisplayName("看不见目标就不能举报：领域按内容策略抛 CONTENT_VISIBILITY_DENIED → 403")
    void denialSurfacesFromDomain() throws Exception {
        when(reports.file(any(), any(), any(), any(), any()))
                .thenThrow(ErrorCode.CONTENT_VISIBILITY_DENIED.of("无权举报该目标"));

        mvc.perform(post("/api/v2/contents/" + CONTENT.value() + "/reports")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "report-20260301-g7h8")
                        .contentType("application/json")
                        .content("{\"reason\":\"PRIVACY_LEAK\",\"detail\":\"泄露手机号\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CONTENT_VISIBILITY_DENIED"));
    }

    @Test
    @DisplayName("POST /contents/{id}/reports 未认证 401、非法内容 ID 400")
    void guardedAtTheEdge() throws Exception {
        mvc.perform(post("/api/v2/contents/" + CONTENT.value() + "/reports")
                        .contentType("application/json")
                        .content("{\"reason\":\"OTHER\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));

        mvc.perform(post("/api/v2/contents/content-1/reports")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "report-20260301-i9j0")
                        .contentType("application/json")
                        .content("{\"reason\":\"OTHER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(reports);
    }
}
