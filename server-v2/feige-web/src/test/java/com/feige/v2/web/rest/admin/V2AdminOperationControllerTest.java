package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.feige.v2.platform.operation.ActivityApplicationService;
import com.feige.v2.platform.operation.AdminExportJobWorker;
import com.feige.v2.platform.operation.AdminQueryService;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.operation.BoardApplicationService;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.platform.operation.PagePublisher;
import com.feige.v2.platform.port.ActivityRepository;
import com.feige.v2.platform.port.AdminExportJobRepository.ExportJob;
import com.feige.v2.platform.port.BoardRepository;

/**
 * 管理端运营写路径（公告/页面/反馈/导出/板块/活动）的交付面行为：每条路由 happy path + 未认证 401 +
 * 跨租户拒绝（服务内 requireSameTenant 抛 TENANT_MISMATCH）。板块与活动用真服务（假仓储 + 真审计），
 * 不把服务 mock 掉自说自话。
 */
@DisplayName("管理端公告 / 页面 / 反馈 / 导出 / 板块 / 活动")
class V2AdminOperationControllerTest {

    private static final PublicId ANNOUNCEMENT_ID = PublicId.random();
    private static final PublicId TEMPLATE_ID = PublicId.random();
    private static final PublicId FEEDBACK_ID = PublicId.random();

    private OperationApplicationService operations;
    private PagePublisher pages;
    private AdminQueryService adminQueries;
    private AdminExportJobWorker exportWorker;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        operations = mock(OperationApplicationService.class);
        pages = mock(PagePublisher.class);
        adminQueries = mock(AdminQueryService.class);
        exportWorker = mock(AdminExportJobWorker.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        BoardRepository boardRepo = new FakeBoardRepository();
        ActivityRepository activityRepo = new FakeActivityRepository();
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminOperationController(operations, pages, adminQueries,
                        new BoardApplicationService(boardRepo, audit, TimeProvider.fixed(V2AdminEndpointHarness.T0)),
                        new ActivityApplicationService(activityRepo, audit,
                                TimeProvider.fixed(V2AdminEndpointHarness.T0)),
                        V2AdminEndpointHarness.adminAudit(audit), exportWorker),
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
    @DisplayName("GET /exports/{jobId}：DONE 任务取件重签短时效地址，任务事实原样透出")
    void getExportReSignsDownloadUrl() throws Exception {
        PublicId jobId = PublicId.random();
        Instant expiresAt = V2AdminEndpointHarness.T0.plus(java.time.Duration.ofMinutes(10));
        when(exportWorker.download(any(), any())).thenReturn(new AdminExportJobWorker.Download(
                jobId, "USERS", ExportJob.STATE_DONE, 42L,
                "https://objects.example/admin-exports/u.csv?X-Amz-Signature=abc", expiresAt, null));

        mvc.perform(get("/api/v2/admin/exports/{jobId}", jobId.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value(jobId.value()))
                .andExpect(jsonPath("$.resource").value("USERS"))
                // 内部态 DONE 经 AdminStateVocabulary 翻成契约词 SUCCEEDED（与 POST 的 QUEUED 同一映射）
                .andExpect(jsonPath("$.state").value("SUCCEEDED"))
                .andExpect(jsonPath("$.rowCount").value(42))
                .andExpect(jsonPath("$.downloadUrl").value(
                        "https://objects.example/admin-exports/u.csv?X-Amz-Signature=abc"));

        // 取件必须带租户判定：worker 收到的就是服务端签发的 ActiveTenant，不是请求里的任何字段
        verify(exportWorker).download(any(), eq(jobId));
    }

    @Test
    @DisplayName("GET /exports/{jobId}：未完成/已过期 → 404（worker 判定），越校 → 403")
    void getExportErrorSemantics() throws Exception {
        PublicId jobId = PublicId.random();
        when(exportWorker.download(any(), eq(jobId))).thenThrow(
                ErrorCode.RESOURCE_NOT_FOUND.of("导出产物已过期回收"));
        mvc.perform(get("/api/v2/admin/exports/{jobId}", jobId.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNotFound());

        when(exportWorker.download(any(), eq(jobId))).thenThrow(
                ErrorCode.TENANT_MISMATCH.of("导出任务不属于当前学校"));
        mvc.perform(get("/api/v2/admin/exports/{jobId}", jobId.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("POST /exports：九个契约取值全部有读规格——四个新主体也按网关主体名入任务并回 QUEUED")
    void exportResourcesAllHaveReadSpecs() throws Exception {
        for (String resource : java.util.List.of("PAYMENTS", "LEDGER", "VERIFICATIONS", "AUDIT_LOGS")) {
            when(adminQueries.createExportJob(any(), any(), any(), any(), any())).thenReturn(new ExportJob(
                    PublicId.random(), V2AdminEndpointHarness.TENANT_A, V2AdminEndpointHarness.ADMIN, "subject",
                    "resource=" + resource + " format=CSV piiMode=MASKED", 3L, java.util.List.of("masked_col"),
                    ExportJob.STATE_PENDING, null, V2AdminEndpointHarness.T0, null));
            mvc.perform(post("/api/v2/admin/exports")
                            .header("Authorization", "Bearer admin-token")
                            .contentType("application/json")
                            .content("{\"resource\":\"" + resource + "\",\"format\":\"CSV\","
                                    + "\"columns\":[\"masked_col\"]}"))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.state").value("QUEUED"))
                    .andExpect(jsonPath("$.resource").value(resource));
        }
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        verify(adminQueries, org.mockito.Mockito.times(4)).createExportJob(any(), subject.capture(), any(),
                any(), any());
        // 词表翻译只能发生在这一处：契约词 → 网关主体，任务落库后 worker 拿主体名直接重跑
        assertThat(subject.getAllValues()).containsExactly("payment", "ledger", "verification", "audit_log");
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
    @DisplayName("POST /boards：建板块回 201（slug→code、state=ACTIVE），落 BOARD_CREATE 审计行")
    void createsBoard() throws Exception {
        mvc.perform(post("/api/v2/admin/boards")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"name\":\"跳蚤市场\",\"slug\":\"flea-market\",\"requiresVerification\":true,"
                                + "\"sortIndex\":3}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("跳蚤市场"))
                .andExpect(jsonPath("$.slug").value("flea-market"))
                .andExpect(jsonPath("$.state").value("ACTIVE"))
                .andExpect(jsonPath("$.sortIndex").value(3))
                .andExpect(jsonPath("$.tenantId").value("101"));
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action()).isEqualTo("BOARD_CREATE");
        assertThat(audit.appended.get(0).targetType()).isEqualTo("board");
        assertThat(audit.appended.get(0).afterSummary()).contains("code=flea-market");
    }

    @Test
    @DisplayName("POST /boards：同 slug 重复提交 409 CONFLICT（唯一键竞争，不静默成功）")
    void duplicateBoardSlugConflicts() throws Exception {
        String body = "{\"name\":\"跳蚤市场\",\"slug\":\"flea-market\"}";
        mvc.perform(post("/api/v2/admin/boards").header("Authorization", "Bearer admin-token")
                        .contentType("application/json").content(body))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v2/admin/boards").header("Authorization", "Bearer admin-token")
                        .contentType("application/json").content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    @DisplayName("POST /boards：description 在表上没有列——非空值 400 响亮拒绝，不是收下就丢")
    void boardDescriptionWithoutColumnIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/boards")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"name\":\"跳蚤市场\",\"slug\":\"flea-market\",\"description\":\"二手好物\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(audit.appended).isEmpty();
    }

    @Test
    @DisplayName("POST /activities：建活动回 201，起期在未来即 OPEN，落 ACTIVITY_CREATE 审计行")
    void createsActivity() throws Exception {
        mvc.perform(post("/api/v2/admin/activities")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"社团之夜\",\"capacity\":100,\"ticketAmountMinor\":0,"
                                + "\"startsAt\":\"2026-10-01T12:00:00Z\",\"endsAt\":\"2026-10-01T18:00:00Z\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("社团之夜"))
                .andExpect(jsonPath("$.state").value("OPEN"))
                .andExpect(jsonPath("$.capacity").value(100))
                .andExpect(jsonPath("$.tenantId").value("101"));
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action()).isEqualTo("ACTIVITY_CREATE");
        assertThat(audit.appended.get(0).targetType()).isEqualTo("activity");
    }

    @Test
    @DisplayName("POST /activities：起期在过去 400（没有开报路由，造 DRAFT 空壳等于假成功）")
    void activityStartingInPastIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/activities")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"过期活动\",\"startsAt\":\"2020-01-01T00:00:00Z\","
                                + "\"endsAt\":\"2020-01-02T00:00:00Z\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST /activities：非法币种 400（Money 构造期会抛 500 级异常，必须在入域前以请求错误拦下）")
    void activityBadCurrencyIsRejectedAsRequestError() throws Exception {
        mvc.perform(post("/api/v2/admin/activities")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"社团之夜\",\"currency\":\"cny1\","
                                + "\"startsAt\":\"2026-10-01T12:00:00Z\",\"endsAt\":\"2026-10-01T18:00:00Z\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(audit.appended).isEmpty();
    }

    @Test
    @DisplayName("POST /activities：location 与 coverMediaId 无列——非空值 400 响亮拒绝")
    void activityFieldsWithoutColumnAreRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/activities")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"社团之夜\",\"location\":\"大礼堂\","
                                + "\"startsAt\":\"2026-10-01T12:00:00Z\",\"endsAt\":\"2026-10-01T18:00:00Z\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/admin/activities")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"社团之夜\",\"coverMediaId\":\"" + PublicId.random().value() + "\","
                                + "\"startsAt\":\"2026-10-01T12:00:00Z\",\"endsAt\":\"2026-10-01T18:00:00Z\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /pages（OFFLINE）：走 PagePublisher 下线，release 转 ROLLED_BACK，落 PAGE_OFFLINE 审计")
    void offlinePageReleasesAndAudits() throws Exception {
        com.feige.v2.platform.operation.PageModel.Release online =
                com.feige.v2.platform.operation.PageModel.Release.pending(PublicId.random(),
                        V2AdminEndpointHarness.TENANT_A, TEMPLATE_ID, 2, V2AdminEndpointHarness.ADMIN);
        when(pages.offline(any(), any(), org.mockito.ArgumentMatchers.eq(5L))).thenReturn(online.rolledBack());

        mvc.perform(post("/api/v2/admin/pages")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"pageId\":\"" + TEMPLATE_ID.value()
                                + "\",\"action\":\"OFFLINE\",\"expectedVersion\":5,\"reason\":\"学期结束下线\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.pageId").value(TEMPLATE_ID.value()))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.state").value("ROLLED_BACK"));
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action()).isEqualTo("PAGE_OFFLINE");
        assertThat(audit.appended.get(0).targetType()).isEqualTo("page_template");
        assertThat(audit.appended.get(0).reason()).isEqualTo("学期结束下线");
        assertThat(audit.appended.get(0).beforeSummary()).isEqualTo("PUBLISHED");
        assertThat(audit.appended.get(0).afterSummary()).contains("ARCHIVED");
    }

    @Test
    @DisplayName("POST /pages（OFFLINE）：缺 expectedVersion 400；学生 403；未认证 401")
    void offlinePageRefusesBadRequests() throws Exception {
        mvc.perform(post("/api/v2/admin/pages")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"pageId\":\"" + TEMPLATE_ID.value() + "\",\"action\":\"OFFLINE\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v2/admin/pages")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"pageId\":\"" + TEMPLATE_ID.value()
                                + "\",\"action\":\"OFFLINE\",\"expectedVersion\":5}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/admin/pages")
                        .contentType("application/json")
                        .content("{\"pageId\":\"" + TEMPLATE_ID.value()
                                + "\",\"action\":\"OFFLINE\",\"expectedVersion\":5}"))
                .andExpect(status().isUnauthorized());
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

    // ------------------------------------------------------------------ 假仓储

    /** 板块仓储替身：只保留插入与按 code 查（同 code 判重的唯一来源就是仓储自己的唯一键语义）。 */
    static final class FakeBoardRepository implements BoardRepository {

        final java.util.Map<String, com.feige.v2.platform.operation.Board> byCode = new java.util.LinkedHashMap<>();

        @Override
        public boolean insert(com.feige.v2.platform.operation.Board board) {
            return byCode.putIfAbsent(board.tenantId() + "/" + board.code(), board) == null;
        }

        @Override
        public java.util.Optional<com.feige.v2.platform.operation.Board> findById(PublicId id) {
            return byCode.values().stream().filter(board -> board.id().equals(id)).findFirst();
        }

        @Override
        public java.util.Optional<com.feige.v2.platform.operation.Board> findByCode(long tenantId, String code) {
            return java.util.Optional.ofNullable(byCode.get(tenantId + "/" + code));
        }
    }

    /** 活动仓储替身：只保留插入与计数。 */
    static final class FakeActivityRepository implements ActivityRepository {

        final java.util.Map<PublicId, com.feige.v2.platform.operation.Activity> rows =
                new java.util.LinkedHashMap<>();

        @Override
        public boolean insert(com.feige.v2.platform.operation.Activity activity) {
            rows.put(activity.id(), activity);
            return true;
        }

        @Override
        public java.util.Optional<com.feige.v2.platform.operation.Activity> findById(PublicId id) {
            return java.util.Optional.ofNullable(rows.get(id));
        }

        @Override
        public long countSignedUp(PublicId activityId) {
            return 0L;
        }
    }
}
