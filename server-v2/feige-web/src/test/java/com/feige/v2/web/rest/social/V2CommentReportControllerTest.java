package com.feige.v2.web.rest.social;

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

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.ReportApplicationService.Filing;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;

import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.IDEMPOTENCY_KEY;
import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.T0;
import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.TENANT_A;
import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.mvc;
import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.profiles;
import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.snapshot;
import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.tenants;

/**
 * 评论举报交付面（契约 {@code POST /api/v2/comments/{id}/reports}）：目标类型由路径定为
 * COMMENT、理由/状态词汇表与内容举报同表翻译、幂等键必填、"看不见所属内容就不能举报"由领域裁决。
 */
@DisplayName("评论举报交付面")
class V2CommentReportControllerTest {

    private static final PublicId COMMENT = PublicId.random();
    private static final PublicId REPORT = PublicId.random();

    private ReportApplicationService reports;
    private StudentVerificationApplicationService profiles;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reports = mock(ReportApplicationService.class);
        profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(any(), anyLong())).thenReturn(snapshot());
        mvc = mvc(new V2CommentReportController(reports, profiles), tenants());
    }

    private static Filing filing(Report.Status status, boolean duplicate) {
        Report report = new Report(REPORT, COMMENT, ReactionTargetType.COMMENT, TENANT_A,
                V2SocialEndpointHarness.STUDENT, Report.Reason.SPAM, "广告引流", status, duplicate, T0,
                status == Report.Status.PENDING ? null : T0, null,
                status == Report.Status.PENDING ? null : "自动处理");
        return new Filing(report, duplicate, 3L, status == Report.Status.FOLDED);
    }

    @Test
    @DisplayName("POST /comments/{id}/reports 201：目标是 COMMENT，契约理由 ADVERTISEMENT 落领域 SPAM，回执 RECEIVED")
    void filesCommentReport() throws Exception {
        when(reports.file(any(), any(), any(), any(), any())).thenReturn(filing(Report.Status.PENDING, false));

        mvc.perform(post("/api/v2/comments/" + COMMENT.value() + "/reports")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"ADVERTISEMENT\",\"detail\":\"广告引流\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reportId").value(REPORT.value()))
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T00:00:00Z"));

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        ArgumentCaptor<Report.Reason> reason = ArgumentCaptor.forClass(Report.Reason.class);
        verify(reports).file(ctx.capture(), eq(COMMENT), eq(ReactionTargetType.COMMENT), reason.capture(),
                eq("广告引流"));
        assertThat(ctx.getValue().tenantId()).isEqualTo(TENANT_A);
        assertThat(ctx.getValue().verification()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(ctx.getValue().idempotencyKey()).isNotNull();
        assertThat(reason.getValue()).isEqualTo(Report.Reason.SPAM);
    }

    @Test
    @DisplayName("达阈值折叠 → 回执 IN_REVIEW，且折叠位与举报人数不外泄")
    void foldedReportMapsToReview() throws Exception {
        when(reports.file(any(), any(), any(), any(), any())).thenReturn(filing(Report.Status.FOLDED, false));

        mvc.perform(post("/api/v2/comments/" + COMMENT.value() + "/reports")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"HARASSMENT\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("IN_REVIEW"))
                .andExpect(jsonPath("$.folded").doesNotExist())
                .andExpect(jsonPath("$.distinctReporters").doesNotExist());
    }

    @Test
    @DisplayName("缺 Idempotency-Key → 400；非法评论 ID → 400；未认证 → 401")
    void guardedAtTheEdge() throws Exception {
        mvc.perform(post("/api/v2/comments/" + COMMENT.value() + "/reports")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"FRAUD\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/comments/comment-1/reports")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"OTHER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/comments/" + COMMENT.value() + "/reports")
                        .contentType("application/json")
                        .content("{\"reason\":\"OTHER\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(reports);
    }

    @Test
    @DisplayName("看不见所属内容就不能举报：领域 CONTENT_VISIBILITY_DENIED → 403（反枚举探针）")
    void denialSurfacesFromDomain() throws Exception {
        when(reports.file(any(), any(), any(), any(), any()))
                .thenThrow(ErrorCode.CONTENT_VISIBILITY_DENIED.of("无权举报该目标"));

        mvc.perform(post("/api/v2/comments/" + COMMENT.value() + "/reports")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"PRIVACY_LEAK\",\"detail\":\"泄露手机号\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CONTENT_VISIBILITY_DENIED"));
    }

    @Test
    @DisplayName("同一人重复举报同一评论：领域 REJECTED → 回执 DISMISSED（不再计数）")
    void duplicateMapsToDismissed() throws Exception {
        when(reports.file(any(), any(), any(), any(), any())).thenReturn(filing(Report.Status.REJECTED, true));

        mvc.perform(post("/api/v2/comments/" + COMMENT.value() + "/reports")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"OTHER\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DISMISSED"));
    }
}
