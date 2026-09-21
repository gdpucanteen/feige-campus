package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminQueryService;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.platform.operation.PagePublisher;
import com.feige.v2.platform.port.AdminExportJobRepository.ExportJob;

/**
 * 管理端运营写路径（公告/页面/反馈/导出）的交付面行为：每条路由 happy path + 未认证 401 +
 * 跨租户拒绝（服务内 requireSameTenant 抛 TENANT_MISMATCH）。板块与活动暂无用例，按能力未配置拒绝。
 */
@DisplayName("管理端公告 / 页面 / 反馈 / 导出")
class V2AdminOperationControllerTest {

    private static final PublicId ANNOUNCEMENT_ID = PublicId.random();
    private static final PublicId TEMPLATE_ID = PublicId.random();
    private static final PublicId FEEDBACK_ID = PublicId.random();

    private OperationApplicationService operations;
    private PagePublisher pages;
    private AdminQueryService adminQueries;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        operations = mock(OperationApplicationService.class);
        pages = mock(PagePublisher.class);
        adminQueries = mock(AdminQueryService.class);
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminOperationController(operations, pages, adminQueries),
                V2AdminEndpointHarness.tenants());
    }

    private static Announcement announcement(String state) {
        return new Announcement(ANNOUNCEMENT_ID, V2AdminEndpointHarness.TENANT_A, "期末答疑安排",
                "周三 19:00 在线答疑", state, V2AdminEndpointHarness.T0, null, 3L,
                V2AdminEndpointHarness.ADMIN, 1L, V2AdminEndpointHarness.T0);
    }

    @Test
    @DisplayName("POST /announcements：创建并立即发布（默认 publishImmediately），返回 PUBLISHED 公告")
    void createsAndPublishesAnnouncement() throws Exception {
        when(operations.createAnnouncement(any(), any(), any())).thenReturn(announcement(Announcement.DRAFT));
        when(operations.publishAnnouncement(any(), any(), any(), any()))
                .thenReturn(announcement(Announcement.PUBLISHED));

        mvc.perform(post("/api/v2/admin/announcements")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"期末答疑安排\",\"body\":\"周三 19:00 在线答疑\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(ANNOUNCEMENT_ID.value()))
                .andExpect(jsonPath("$.state").value("PUBLISHED"))
                .andExpect(jsonPath("$.tenantId").value("101"));

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        org.mockito.Mockito.verify(operations).createAnnouncement(actor.capture(),
                org.mockito.ArgumentMatchers.eq("期末答疑安排"), org.mockito.ArgumentMatchers.eq("周三 19:00 在线答疑"));
        org.assertj.core.api.Assertions.assertThat(actor.getValue().tenantId())
                .isEqualTo(V2AdminEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("POST /pages（PUBLISH）：走 PagePublisher 发布修订，返回 202 受理")
    void publishesPageRevision() throws Exception {
        when(pages.publish(any(), any(), org.mockito.ArgumentMatchers.eq(3),
                org.mockito.ArgumentMatchers.eq(5L)))
                .thenReturn(com.feige.v2.platform.operation.PageModel.Release.pending(PublicId.random(),
                        V2AdminEndpointHarness.TENANT_A, TEMPLATE_ID, 3, V2AdminEndpointHarness.ADMIN));

        mvc.perform(post("/api/v2/admin/pages")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"pageId\":\"" + TEMPLATE_ID.value()
                                + "\",\"action\":\"PUBLISH\",\"targetVersion\":3,\"expectedVersion\":5}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.pageId").value(TEMPLATE_ID.value()))
                .andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.state").value("PENDING"));
    }

    @Test
    @DisplayName("POST /feedback（IN_PROGRESS）：受理反馈工单，租户谓词来自服务端上下文")
    void handlesFeedback() throws Exception {
        FeedbackTicket ticket = FeedbackTicket.open(FEEDBACK_ID, V2AdminEndpointHarness.TENANT_A,
                V2AdminEndpointHarness.STUDENT, "BUG", "小程序无法登录", null, V2AdminEndpointHarness.T0);
        when(operations.startHandlingFeedback(any(), any())).thenReturn(ticket);

        mvc.perform(post("/api/v2/admin/feedback")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"feedbackId\":\"" + FEEDBACK_ID
                                + "\",\"reply\":\"已复现，排期修复\",\"state\":\"IN_PROGRESS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(FEEDBACK_ID.value()))
                .andExpect(jsonPath("$.state").value("OPEN"));
    }

    @Test
    @DisplayName("POST /exports：契约取值翻成读模型主体（USERS→user），回执带的是契约词而不是内部词表")
    void createsExportJob() throws Exception {
        when(adminQueries.createExportJob(any(), any(), any(), any(), any())).thenReturn(new ExportJob(
                PublicId.random(), V2AdminEndpointHarness.TENANT_A, V2AdminEndpointHarness.ADMIN, "USERS",
                "resource=USERS format=CSV from=null to=null piiMode=MASKED", 12L, java.util.List.of("phone"),
                ExportJob.STATE_PENDING, null, V2AdminEndpointHarness.T0, null));

        mvc.perform(post("/api/v2/admin/exports")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"resource\":\"USERS\",\"format\":\"CSV\",\"columns\":[\"phone\",\"nickname\"]}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.state").value("QUEUED"))
                .andExpect(jsonPath("$.resource").value("USERS"))
                .andExpect(jsonPath("$.rowCount").value(12));

        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(adminQueries).createExportJob(any(), subject.capture(), any(), summary.capture(), any());
        // 这一句才是本轮的正文：以前这里往下传的是 "USERS"，读模型只认 "user"，于是按契约提交必 400
        assertThat(subject.getValue()).as("契约词表与读模型主体不是同一套，翻译只能发生在这一处")
                .isEqualTo("user");
        assertThat(summary.getValue()).as("format 与 piiMode 要作为事实记进任务，不能收下就丢")
                .contains("resource=USERS").contains("format=CSV").contains("piiMode=MASKED");
    }

    @Test
    @DisplayName("POST /exports：没有读规格的四个契约取值 503 并点名缺哪一层，且一次都不落到服务层")
    void exportResourcesWithoutReadSpecRefuseHonestly() throws Exception {
        for (String unsupported : java.util.List.of("PAYMENTS", "LEDGER", "VERIFICATIONS", "AUDIT_LOGS")) {
            mvc.perform(post("/api/v2/admin/exports")
                            .header("Authorization", "Bearer admin-token")
                            .contentType("application/json")
                            .content("{\"resource\":\"" + unsupported + "\",\"format\":\"CSV\","
                                    + "\"columns\":[\"phone\"]}"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"))
                    .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString(unsupported)));
        }
        verifyNoInteractions(adminQueries);
        // 理由必须点名"缺的是哪一层"：只有能力名的文案让运营无法判断该找谁
        assertThatThrownBy(() -> V2AdminOperationController.ExportResource.AUDIT_LOGS.requireSubjectType())
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .hasMessageContaining("游标");
    }

    @Test
    @DisplayName("POST /exports：契约外的取值（含小写的内部主体名）400，缺列清单也 400，都不落到服务层")
    void exportRejectsNonContractValuesAndMissingColumns() throws Exception {
        mvc.perform(post("/api/v2/admin/exports")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"resource\":\"user\",\"format\":\"CSV\",\"columns\":[\"phone\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/admin/exports")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"resource\":\"USERS\",\"format\":\"CSV\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(adminQueries);
    }

    @Test
    @DisplayName("POST /boards 与 /activities：用例未装配 → 503 CAPABILITY_NOT_CONFIGURED，不伪造成功")
    void unimplementedCatalogWritesRefuseHonestly() throws Exception {
        mvc.perform(post("/api/v2/admin/boards")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"name\":\"跳蚤市场\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        mvc.perform(post("/api/v2/admin/activities")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"社团之夜\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        verifyNoInteractions(operations);
    }

    @Test
    @DisplayName("未认证 401（TENANT_CONTEXT_MISSING），请求不进入 Controller")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/announcements")
                        .contentType("application/json")
                        .content("{\"title\":\"x\",\"body\":\"y\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(operations);
    }

    @Test
    @DisplayName("跨租户拒绝：处置他校反馈工单 → 服务内 requireSameTenant 抛 TENANT_MISMATCH 403")
    void crossTenantFeedbackIsDenied() throws Exception {
        when(operations.startHandlingFeedback(any(), any()))
                .thenThrow(ErrorCode.TENANT_MISMATCH.of("反馈工单不属于当前学校"));

        mvc.perform(post("/api/v2/admin/feedback")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"feedbackId\":\"" + FEEDBACK_ID + "\",\"reply\":\"越权\",\"state\":\"IN_PROGRESS\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_MISMATCH"));
    }

    @Test
    @DisplayName("学生角色 403：运营写路径需要管理角色")
    void studentRoleIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/announcements")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"title\":\"x\",\"body\":\"y\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verifyNoInteractions(operations);
    }
}
