package com.feige.v2.web.rest.trade;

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

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.ReportApplicationService.Filing;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;

import static com.feige.v2.web.rest.trade.V2TradeEndpointHarness.LISTING;
import static com.feige.v2.web.rest.trade.V2TradeEndpointHarness.ISO_T0;
import static com.feige.v2.web.rest.trade.V2TradeEndpointHarness.T0;
import static com.feige.v2.web.rest.trade.V2TradeEndpointHarness.TENANT;
import static com.feige.v2.web.rest.trade.V2TradeEndpointHarness.mvc;

/**
 * 商品举报交付面（契约 {@code POST /api/v2/secondhand/listings/{id}/reports}）：目标类型由路径定为
 * LISTING、理由/状态词汇表与内容/评论举报同表翻译、幂等键必填、"看不见商品就不能举报"由领域裁决。
 */
@DisplayName("商品举报交付面")
class V2SecondhandListingReportControllerTest {

    private static final PublicId REPORT = PublicId.random();

    private ReportApplicationService reports;
    private StudentVerificationApplicationService profiles;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reports = mock(ReportApplicationService.class);
        profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(any(), anyLong())).thenReturn(
                new StudentVerificationApplicationService.VerificationSnapshot(
                        V2TradeEndpointHarness.STRANGER, TENANT, VerificationStatus.VERIFIED, TENANT,
                        SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL, 7L, null));
        mvc = mvc(new V2SecondhandListingReportController(reports, profiles));
    }

    private static Filing filing(Report.Status status, boolean duplicate) {
        Report report = new Report(REPORT, LISTING, ReactionTargetType.LISTING, TENANT,
                V2TradeEndpointHarness.STRANGER, Report.Reason.SPAM, "售假", status, duplicate, T0,
                status == Report.Status.PENDING ? null : T0, null,
                status == Report.Status.PENDING ? null : "自动处理");
        return new Filing(report, duplicate, 3L, status == Report.Status.FOLDED);
    }

    @Test
    @DisplayName("POST /secondhand/listings/{id}/reports 201：目标是 LISTING，契约理由 ADVERTISEMENT 落领域 SPAM，回执 RECEIVED")
    void filesListingReport() throws Exception {
        when(reports.file(any(), any(), any(), any(), any())).thenReturn(filing(Report.Status.PENDING, false));

        mvc.perform(post("/api/v2/secondhand/listings/" + LISTING.value() + "/reports")
                        .header("Authorization", "Bearer stranger-token")
                        .header("Idempotency-Key", "listing-report-20261028-a1b2c3")
                        .contentType("application/json")
                        .content("{\"reason\":\"ADVERTISEMENT\",\"detail\":\"售假引流\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reportId").value(REPORT.value()))
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.createdAt").value(ISO_T0));

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        ArgumentCaptor<Report.Reason> reason = ArgumentCaptor.forClass(Report.Reason.class);
        verify(reports).file(ctx.capture(), eq(LISTING), eq(ReactionTargetType.LISTING), reason.capture(),
                eq("售假引流"));
        assertThat(ctx.getValue().tenantId()).isEqualTo(TENANT);
        assertThat(ctx.getValue().idempotencyKey()).isNotNull();
        assertThat(reason.getValue()).isEqualTo(Report.Reason.SPAM);
    }

    @Test
    @DisplayName("达阈值折叠 → 回执 IN_REVIEW，且折叠位与举报人数不外泄")
    void foldedReportMapsToReview() throws Exception {
        when(reports.file(any(), any(), any(), any(), any())).thenReturn(filing(Report.Status.FOLDED, false));

        mvc.perform(post("/api/v2/secondhand/listings/" + LISTING.value() + "/reports")
                        .header("Authorization", "Bearer stranger-token")
                        .header("Idempotency-Key", "listing-report-20261028-a1b2c3")
                        .contentType("application/json")
                        .content("{\"reason\":\"HARASSMENT\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("IN_REVIEW"))
                .andExpect(jsonPath("$.folded").doesNotExist())
                .andExpect(jsonPath("$.distinctReporters").doesNotExist());
    }

    @Test
    @DisplayName("缺 Idempotency-Key → 400；非法商品 ID → 400；未认证 → 401")
    void guardedAtTheEdge() throws Exception {
        mvc.perform(post("/api/v2/secondhand/listings/" + LISTING.value() + "/reports")
                        .header("Authorization", "Bearer stranger-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"FRAUD\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/secondhand/listings/not-a-uuid/reports")
                        .header("Authorization", "Bearer stranger-token")
                        .header("Idempotency-Key", "listing-report-20261028-a1b2c3")
                        .contentType("application/json")
                        .content("{\"reason\":\"OTHER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/secondhand/listings/" + LISTING.value() + "/reports")
                        .contentType("application/json")
                        .content("{\"reason\":\"OTHER\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(reports);
    }

    @Test
    @DisplayName("看不见商品就不能举报：领域 RESOURCE_NOT_FOUND（已下架/跨校/不存在）→ 404")
    void notVisibleSurfacesFromDomain() throws Exception {
        when(reports.file(any(), any(), any(), any(), any()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在或已下架"));

        mvc.perform(post("/api/v2/secondhand/listings/" + LISTING.value() + "/reports")
                        .header("Authorization", "Bearer stranger-token")
                        .header("Idempotency-Key", "listing-report-20261028-a1b2c3")
                        .contentType("application/json")
                        .content("{\"reason\":\"FRAUD\",\"detail\":\"收款不发货\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("同一人重复举报同一商品：领域 REJECTED → 回执 DISMISSED（不再计数）")
    void duplicateMapsToDismissed() throws Exception {
        when(reports.file(any(), any(), any(), any(), any())).thenReturn(filing(Report.Status.REJECTED, true));

        mvc.perform(post("/api/v2/secondhand/listings/" + LISTING.value() + "/reports")
                        .header("Authorization", "Bearer stranger-token")
                        .header("Idempotency-Key", "listing-report-20261028-a1b2c3")
                        .contentType("application/json")
                        .content("{\"reason\":\"OTHER\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DISMISSED"));
    }
}
