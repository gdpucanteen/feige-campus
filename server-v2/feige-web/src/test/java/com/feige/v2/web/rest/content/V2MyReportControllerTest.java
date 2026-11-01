package com.feige.v2.web.rest.content;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 我的举报结果（M2）：只读本人、状态用用户词汇、裁决理由原样下发。
 */
@DisplayName("我的举报结果交付面")
class V2MyReportControllerTest {

    private static final PublicId TARGET = PublicId.random();
    private static final PublicId REPORT = PublicId.random();
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    private ReportApplicationService reports;
    private StudentVerificationApplicationService profiles;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reports = mock(ReportApplicationService.class);
        profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(any(), anyLong())).thenReturn(V2ContentEndpointHarness.snapshot());
        mvc = V2ContentEndpointHarness.mvc(new V2MyReportController(reports, profiles),
                V2ContentEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET /reports/mine：本人上下文、状态翻译为 DISMISSED、裁决理由原样返回")
    void listsOwnReportsWithDecisionReason() throws Exception {
        when(reports.myReports(any(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(new ReportApplicationService.MyReportView(REPORT, TARGET, ReactionTargetType.CONTENT,
                        Report.Reason.SPAM, "广告引流", Report.Status.REJECTED, T0,
                        T0.plusSeconds(60), "复核不构成违规")),
                "next-1", true));

        mvc.perform(get("/api/v2/reports/mine")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(REPORT.value()))
                .andExpect(jsonPath("$.items[0].targetType").value("CONTENT"))
                .andExpect(jsonPath("$.items[0].targetId").value(TARGET.value()))
                .andExpect(jsonPath("$.items[0].reason").value("SPAM"))
                .andExpect(jsonPath("$.items[0].status").value("DISMISSED"))
                .andExpect(jsonPath("$.items[0].detail").value("广告引流"))
                .andExpect(jsonPath("$.items[0].decisionReason").value("复核不构成违规"))
                .andExpect(jsonPath("$.items[0].decidedAt").value("2026-03-01T00:01:00Z"))
                .andExpect(jsonPath("$.nextCursor").value("next-1"))
                .andExpect(jsonPath("$.hasMore").value(true));

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        verify(reports).myReports(ctx.capture(), any(), anyInt());
        org.assertj.core.api.Assertions.assertThat(ctx.getValue().tenantId())
                .isEqualTo(V2ContentEndpointHarness.TENANT_A);
        org.assertj.core.api.Assertions.assertThat(ctx.getValue().actorId())
                .isEqualTo(V2ContentEndpointHarness.STUDENT);
    }

    @Test
    @DisplayName("未裁决举报：decidedAt/decisionReason 缺席而不是下发 null（与 non_null 序列化同口径）")
    void pendingReportOmitsDecisionFields() throws Exception {
        when(reports.myReports(any(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(new ReportApplicationService.MyReportView(REPORT, TARGET, ReactionTargetType.COMMENT,
                        Report.Reason.HARASSMENT, null, Report.Status.PENDING, T0, null, null)),
                null, false));

        mvc.perform(get("/api/v2/reports/mine")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].status").value("RECEIVED"))
                .andExpect(jsonPath("$.items[0].decidedAt").doesNotExist())
                .andExpect(jsonPath("$.items[0].decisionReason").doesNotExist())
                .andExpect(jsonPath("$.items[0].detail").doesNotExist());
    }

    @Test
    @DisplayName("未认证 ⇒ 401")
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/reports/mine")).andExpect(status().isUnauthorized());
    }
}
