package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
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

import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.DirectMessageReportEvidenceService;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 举报治理交付面（契约 {@code adminListReports} / {@code adminDecideReport}）：
 * 队列固定承载 PENDING+FOLDED 两态、出参枚举过值域闸；裁决落审计并回执，
 * 幂等键必带。这是折叠评论的唯一解封通道（论坛 P1-7）。
 */
@DisplayName("管理端 · 举报队列与裁决")
class V2AdminReportControllerTest {

    private static final PublicId REPORT_ID = PublicId.random();
    private static final PublicId TARGET_ID = PublicId.random();
    private static final PublicId REPORTER_ID = PublicId.random();

    private ReportApplicationService reports;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reports = mock(ReportApplicationService.class);
        StudentVerificationApplicationService profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(any(), anyLong())).thenReturn(V2AdminEndpointHarness.snapshot());
        DirectMessageReportEvidenceService dmEvidence = mock(DirectMessageReportEvidenceService.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminReportController(reports, profiles, V2AdminEndpointHarness.adminAudit(audit), dmEvidence),
                V2AdminEndpointHarness.tenants());
        this.dmEvidence = dmEvidence;
    }

    private DirectMessageReportEvidenceService dmEvidence;

    @Test
    @DisplayName("举报案件私信证据：必须带查看理由，只读取该案一条消息并留下 DM_CHAT_VIEW 审计")
    void readsCaseBoundMessageEvidenceWithReasonAndAudit() throws Exception {
        var message = new DirectMessageAdminReadPort.Message(TARGET_ID, REPORTER_ID, "骚扰消息",
                Instant.parse("2026-11-29T10:00:00Z"), null, "AVAILABLE", false, null);
        when(dmEvidence.messageOf(anyLong(), eq(REPORT_ID))).thenReturn(message);

        mvc.perform(get("/api/v2/admin/reports/" + REPORT_ID.value() + "/dm-evidence")
                        .param("reason", "复核举报证据")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messageId").value(TARGET_ID.value()))
                .andExpect(jsonPath("$.body").value("骚扰消息"))
                .andExpect(jsonPath("$.contentState").value("AVAILABLE"));
        org.assertj.core.api.Assertions.assertThat(audit.appended)
                .extracting(com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry::action)
                .contains("DM_CHAT_VIEW");
    }

    @Test
    @DisplayName("举报案件私信证据缺查看理由时拒绝且不触正文读取")
    void refusesEvidenceReadWithoutReason() throws Exception {
        mvc.perform(get("/api/v2/admin/reports/" + REPORT_ID.value() + "/dm-evidence")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(dmEvidence);
    }

    private static ReportApplicationService.ReportAdminView folded() {
        return new ReportApplicationService.ReportAdminView(REPORT_ID, TARGET_ID, ReactionTargetType.COMMENT,
                REPORTER_ID, Report.Reason.SPAM, "广告", Report.Status.FOLDED,
                Instant.parse("2026-03-01T00:00:00Z"), Instant.parse("2026-03-01T01:00:00Z"), PublicId.random());
    }

    @Test
    @DisplayName("GET /admin/comments/{id}：举报目标预览返回解密正文、状态与配图引用（B1.5 盲裁收口 + V64）")
    void previewsCommentTarget() throws Exception {
        PublicId mediaId = PublicId.random();
        when(reports.commentPreview(any(), any())).thenReturn(new ReportApplicationService.CommentPreview(
                TARGET_ID, PublicId.random(), "被举报的评论正文", CommentStatus.HIDDEN_BY_REPORT, false,
                Instant.parse("2026-03-01T00:00:00Z"), java.util.List.of(mediaId)));

        mvc.perform(get("/api/v2/admin/comments/" + TARGET_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commentId").value(TARGET_ID.value()))
                .andExpect(jsonPath("$.body").value("被举报的评论正文"))
                .andExpect(jsonPath("$.state").value("HIDDEN_BY_REPORT"))
                .andExpect(jsonPath("$.mediaIds[0]").value(mediaId.value()));
    }

    @Test
    @DisplayName("GET /admin/comments/{id}：不存在的评论 404，不给存在性探针之外的噪音")
    void previewRejectsUnknownComment() throws Exception {
        when(reports.commentPreview(any(), any()))
                .thenThrow(new V2Exception(ErrorCode.RESOURCE_NOT_FOUND, "被举报评论不存在"));

        mvc.perform(get("/api/v2/admin/comments/" + PublicId.random().value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("GET /admin/reports：只查待裁决两态，行视图过值域闸后原样透出")
    void listsQueue() throws Exception {
        when(reports.queue(any(), anyCollection(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(folded()), "next-1", true));

        mvc.perform(get("/api/v2/admin/reports").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(REPORT_ID.value()))
                .andExpect(jsonPath("$.items[0].targetType").value("COMMENT"))
                .andExpect(jsonPath("$.items[0].reason").value("SPAM"))
                .andExpect(jsonPath("$.items[0].status").value("FOLDED"))
                .andExpect(jsonPath("$.items[0].detail").value("广告"))
                .andExpect(jsonPath("$.items[0].decidedAt").value("2026-03-01T01:00:00Z"))
                .andExpect(jsonPath("$.nextCursor").value("next-1"))
                .andExpect(jsonPath("$.hasMore").value(true));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<Report.Status>> states =
                ArgumentCaptor.forClass(java.util.Collection.class);
        verify(reports).queue(any(), states.capture(), eq(null), eq(20));
        org.assertj.core.api.Assertions.assertThat(states.getValue())
                .as("队列固定承载待裁决两态")
                .containsExactlyInAnyOrder(Report.Status.PENDING, Report.Status.FOLDED);
    }

    @Test
    @DisplayName("混合四类举报原样分页：USER/LISTING 不会拖垮整页，游标与目标字段完整保留")
    void listsMixedTargetPages() throws Exception {
        var rows = List.of(ReactionTargetType.CONTENT, ReactionTargetType.COMMENT,
                ReactionTargetType.USER, ReactionTargetType.LISTING).stream()
                .map(type -> new ReportApplicationService.ReportAdminView(PublicId.random(), PublicId.random(), type,
                        REPORTER_ID, Report.Reason.SPAM, "混合举报", Report.Status.PENDING,
                        Instant.parse("2026-03-01T00:00:00Z"), null, null)).toList();
        when(reports.queue(any(), anyCollection(), eq(null), eq(4)))
                .thenReturn(new CursorPage<>(rows, "mixed-next", true));
        when(reports.queue(any(), anyCollection(), eq("mixed-next"), eq(4)))
                .thenReturn(new CursorPage<>(List.of(rows.get(3)), null, false));

        var first = mvc.perform(get("/api/v2/admin/reports").param("limit", "4")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(4))
                .andExpect(jsonPath("$.nextCursor").value("mixed-next"))
                .andExpect(jsonPath("$.hasMore").value(true));
        for (int i = 0; i < rows.size(); i++) {
            first.andExpect(jsonPath("$.items[" + i + "].targetType").value(rows.get(i).targetType().name()))
                    .andExpect(jsonPath("$.items[" + i + "].targetId").value(rows.get(i).targetId().value()))
                    .andExpect(jsonPath("$.items[" + i + "].reporterId").value(REPORTER_ID.value()))
                    .andExpect(jsonPath("$.items[" + i + "].status").value("PENDING"));
        }
        mvc.perform(get("/api/v2/admin/reports").param("limit", "4").param("cursor", "mixed-next")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].targetType").value("LISTING"))
                .andExpect(jsonPath("$.hasMore").value(false));
        verify(reports).queue(any(), eq(List.of(Report.Status.PENDING, Report.Status.FOLDED)), eq(null), eq(4));
        verify(reports).queue(any(), eq(List.of(Report.Status.PENDING, Report.Status.FOLDED)), eq("mixed-next"), eq(4));
    }

    @Test
    @DisplayName("POST /admin/reports/{id}/decision：裁决 200 回执 + 审计行落 REPORT_REJECTED")
    void decidesReport() throws Exception {
        when(reports.decide(any(), eq(REPORT_ID), eq(Report.Status.REJECTED), eq("复核不构成违规")))
                .thenReturn(new Report(REPORT_ID, TARGET_ID, ReactionTargetType.COMMENT, 101L,
                        REPORTER_ID, Report.Reason.SPAM, "广告", Report.Status.REJECTED, false,
                        Instant.parse("2026-03-01T00:00:00Z"), Instant.parse("2026-03-01T02:00:00Z"),
                        V2AdminEndpointHarness.ADMIN, null));

        mvc.perform(post("/api/v2/admin/reports/{id}/decision", REPORT_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "report-decide-20260301-x1")
                        .contentType("application/json")
                        .content("{\"outcome\":\"REJECTED\",\"reason\":\"复核不构成违规\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("REPORT_REJECTED"))
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.auditLogId").isNotEmpty())
                .andExpect(jsonPath("$.tenantId").value("101"));

        org.assertj.core.api.Assertions.assertThat(audit.appended).hasSize(1);
        org.assertj.core.api.Assertions.assertThat(audit.appended.get(0).action())
                .isEqualTo("REPORT_REJECTED");
    }

    @Test
    @DisplayName("裁决缺 Idempotency-Key：400，领域未触")
    void decisionRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/admin/reports/{id}/decision", REPORT_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"outcome\":\"UPHELD\",\"reason\":\"确认违规\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        org.assertj.core.api.Assertions.assertThat(audit.appended).isEmpty();
    }

    @Test
    @DisplayName("裁决缺理由：400（治理动作必须记录理由）")
    void decisionRequiresReason() throws Exception {
        mvc.perform(post("/api/v2/admin/reports/{id}/decision", REPORT_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "report-decide-20260301-x2")
                        .contentType("application/json")
                        .content("{\"outcome\":\"UPHELD\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        org.assertj.core.api.Assertions.assertThat(audit.appended).isEmpty();
    }

    @Test
    @DisplayName("学生 token 访问管理端队列：403")
    void studentIsForbidden() throws Exception {
        mvc.perform(get("/api/v2/admin/reports").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
    }
}
