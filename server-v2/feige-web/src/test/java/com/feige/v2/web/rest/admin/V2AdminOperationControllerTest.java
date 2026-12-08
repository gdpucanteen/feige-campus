package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.ActivityApplicationService;
import com.feige.v2.platform.operation.ActivityCancellationNotifier;
import com.feige.v2.platform.operation.ActivitySignupApplicationService;
import com.feige.v2.platform.operation.AdminExportJobWorker;
import com.feige.v2.platform.operation.AdminQueryService;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.operation.BoardApplicationService;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.platform.operation.PagePublisher;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.kernel.pagination.CursorPage;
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
    private IdempotentRequestLog idempotency;
    private MediaApplicationService mediaLibrary;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;
    private FakeActivityRepository activityRepo;
    private com.feige.v2.platform.port.ActivitySignupRepository signupRepo;
    private ActivitySignupApplicationService signups;
    private com.feige.v2.web.rest.campus.ActivityTicketPaymentSupport tickets;
    private ActivityCancellationNotifier cancellationNotifier;

    @Test
    void agreementReferencesAreRestrictedToPlatformOperators() throws Exception {
        mvc.perform(get("/api/v2/admin/pages/agreement-references")
                        .param("docKey", "TRADING_RULES")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(pages);
    }

    @Test
    void agreementReferencesUseTheTrustedTenantAndEmitOnlyPositionMetadata() throws Exception {
        when(pages.agreementReferences(any(), eq("TRADING_RULES"), eq("after-page")))
                .thenReturn(CursorPage.of(List.of(new PagePublisher.AgreementReference(TEMPLATE_ID.value(),
                        "trade-main", "secondhand", "交易首页", 3, List.of("open-rule"))), "trade-main"));

        mvc.perform(get("/api/v2/admin/pages/agreement-references")
                        .header("Authorization", "Bearer platform-token")
                        .param("docKey", "TRADING_RULES").param("cursor", "after-page").param("schoolId", "12345"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].pageId").value(TEMPLATE_ID.value()))
                .andExpect(jsonPath("$.items[0].name").value("交易首页"))
                .andExpect(jsonPath("$.items[0].actionIds[0]").value("open-rule"))
                .andExpect(jsonPath("$.items[0].schema").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").value("trade-main"))
                .andExpect(jsonPath("$.hasMore").value(true));
        ArgumentCaptor<ActiveTenant> active = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(pages).agreementReferences(active.capture(), eq("TRADING_RULES"), eq("after-page"));
        assertThat(active.getValue().tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
    }

    @BeforeEach
    void setUp() {
        operations = mock(OperationApplicationService.class);
        pages = mock(PagePublisher.class);
        adminQueries = mock(AdminQueryService.class);
        exportWorker = mock(AdminExportJobWorker.class);
        mediaLibrary = mock(MediaApplicationService.class);
        idempotency = new InMemoryIdempotencyLog();
        audit = new V2AdminEndpointHarness.RecordingAudit();
        BoardRepository boardRepo = new FakeBoardRepository();
        activityRepo = new FakeActivityRepository();
        signupRepo = mock(com.feige.v2.platform.port.ActivitySignupRepository.class);
        signups = mock(ActivitySignupApplicationService.class);
        tickets = mock(com.feige.v2.web.rest.campus.ActivityTicketPaymentSupport.class);
        cancellationNotifier = mock(ActivityCancellationNotifier.class);
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminOperationController(operations, pages, adminQueries,
                        new BoardApplicationService(boardRepo, audit, TimeProvider.fixed(V2AdminEndpointHarness.T0)),
                        new ActivityApplicationService(activityRepo, audit,
                                TimeProvider.fixed(V2AdminEndpointHarness.T0), mediaLibrary),
                        new com.feige.v2.platform.operation.ActivitySettlementApplicationService(activityRepo,
                                signupRepo, audit, TimeProvider.fixed(V2AdminEndpointHarness.T0)),
                        V2AdminEndpointHarness.adminAudit(audit), exportWorker, idempotency, mediaLibrary,
                        mock(AuditTrailPort.class), signups, tickets, com.feige.v2.kernel.tx.UnitOfWork.passthrough(),
                        cancellationNotifier),
                V2AdminEndpointHarness.tenants());
    }

    private static Announcement announcement(String state) {
        return new Announcement(ANNOUNCEMENT_ID, V2AdminEndpointHarness.TENANT_A, "期末答疑安排",
                "周三 19:00 在线答疑", Announcement.AUDIENCE_ALL, state, V2AdminEndpointHarness.T0, null, 3L,
                V2AdminEndpointHarness.ADMIN, 1L, V2AdminEndpointHarness.T0);
    }

    @Test
    @DisplayName("POST /announcements：创建并立即发布（默认 publishImmediately），返回 PUBLISHED 公告")
    void createsAndPublishesAnnouncement() throws Exception {
        when(operations.createAnnouncement(any(), any(), any(), any())).thenReturn(announcement(Announcement.DRAFT));
        when(operations.publishAnnouncement(any(), any(), any(), any()))
                .thenReturn(announcement(Announcement.PUBLISHED));

        mvc.perform(post("/api/v2/admin/announcements")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "announcement-create-0001")
                        .contentType("application/json")
                        .content("{\"title\":\"期末答疑安排\",\"body\":\"周三 19:00 在线答疑\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(ANNOUNCEMENT_ID.value()))
                .andExpect(jsonPath("$.state").value("PUBLISHED"))
                .andExpect(jsonPath("$.tenantId").value("101"));

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        org.mockito.Mockito.verify(operations).createAnnouncement(actor.capture(),
                org.mockito.ArgumentMatchers.eq("期末答疑安排"),
                org.mockito.ArgumentMatchers.eq("周三 19:00 在线答疑"),
                org.mockito.ArgumentMatchers.isNull());
        org.assertj.core.api.Assertions.assertThat(actor.getValue().tenantId())
                .isEqualTo(V2AdminEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("POST /announcements：audience=VERIFIED_ONLY 原样交给应用层（不再是收下不落）")
    void createsVerifiedOnlyAnnouncement() throws Exception {
        when(operations.createAnnouncement(any(), any(), any(), any())).thenReturn(announcement(Announcement.DRAFT));
        when(operations.publishAnnouncement(any(), any(), any(), any()))
                .thenReturn(announcement(Announcement.PUBLISHED));

        mvc.perform(post("/api/v2/admin/announcements")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "announcement-create-verified-01")
                        .contentType("application/json")
                        .content("{\"title\":\"期末答疑安排\",\"body\":\"周三 19:00 在线答疑\",\"audience\":\"VERIFIED_ONLY\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.audience").value("ALL"));

        org.mockito.Mockito.verify(operations).createAnnouncement(any(), any(), any(),
                org.mockito.ArgumentMatchers.eq("VERIFIED_ONLY"));
    }

    @Test
    @DisplayName("POST /announcements：同键同体重放返回首次公告，不再二次落库")
    void replaysAnnouncementForSameIdempotencyKey() throws Exception {
        when(operations.createAnnouncement(any(), any(), any(), any())).thenReturn(announcement(Announcement.DRAFT));
        when(operations.publishAnnouncement(any(), any(), any(), any()))
                .thenReturn(announcement(Announcement.PUBLISHED));
        when(operations.announcementOf(any(), any())).thenReturn(announcement(Announcement.PUBLISHED));

        String body = "{\"title\":\"期末答疑安排\",\"body\":\"周三 19:00 在线答疑\"}";
        mvc.perform(post("/api/v2/admin/announcements")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "announcement-replay-0001")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(ANNOUNCEMENT_ID.value()));

        mvc.perform(post("/api/v2/admin/announcements")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "announcement-replay-0001")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(ANNOUNCEMENT_ID.value()))
                .andExpect(jsonPath("$.state").value("PUBLISHED"));

        verify(operations, times(1)).createAnnouncement(any(), any(), any(), any());
        verify(operations).announcementOf(any(), eq(ANNOUNCEMENT_ID));
    }

    @Test
    @DisplayName("POST /announcements：同键不同体 409 IDEMPOTENT_KEY_REUSED，不产生第二条公告")
    void rejectsAnnouncementKeyReuseWithDifferentBody() throws Exception {
        when(operations.createAnnouncement(any(), any(), any(), any())).thenReturn(announcement(Announcement.DRAFT));
        when(operations.publishAnnouncement(any(), any(), any(), any()))
                .thenReturn(announcement(Announcement.PUBLISHED));

        mvc.perform(post("/api/v2/admin/announcements")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "announcement-reuse-0001")
                        .contentType("application/json")
                        .content("{\"title\":\"期末答疑安排\",\"body\":\"周三 19:00 在线答疑\"}"))
                .andExpect(status().isCreated());

        mvc.perform(post("/api/v2/admin/announcements")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "announcement-reuse-0001")
                        .contentType("application/json")
                        .content("{\"title\":\"换了个标题\",\"body\":\"周三 19:00 在线答疑\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENT_KEY_REUSED"));

        verify(operations, times(1)).createAnnouncement(any(), any(), any(), any());
    }

    @Test
    @DisplayName("POST /announcements：创建失败会释放已抢占的键，同键重试仍能成功")
    void releasesAnnouncementKeyWhenCreateFails() throws Exception {
        when(operations.createAnnouncement(any(), any(), any(), any()))
                .thenThrow(ErrorCode.CONFLICT.of("公告写入失败，请重试"))
                .thenReturn(announcement(Announcement.DRAFT));
        when(operations.publishAnnouncement(any(), any(), any(), any()))
                .thenReturn(announcement(Announcement.PUBLISHED));

        String payload = "{\"title\":\"期末答疑安排\",\"body\":\"周三 19:00 在线答疑\"}";
        mvc.perform(post("/api/v2/admin/announcements")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "announcement-retry-0001")
                        .contentType("application/json")
                        .content(payload))
                .andExpect(status().isConflict());

        mvc.perform(post("/api/v2/admin/announcements")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "announcement-retry-0001")
                        .contentType("application/json")
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("PUBLISHED"));

        verify(operations, times(2)).createAnnouncement(any(), any(), any(), any());
    }

    @Test
    @DisplayName("POST /announcements：缺 Idempotency-Key → 400，不进应用层")
    void announcementCreateRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/admin/announcements")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"期末答疑安排\",\"body\":\"周三 19:00 在线答疑\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verifyNoInteractions(operations);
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
                        .header("Idempotency-Key", "page-publish-0001")
                        .contentType("application/json")
                        .content("{\"pageId\":\"" + TEMPLATE_ID.value()
                                + "\",\"action\":\"PUBLISH\",\"targetVersion\":3,\"expectedVersion\":5}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.pageId").value(TEMPLATE_ID.value()))
                .andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.state").value("PENDING"));
    }

    @Test
    @DisplayName("POST /pages：缺 Idempotency-Key → 400 不进领域；同键同体重放返回首次回执、不再发布第二次")
    void releasePageRequiresAndReplaysIdempotencyKey() throws Exception {
        String bodyJson = "{\"pageId\":\"" + TEMPLATE_ID.value()
                + "\",\"action\":\"PUBLISH\",\"targetVersion\":3,\"expectedVersion\":5}";

        mvc.perform(post("/api/v2/admin/pages")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(bodyJson))
                .andExpect(status().isBadRequest());
        verify(pages, org.mockito.Mockito.never())
                .publish(any(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyLong());

        com.feige.v2.platform.operation.PageModel.Release release =
                com.feige.v2.platform.operation.PageModel.Release.pending(PublicId.random(),
                        V2AdminEndpointHarness.TENANT_A, TEMPLATE_ID, 3, V2AdminEndpointHarness.ADMIN);
        when(pages.publish(any(), any(), org.mockito.ArgumentMatchers.eq(3),
                org.mockito.ArgumentMatchers.eq(5L))).thenReturn(release);
        when(pages.history(any(PublicId.class), org.mockito.ArgumentMatchers.eq(50))).thenReturn(List.of(release));

        mvc.perform(post("/api/v2/admin/pages")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "page-release-replay-0001")
                        .contentType("application/json")
                        .content(bodyJson))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.revision").value(3));

        mvc.perform(post("/api/v2/admin/pages")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "page-release-replay-0001")
                        .contentType("application/json")
                        .content(bodyJson))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(release.id().value()));
        verify(pages, times(1)).publish(any(), any(), org.mockito.ArgumentMatchers.eq(3),
                org.mockito.ArgumentMatchers.eq(5L));
    }

    @Test
    @DisplayName("POST /pages/drafts：slug 是方案标识、pageKey 取 schema 声明——同页多方案允许 slug≠pageKey，pageKey 原样下传")
    void createPageDraftKeepsSchemaPageKeyWithDifferentSlug() throws Exception {
        String schema = "{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"target\":[\"h5\",\"mini-program\"]," +
                "\"pageMeta\":{\"title\":\"Home\",\"route\":{\"h5\":\"/home\",\"miniProgram\":\"/v2/pages/lowcode/index\"},\"templateKey\":\"campus-home-v1\"}," +
                "\"themeRef\":\"theme-campus-default-v1\",\"regions\":[{\"id\":\"r1\",\"layout\":{\"type\":\"stack\"},\"nodes\":[{\"id\":\"n1\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\",\"props\":{\"content\":\"hi\"},\"style\":{},\"events\":[],\"visibleWhen\":null}]}]," +
                "\"actions\":[],\"dataBindings\":[],\"compatibility\":{\"minSupportedVersion\":\"1.0.0\",\"supportedTargets\":[\"h5\",\"mini-program\"],\"maxNodes\":300,\"maxSchemaBytes\":262144}," +
                "\"fallback\":{\"mode\":\"page-safe-fallback\",\"message\":\"x\"}," +
                "\"releaseMeta\":{\"createdBy\":\"test\",\"createdAt\":\"2026-10-02T00:00:00Z\"}}";
        when(pages.createDraft(any(), eq("staging-home"), eq("home"), eq("staging"), any()))
                .thenReturn(draftSnapshot(1));

        mvc.perform(post("/api/v2/admin/pages/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-slug-pagekey-companion")
                        .contentType("application/json")
                        .content("{\"slug\":\"staging-home\",\"name\":\"staging\",\"schema\":\""
                                + schema.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pageId").value(TEMPLATE_ID.value()))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.state").value("DRAFT"));

        verify(pages).createDraft(any(), eq("staging-home"), eq("home"), eq("staging"), eq(schema));
    }

    @Test
    @DisplayName("POST /feedback（IN_PROGRESS）：受理反馈工单，reply 随动作落库并在回执回显")
    void handlesFeedback() throws Exception {
        // 复现测试（V36 之前）：reply 被 @NotBlank 校验后直接丢弃，回执里永远没有 reply。
        // 现在受理动作必须把 reply 带进服务并原样回显。
        FeedbackTicket ticket = FeedbackTicket.open(FEEDBACK_ID, V2AdminEndpointHarness.TENANT_A,
                V2AdminEndpointHarness.STUDENT, "BUG", "小程序无法登录", null, V2AdminEndpointHarness.T0)
                .startHandling(V2AdminEndpointHarness.ADMIN, V2AdminEndpointHarness.T0.plusSeconds(60),
                        "已复现，排期修复");
        when(operations.startHandlingFeedback(any(), any(), org.mockito.ArgumentMatchers.eq("已复现，排期修复")))
                .thenReturn(ticket);

        mvc.perform(post("/api/v2/admin/feedback")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"feedbackId\":\"" + FEEDBACK_ID
                                + "\",\"reply\":\"已复现，排期修复\",\"state\":\"IN_PROGRESS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(FEEDBACK_ID.value()))
                .andExpect(jsonPath("$.state").value("HANDLING"))
                .andExpect(jsonPath("$.reply").value("已复现，排期修复"))
                .andExpect(jsonPath("$.repliedAt").value("2026-03-01T00:01:00Z"));
    }

    @Test
    @DisplayName("POST /feedback（REJECTED）：结单结论落 outcome，不再与 RESOLVED 收敛成同一个无差别 CLOSED")
    void rejectsFeedbackWithOutcome() throws Exception {
        FeedbackTicket closed = FeedbackTicket.open(FEEDBACK_ID, V2AdminEndpointHarness.TENANT_A,
                        V2AdminEndpointHarness.STUDENT, "ABUSE", "重复灌水", null, V2AdminEndpointHarness.T0)
                .startHandling(V2AdminEndpointHarness.ADMIN, V2AdminEndpointHarness.T0.plusSeconds(60), "已受理")
                .close(V2AdminEndpointHarness.ADMIN, V2AdminEndpointHarness.T0.plusSeconds(120),
                        "证据不足，不予处理", FeedbackTicket.OUTCOME_REJECTED);
        when(operations.closeFeedback(any(), eq(FEEDBACK_ID), eq("证据不足，不予处理"), eq("REJECTED")))
                .thenReturn(closed);

        mvc.perform(post("/api/v2/admin/feedback")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"feedbackId\":\"" + FEEDBACK_ID
                                + "\",\"reply\":\"证据不足，不予处理\",\"state\":\"REJECTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CLOSED"))
                .andExpect(jsonPath("$.outcome").value("REJECTED"))
                .andExpect(jsonPath("$.reply").value("证据不足，不予处理"));

        verify(operations).closeFeedback(any(), eq(FEEDBACK_ID), eq("证据不足，不予处理"), eq("REJECTED"));
    }

    @Test
    @DisplayName("GET/PUT /announcements/{id}：详情解密正文；编辑只改标题/正文并回显")
    void readsAndEditsAnnouncement() throws Exception {
        when(operations.announcementOf(any(), eq(ANNOUNCEMENT_ID)))
                .thenReturn(announcement(Announcement.DRAFT));
        mvc.perform(get("/api/v2/admin/announcements/" + ANNOUNCEMENT_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ANNOUNCEMENT_ID.value()))
                .andExpect(jsonPath("$.body").value("周三 19:00 在线答疑"));

        when(operations.updateAnnouncement(any(), eq(ANNOUNCEMENT_ID), org.mockito.ArgumentMatchers.eq("期末答疑安排（更新）"),
                org.mockito.ArgumentMatchers.eq("周四 19:00 在线答疑")))
                .thenReturn(announcement(Announcement.DRAFT));
        mvc.perform(put("/api/v2/admin/announcements/" + ANNOUNCEMENT_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "announcement-edit-20261031-a1")
                        .contentType("application/json")
                        .content("{\"title\":\"期末答疑安排（更新）\",\"body\":\"周四 19:00 在线答疑\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("DRAFT"));

        mvc.perform(put("/api/v2/admin/announcements/" + ANNOUNCEMENT_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"x\",\"body\":\"y\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST /announcements/{id}/withdraw：已发布→WITHDRAWN；缺幂等键 400 且不进服务")
    void withdrawsAnnouncement() throws Exception {
        when(operations.withdrawAnnouncement(any(), eq(ANNOUNCEMENT_ID)))
                .thenReturn(announcement(Announcement.WITHDRAWN));

        mvc.perform(post("/api/v2/admin/announcements/" + ANNOUNCEMENT_ID.value() + "/withdraw")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "withdraw-20261031-a1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ANNOUNCEMENT_ID.value()))
                .andExpect(jsonPath("$.state").value("WITHDRAWN"));

        mvc.perform(post("/api/v2/admin/announcements/" + ANNOUNCEMENT_ID.value() + "/withdraw")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("GET /feedback/{id}：正文与已有回复按需解密；不存在 404（列表不再假装有正文）")
    void readsFeedbackDetail() throws Exception {
        FeedbackTicket ticket = FeedbackTicket.open(FEEDBACK_ID, V2AdminEndpointHarness.TENANT_A,
                V2AdminEndpointHarness.STUDENT, "BUG", "小程序无法登录", null, V2AdminEndpointHarness.T0)
                .startHandling(V2AdminEndpointHarness.ADMIN, V2AdminEndpointHarness.T0.plusSeconds(60),
                        "已复现，排期修复");
        when(operations.feedbackOf(any(), eq(FEEDBACK_ID))).thenReturn(Optional.of(ticket.redacted()));

        mvc.perform(get("/api/v2/admin/feedback/" + FEEDBACK_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(FEEDBACK_ID.value()))
                .andExpect(jsonPath("$.content").value("小程序无法登录"))
                .andExpect(jsonPath("$.reply").value("已复现，排期修复"))
                .andExpect(jsonPath("$.state").value("HANDLING"));

        when(operations.feedbackOf(any(), any())).thenReturn(Optional.empty());
        mvc.perform(get("/api/v2/admin/feedback/" + PublicId.random().value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("POST /exports：契约取值翻成读模型主体（USERS→user），回执带的是契约词而不是内部词表")
    void createsExportJob() throws Exception {
        when(adminQueries.createExportJob(any(), any(), any(), any(), any(), any())).thenReturn(new ExportJob(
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
        verify(adminQueries).createExportJob(any(), subject.capture(), any(), summary.capture(), any(), any());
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
                "https://objects.example/admin-exports/u.csv?X-Amz-Signature=abc", expiresAt, null, "CSV"));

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
            when(adminQueries.createExportJob(any(), any(), any(), any(), any(), any())).thenReturn(new ExportJob(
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
                any(), any(), any());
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
    @DisplayName("POST /exports：IM_MESSAGES 被明确拒绝，且不创建导出任务")
    void rejectsImMessageExport() throws Exception {
        mvc.perform(post("/api/v2/admin/exports")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"resource\":\"IM_MESSAGES\",\"format\":\"CSV\",\"columns\":[\"body\"]}"))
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
    @DisplayName("PUT /boards/{id}：V157 五格可改，slug 仍在、状态随 active 推导")
    void boardIsEditableAfterCreation() throws Exception {
        String created = mvc.perform(post("/api/v2/admin/boards")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"name\":\"跳蚤市场\",\"slug\":\"flea-market\",\"description\":\"旧描述\"}"))
                .andReturn().getResponse().getContentAsString();
        String id = com.jayway.jsonpath.JsonPath.read(created, "$.id");

        mvc.perform(put("/api/v2/admin/boards/{id}", id)
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"name\":\"闲置交易区\",\"description\":\"新描述\",\"requiresVerification\":true,"
                                + "\"sortIndex\":7,\"state\":\"INACTIVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("闲置交易区"))
                .andExpect(jsonPath("$.description").value("新描述"))
                .andExpect(jsonPath("$.requiresVerification").value(true))
                .andExpect(jsonPath("$.sortIndex").value(7))
                .andExpect(jsonPath("$.state").value("INACTIVE"))
                .andExpect(jsonPath("$.slug").value("flea-market"));
    }

    @Test
    @DisplayName("POST /boards：description 自 V156 起是真实列——201 且回执回显描述")
    void boardDescriptionIsStored() throws Exception {
        mvc.perform(post("/api/v2/admin/boards")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"name\":\"跳蚤市场\",\"slug\":\"flea-market\",\"description\":\"二手好物\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.description").value("二手好物"));
        assertThat(audit.appended).as("建板块仍要留痕（BOARD_CREATE）").isNotEmpty();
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
    @DisplayName("POST /activities：location/coverMediaId 自 V155/V161 起为真实列（201 且回显）；未过审封面 4xx")
    void activityLocationAndCoverAreStoredWhileUnapprovedCoverIsRejected() throws Exception {
        PublicId cover = PublicId.random();
        mvc.perform(post("/api/v2/admin/activities")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"社团之夜\",\"location\":\"大礼堂\",\"coverMediaId\":\""
                                + cover.value() + "\","
                                + "\"startsAt\":\"2026-10-01T12:00:00Z\",\"endsAt\":\"2026-10-01T18:00:00Z\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.location").value("大礼堂"))
                .andExpect(jsonPath("$.coverMediaId").value(cover.value()));
        verify(mediaLibrary).requireAdminApprovedMedia(any(), eq(cover));

        org.mockito.Mockito.doThrow(ErrorCode.CONTENT_REVIEW_REQUIRED.of("媒体尚未通过审核，不可分发"))
                .when(mediaLibrary).requireAdminApprovedMedia(any(), any());
        mvc.perform(post("/api/v2/admin/activities")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"社团之夜\",\"coverMediaId\":\"" + PublicId.random().value() + "\","
                                + "\"startsAt\":\"2026-10-01T12:00:00Z\",\"endsAt\":\"2026-10-01T18:00:00Z\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONTENT_REVIEW_REQUIRED"));
    }

    @Test
    @DisplayName("V158 活动介绍：创建回显；GET 详情可回填；PUT 文案三格生效且审计 ACTIVITY_UPDATE")
    void activityDescriptionIsCreatableAndCopyIsEditable() throws Exception {
        String created = mvc.perform(post("/api/v2/admin/activities")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"社团之夜\",\"description\":\"大礼堂见\",\"location\":\"大礼堂\","
                                + "\"startsAt\":\"2026-10-01T12:00:00Z\",\"endsAt\":\"2026-10-01T18:00:00Z\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.description").value("大礼堂见"))
                .andReturn().getResponse().getContentAsString();
        String activityId = com.jayway.jsonpath.JsonPath.read(created, "$.id");

        mvc.perform(get("/api/v2/admin/activities/" + activityId)
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("大礼堂见"));

        mvc.perform(put("/api/v2/admin/activities/" + activityId)
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"社团之夜（改期到室内）\",\"description\":\"改到 301\",\"location\":\"301\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("社团之夜（改期到室内）"))
                .andExpect(jsonPath("$.description").value("改到 301"))
                .andExpect(jsonPath("$.location").value("301"));
        assertThat(audit.appended.get(audit.appended.size() - 1).action()).isEqualTo("ACTIVITY_UPDATE");
    }

    @Test
    @DisplayName("V161 活动封面：建后可在编辑里换图；传 null 即清空并回显缺席")
    void activityCoverCanBeReplacedAndCleared() throws Exception {
        PublicId first = PublicId.random();
        String created = mvc.perform(post("/api/v2/admin/activities")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"社团之夜\",\"coverMediaId\":\"" + first.value() + "\","
                                + "\"startsAt\":\"2026-10-01T12:00:00Z\",\"endsAt\":\"2026-10-01T18:00:00Z\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String activityId = com.jayway.jsonpath.JsonPath.read(created, "$.id");
        PublicId second = PublicId.random();

        mvc.perform(put("/api/v2/admin/activities/" + activityId)
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"社团之夜\",\"coverMediaId\":\"" + second.value() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coverMediaId").value(second.value()));

        mvc.perform(put("/api/v2/admin/activities/" + activityId)
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"社团之夜\",\"coverMediaId\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coverMediaId").doesNotExist());
        verify(mediaLibrary).requireAdminApprovedMedia(any(), eq(first));
        verify(mediaLibrary).requireAdminApprovedMedia(any(), eq(second));
    }

    @Test
    @DisplayName("V159 取消活动：活动落 CANCELLED、回执带作废数与退款数，退款逐笔交给支付支持")
    void cancelActivityVoidsSignupsAndRefundsPaidTickets() throws Exception {
        String created = mvc.perform(post("/api/v2/admin/activities")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"title\":\"取消测试\",\"startsAt\":\"2026-10-01T12:00:00Z\","
                                + "\"endsAt\":\"2026-10-01T18:00:00Z\",\"ticketAmountMinor\":2000}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String activityId = com.jayway.jsonpath.JsonPath.read(created, "$.id");
        ActivitySignupApplicationService.RefundInstruction instruction =
                new ActivitySignupApplicationService.RefundInstruction(PublicId.random(), V2AdminEndpointHarness.ADMIN);
        when(signups.cancelAllForActivity(any(), any()))
                .thenReturn(new ActivitySignupApplicationService.ActivityCancelReceipt(java.util.List.of(),
                        java.util.List.of(instruction)));
        when(tickets.refund(any(), any(), any()))
                .thenReturn(mock(com.feige.v2.web.rest.money.V2PaymentController.RefundView.class));

        mvc.perform(post("/api/v2/admin/activities/" + activityId + "/cancel")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activity.state").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelledSignups").value(0))
                .andExpect(jsonPath("$.refunds").value(1));
        verify(tickets).refund(any(), org.mockito.ArgumentMatchers.eq(instruction), any());
        verify(cancellationNotifier).notifyCancelled(any(), any(),
                org.mockito.ArgumentMatchers.eq(java.util.List.of()), any());
        assertThat(audit.appended.get(audit.appended.size() - 1).action()).isEqualTo("ACTIVITY_CANCEL");
    }

    @Test
    @DisplayName("V161 结算活动：活动落 SETTLED、settledAt 出现在回执，六类计数逐个透出")
    void settleActivityFreezesSnapshot() throws Exception {
        PublicId activityId = PublicId.random();
        activityRepo.rows.put(activityId, new com.feige.v2.platform.operation.Activity(activityId,
                V2AdminEndpointHarness.TENANT_A, "结算测试", "封账后只读", "大礼堂",
                com.feige.v2.platform.operation.Activity.KIND_SIGNUP, 20, 0, 0,
                com.feige.v2.kernel.money.Money.ofMinor(0L, "CNY"),
                V2AdminEndpointHarness.T0.minusSeconds(7200), V2AdminEndpointHarness.T0.minusSeconds(3600),
                V2AdminEndpointHarness.T0.minusSeconds(3600),
                com.feige.v2.platform.operation.Activity.STATE_CLOSED, 1L, null, null));
        when(signupRepo.countsOf(V2AdminEndpointHarness.TENANT_A, activityId))
                .thenReturn(new com.feige.v2.platform.port.ActivitySignupRepository.SignupCounts(
                        2, 1, 7, 3, 4, 0));

        mvc.perform(post("/api/v2/admin/activities/" + activityId + "/settle")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activity.state").value("SETTLED"))
                .andExpect(jsonPath("$.activity.settledAt").exists())
                .andExpect(jsonPath("$.signedUp").value(2))
                .andExpect(jsonPath("$.checkedIn").value(7))
                .andExpect(jsonPath("$.waitlisted").value(1))
                .andExpect(jsonPath("$.cancelled").value(3))
                .andExpect(jsonPath("$.expired").value(4))
                .andExpect(jsonPath("$.pendingPayment").value(0))
                .andExpect(jsonPath("$.totalSignups").value(17));
        assertThat(audit.appended.get(audit.appended.size() - 1).action()).isEqualTo("ACTIVITY_SETTLE");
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
                        .header("Idempotency-Key", "page-offline-0001")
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
                        .header("Idempotency-Key", "page-offline-bad-01")
                        .contentType("application/json")
                        .content("{\"pageId\":\"" + TEMPLATE_ID.value() + "\",\"action\":\"OFFLINE\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v2/admin/pages")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "page-offline-bad-02")
                        .contentType("application/json")
                        .content("{\"pageId\":\"" + TEMPLATE_ID.value()
                                + "\",\"action\":\"OFFLINE\",\"expectedVersion\":5}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/admin/pages")
                        .header("Idempotency-Key", "page-offline-bad-03")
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
        when(operations.startHandlingFeedback(any(), any(), any()))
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

    // ------------------------------------------------------------------ 页面草稿

    private static final String DRAFT_SCHEMA = "home-draft-schema-v1";

    /** 草稿快照替身：模板头 version 随 revision 一起推进（与 withHeadRevision 的真实推进一致）。 */
    private static PagePublisher.DraftSnapshot draftSnapshot(int revision) {
        com.feige.v2.platform.operation.PageModel.Template template =
                com.feige.v2.platform.operation.PageModel.Template.create(TEMPLATE_ID,
                        V2AdminEndpointHarness.TENANT_A, "home", "首页", V2AdminEndpointHarness.T0);
        for (int i = 1; i < revision; i++) {
            template = template.withHeadRevision(i, V2AdminEndpointHarness.T0);
        }
        com.feige.v2.platform.operation.PageModel.Revision head =
                new com.feige.v2.platform.operation.PageModel.Revision(PublicId.random(),
                        V2AdminEndpointHarness.TENANT_A, TEMPLATE_ID, revision, DRAFT_SCHEMA, "checksum-" + revision,
                        V2AdminEndpointHarness.ADMIN, V2AdminEndpointHarness.T0);
        return new PagePublisher.DraftSnapshot(template, head);
    }

    @Test
    @DisplayName("POST /pages/drafts：模板 + 第 1 个修订一并落库，返回 revision=1 的 DRAFT")
    void createsPageDraft() throws Exception {
        when(pages.createDraft(any(), any(), any(), any())).thenReturn(draftSnapshot(1));

        mvc.perform(post("/api/v2/admin/pages/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"slug\":\"home\",\"name\":\"首页\",\"schema\":\"" + DRAFT_SCHEMA + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pageId").value(TEMPLATE_ID.value()))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.state").value("DRAFT"))
                .andExpect(jsonPath("$.schema").value(DRAFT_SCHEMA))
                .andExpect(jsonPath("$.version").value(1));

        ArgumentCaptor<ActiveTenant> admin = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(pages).createDraft(admin.capture(), eq("home"), eq("首页"), eq(DRAFT_SCHEMA));
        assertThat(admin.getValue().tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("GET /pages/{id}/revisions：修订线元数据（最新在前，上限 100）")
    void listsPageRevisions() throws Exception {
        com.feige.v2.platform.operation.PageModel.RevisionSummary summary =
                new com.feige.v2.platform.operation.PageModel.RevisionSummary(2, V2AdminEndpointHarness.ADMIN,
                        V2AdminEndpointHarness.T0);
        when(pages.revisionSummaries(any(), eq(TEMPLATE_ID), eq(100))).thenReturn(List.of(summary));

        mvc.perform(get("/api/v2/admin/pages/{pageId}/revisions", TEMPLATE_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].revision").value(2))
                .andExpect(jsonPath("$[0].createdBy").value(V2AdminEndpointHarness.ADMIN.value()));

        verify(pages).revisionSummaries(any(), eq(TEMPLATE_ID), eq(100));
    }

    @Test
    @DisplayName("GET /pages/{id}/releases：发布历史含失败原因与被回滚单，租户范围由领域校验")
    void listsPageReleases() throws Exception {
        com.feige.v2.platform.operation.PageModel.Release failed =
                new com.feige.v2.platform.operation.PageModel.Release(PublicId.random(),
                        V2AdminEndpointHarness.TENANT_A, TEMPLATE_ID, 4, "FAILED",
                        V2AdminEndpointHarness.ADMIN, V2AdminEndpointHarness.T0, "渲染超时", null);
        when(pages.history(any(), eq(TEMPLATE_ID), eq(20))).thenReturn(List.of(failed));

        mvc.perform(get("/api/v2/admin/pages/{pageId}/releases?limit=20", TEMPLATE_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].revision").value(4))
                .andExpect(jsonPath("$[0].state").value("FAILED"))
                .andExpect(jsonPath("$[0].failureReason").value("渲染超时"));

        verify(pages).history(any(), eq(TEMPLATE_ID), eq(20));
    }

    @Test
    @DisplayName("GET /pages/releases：本租户发布看板，最近 N 条按时间倒序")
    void listsRecentPageReleases() throws Exception {
        com.feige.v2.platform.operation.PageModel.Release published =
                new com.feige.v2.platform.operation.PageModel.Release(PublicId.random(),
                        V2AdminEndpointHarness.TENANT_A, TEMPLATE_ID, 5, "PUBLISHED",
                        V2AdminEndpointHarness.ADMIN, V2AdminEndpointHarness.T0, null, null);
        when(pages.history(any(com.feige.v2.contracts.tenant.ActiveTenant.class), eq(20)))
                .thenReturn(List.of(published));

        mvc.perform(get("/api/v2/admin/pages/releases?limit=20")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].revision").value(5))
                .andExpect(jsonPath("$[0].state").value("PUBLISHED"));

        verify(pages).history(any(com.feige.v2.contracts.tenant.ActiveTenant.class), eq(20));
    }

    @Test
    @DisplayName("GET /pages/{id}/revisions/{revision}：读取指定修订，携带当前模板头乐观锁版本")
    void readsPageRevision() throws Exception {
        when(pages.headDraft(any(), eq(TEMPLATE_ID))).thenReturn(draftSnapshot(3));
        when(pages.revisionSchema(any(), eq(TEMPLATE_ID), eq(1))).thenReturn(DRAFT_SCHEMA);

        mvc.perform(get("/api/v2/admin/pages/{pageId}/revisions/{revision}", TEMPLATE_ID.value(), 1)
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pageId").value(TEMPLATE_ID.value()))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.state").value("DRAFT"))
                .andExpect(jsonPath("$.schema").value(DRAFT_SCHEMA))
                .andExpect(jsonPath("$.version").value(3));

        verify(pages).revisionSchema(any(), eq(TEMPLATE_ID), eq(1));
    }

    @Test
    @DisplayName("GET /media：管理端素材库只出本租户 APPROVED 元数据，游标透传")
    void listsAdminMediaLibrary() throws Exception {
        MediaObject mediaObject = new MediaObject(PublicId.random(), V2AdminEndpointHarness.TENANT_A,
                V2AdminEndpointHarness.ADMIN, "tenant-a/content/m1.png", "image/png", 2048L,
                "a".repeat(64), "image/png", MediaObject.APPROVED, false, null,
                V2AdminEndpointHarness.T0, null, false, 1L);
        when(mediaLibrary.approvedLibrary(any(), any(), eq(20)))
                .thenReturn(CursorPage.of(List.of(mediaObject), null));

        mvc.perform(get("/api/v2/admin/media")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(mediaObject.id().value()))
                .andExpect(jsonPath("$.items[0].mimeType").value("image/png"))
                .andExpect(jsonPath("$.items[0].sizeBytes").value(2048))
                .andExpect(jsonPath("$.hasMore").value(false));

        ArgumentCaptor<ActiveTenant> admin = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(mediaLibrary).approvedLibrary(admin.capture(), eq(null), eq(20));
        assertThat(admin.getValue().tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("GET /media：limit 超界 400")
    void rejectsAdminMediaLimitOutOfRange() throws Exception {
        mvc.perform(get("/api/v2/admin/media")
                        .header("Authorization", "Bearer admin-token")
                        .param("limit", "101"))
                .andExpect(status().isBadRequest());
        verify(mediaLibrary, org.mockito.Mockito.never()).approvedLibrary(any(), any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    @DisplayName("GET /media/{id}/download-url：管理端预览签名地址（仅 APPROVED 可签）")
    void signsAdminMediaPreviewUrl() throws Exception {
        PublicId mediaId = PublicId.random();
        Instant expires = V2AdminEndpointHarness.T0.plusSeconds(600);
        when(mediaLibrary.issueAdminPreviewUrl(any(), eq(mediaId)))
                .thenReturn(new com.feige.v2.platform.port.BlobStorageGateway.SignedUrl(
                        "https://minio.test/signed.png", expires, "acl-v1", "sig"));

        mvc.perform(get("/api/v2/admin/media/{mediaId}/download-url", mediaId.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mediaId").value(mediaId.value()))
                .andExpect(jsonPath("$.url").value("https://minio.test/signed.png"))
                .andExpect(jsonPath("$.expiresAt").exists());

        verify(mediaLibrary).issueAdminPreviewUrl(any(), eq(mediaId));
    }

    @Test
    @DisplayName("POST /media/download-urls：批量签发按入参顺序回 urls，失败条目进 rejected 带失败码")
    void batchSignsAdminMediaPreviewUrls() throws Exception {
        PublicId good = PublicId.random();
        PublicId bad = PublicId.random();
        Instant expires = V2AdminEndpointHarness.T0.plusSeconds(600);
        when(mediaLibrary.issueAdminPreviewUrls(any(), any()))
                .thenReturn(new MediaApplicationService.BatchDownloadUrls(
                        List.of(new MediaApplicationService.IssuedUrl(good,
                                new com.feige.v2.platform.port.BlobStorageGateway.SignedUrl(
                                        "https://minio.test/signed.png", expires, "acl-v1", "sig"))),
                        List.of(new MediaApplicationService.RejectedMedia(bad, ErrorCode.CONTENT_REVIEW_REQUIRED))));

        mvc.perform(post("/api/v2/admin/media/download-urls")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"mediaIds\":[\"" + good.value() + "\",\"" + bad.value() + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.urls['" + good.value() + "'].url").value("https://minio.test/signed.png"))
                .andExpect(jsonPath("$.urls['" + good.value() + "'].expiresAt").exists())
                .andExpect(jsonPath("$.rejected[0].mediaId").value(bad.value()))
                .andExpect(jsonPath("$.rejected[0].errorCode").value("CONTENT_REVIEW_REQUIRED"));

        verify(mediaLibrary).issueAdminPreviewUrls(any(), any());
    }

    @Test
    @DisplayName("POST /media/download-urls：空清单 400 不进服务")
    void batchMediaUrlsRejectsEmptyList() throws Exception {
        mvc.perform(post("/api/v2/admin/media/download-urls")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"mediaIds\":[]}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(mediaLibrary);
    }

    @Test
    @DisplayName("POST /pages/drafts：同 key 同 body 重放首次草稿且不重复创建")
    void replaysCreatePageDraftWithoutDuplicateSideEffect() throws Exception {
        when(pages.createDraft(any(), any(), any(), any())).thenReturn(draftSnapshot(1));
        when(pages.headDraft(any(), eq(TEMPLATE_ID))).thenReturn(draftSnapshot(1));

        String request = "{\"slug\":\"home\",\"name\":\"首页\",\"schema\":\"" + DRAFT_SCHEMA + "\"}";
        mvc.perform(post("/api/v2/admin/pages/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-create-replay")
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pageId").value(TEMPLATE_ID.value()));
        mvc.perform(post("/api/v2/admin/pages/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-create-replay")
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pageId").value(TEMPLATE_ID.value()));

        verify(pages, org.mockito.Mockito.times(1)).createDraft(any(), eq("home"), eq("首页"), eq(DRAFT_SCHEMA));
        verify(pages, org.mockito.Mockito.times(1)).headDraft(any(), eq(TEMPLATE_ID));
    }

    @Test
    @DisplayName("POST /pages/drafts：同 key 不同 body 返回 IDEMPOTENT_KEY_REUSED")
    void rejectsCreatePageDraftKeyReuseWithDifferentBody() throws Exception {
        when(pages.createDraft(any(), any(), any(), any())).thenReturn(draftSnapshot(1));
        mvc.perform(post("/api/v2/admin/pages/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-create-reused")
                        .contentType("application/json")
                        .content("{\"slug\":\"home\",\"schema\":\"" + DRAFT_SCHEMA + "\"}"))
                .andExpect(status().isCreated());

        mvc.perform(post("/api/v2/admin/pages/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-create-reused")
                        .contentType("application/json")
                        .content("{\"slug\":\"other\",\"schema\":\"" + DRAFT_SCHEMA + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENT_KEY_REUSED"));

        verify(pages, org.mockito.Mockito.times(1)).createDraft(any(), any(), any(), any());
    }

    @Test
    @DisplayName("POST /pages/drafts：业务失败释放 reservation，原 key 可重试")
    void retriesCreatePageDraftAfterBusinessFailure() throws Exception {
        when(pages.createDraft(any(), any(), any(), any()))
                .thenThrow(ErrorCode.CONFLICT.of("slug 已存在"))
                .thenReturn(draftSnapshot(1));
        String request = "{\"slug\":\"retry-home\",\"schema\":\"" + DRAFT_SCHEMA + "\"}";

        mvc.perform(post("/api/v2/admin/pages/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-create-retry")
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v2/admin/pages/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-create-retry")
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pageId").value(TEMPLATE_ID.value()));

        verify(pages, org.mockito.Mockito.times(2)).createDraft(any(), any(), any(), any());
    }

    @Test
    @DisplayName("PUT /pages/{pageId}/drafts：同 key 同 body 重放首次追加且不重复写入")
    void replaysAppendPageDraftWithoutDuplicateSideEffect() throws Exception {
        when(pages.appendDraft(any(), any(), any(), eq(1L))).thenReturn(draftSnapshot(2));
        when(pages.headDraft(any(), eq(TEMPLATE_ID))).thenReturn(draftSnapshot(2));
        String request = "{\"schema\":\"" + DRAFT_SCHEMA + "\",\"expectedVersion\":1}";

        mvc.perform(put("/api/v2/admin/pages/{pageId}/drafts", TEMPLATE_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-append-replay")
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(2));
        mvc.perform(put("/api/v2/admin/pages/{pageId}/drafts", TEMPLATE_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-append-replay")
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(2));

        verify(pages, org.mockito.Mockito.times(1)).appendDraft(any(), eq(TEMPLATE_ID), eq(DRAFT_SCHEMA), eq(1L));
        verify(pages, org.mockito.Mockito.times(1)).headDraft(any(), eq(TEMPLATE_ID));
    }

    @Test
    @DisplayName("PUT /pages/{pageId}/drafts：同 key 不同 body 返回 IDEMPOTENT_KEY_REUSED")
    void rejectsAppendPageDraftKeyReuseWithDifferentBody() throws Exception {
        when(pages.appendDraft(any(), any(), any(), eq(1L))).thenReturn(draftSnapshot(2));
        mvc.perform(put("/api/v2/admin/pages/{pageId}/drafts", TEMPLATE_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-append-reused")
                        .contentType("application/json")
                        .content("{\"schema\":\"" + DRAFT_SCHEMA + "\",\"expectedVersion\":1}"))
                .andExpect(status().isOk());

        mvc.perform(put("/api/v2/admin/pages/{pageId}/drafts", TEMPLATE_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-append-reused")
                        .contentType("application/json")
                        .content("{\"schema\":\"other-schema\",\"expectedVersion\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENT_KEY_REUSED"));

        verify(pages, org.mockito.Mockito.times(1)).appendDraft(any(), any(), any(), eq(1L));
    }
    @Test
    @DisplayName("POST /pages/drafts：slug 同校唯一，重复 409")
    void duplicateDraftSlugConflicts() throws Exception {
        when(pages.createDraft(any(), any(), any(), any()))
                .thenThrow(ErrorCode.CONFLICT.of("页面 slug 已存在: home"));

        mvc.perform(post("/api/v2/admin/pages/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"slug\":\"home\",\"schema\":\"" + DRAFT_SCHEMA + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    @DisplayName("POST/PUT drafts：schema 超过 512KB 在交付层 400，不进领域")
    void oversizeSchemaIsRejected() throws Exception {
        String oversize = "\"" + "x".repeat(512 * 1024 + 1) + "\"";
        mvc.perform(post("/api/v2/admin/pages/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"slug\":\"big\",\"schema\":" + oversize + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(put("/api/v2/admin/pages/{pageId}/drafts", TEMPLATE_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"schema\":" + oversize + ",\"expectedVersion\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(pages);
    }

    @Test
    @DisplayName("POST/PUT drafts：契约 required 的 Idempotency-Key 缺失一律 400，写请求不进领域")
    void draftWritesRequireIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/admin/pages/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"slug\":\"home\",\"schema\":\"" + DRAFT_SCHEMA + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(put("/api/v2/admin/pages/{pageId}/drafts", TEMPLATE_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"schema\":\"" + DRAFT_SCHEMA + "\",\"expectedVersion\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(pages);
    }

    @Test
    @DisplayName("PUT /pages/{pageId}/drafts：expectedVersion 过乐观锁进用例，返回下一格修订号")
    void appendsPageDraftRevision() throws Exception {
        when(pages.appendDraft(any(), any(), any(), org.mockito.ArgumentMatchers.eq(1L)))
                .thenReturn(draftSnapshot(2));

        mvc.perform(put("/api/v2/admin/pages/{pageId}/drafts", TEMPLATE_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-20260301-b2c3d4e5")
                        .contentType("application/json")
                        .content("{\"schema\":\"" + DRAFT_SCHEMA + "\",\"expectedVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pageId").value(TEMPLATE_ID.value()))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.state").value("DRAFT"));

        ArgumentCaptor<PublicId> pageId = ArgumentCaptor.forClass(PublicId.class);
        verify(pages).appendDraft(any(), pageId.capture(), eq(DRAFT_SCHEMA), eq(1L));
        assertThat(pageId.getValue()).isEqualTo(TEMPLATE_ID);
    }

    @Test
    @DisplayName("PUT /pages/{pageId}/drafts：缺 expectedVersion 400（乐观锁版本是追加的必填事实）")
    void appendWithoutExpectedVersionIsRejected() throws Exception {
        mvc.perform(put("/api/v2/admin/pages/{pageId}/drafts", TEMPLATE_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "draft-20260301-b2c3d4e5")
                        .contentType("application/json")
                        .content("{\"schema\":\"" + DRAFT_SCHEMA + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(pages);
    }

    @Test
    @DisplayName("GET /pages/{pageId}/drafts：读 head 草稿；没有修订 404")
    void readsHeadDraft() throws Exception {
        when(pages.headDraft(any(), any())).thenReturn(draftSnapshot(2));
        mvc.perform(get("/api/v2/admin/pages/{pageId}/drafts", TEMPLATE_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.schema").value(DRAFT_SCHEMA));

        when(pages.headDraft(any(), any()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("页面还没有草稿修订"));
        mvc.perform(get("/api/v2/admin/pages/{pageId}/drafts", TEMPLATE_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET /pages/{pageId}/drafts：路径 ID 非 UUIDv7 → 400，不进领域")
    void draftRejectsMalformedPageId() throws Exception {
        mvc.perform(get("/api/v2/admin/pages/{pageId}/drafts", "00000000-0000-0000-0000-000000000000")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(pages);
    }

    // ------------------------------------------------------------------ 假仓储

    /** 板块仓储替身：只保留插入与按 code 查（同 code 判重的唯一来源就是仓储自己的唯一键语义）。 */
    private static final class InMemoryIdempotencyLog implements IdempotentRequestLog {
        private final Map<String, RecordedResult> rows = new LinkedHashMap<>();

        @Override
        public synchronized Optional<RecordedResult> find(String scopedKey) {
            return Optional.ofNullable(rows.get(scopedKey));
        }

        @Override
        public synchronized boolean tryReserve(String scopedKey, String requestFingerprint, Instant occurredAt) {
            if (rows.containsKey(scopedKey)) {
                return false;
            }
            rows.put(scopedKey, new RecordedResult(requestFingerprint, null, occurredAt));
            return true;
        }

        @Override
        public synchronized void complete(String scopedKey, String requestFingerprint, String resultRef,
                                          Instant occurredAt) {
            RecordedResult current = rows.get(scopedKey);
            if (current == null || current.resultRef() == null) {
                rows.put(scopedKey, new RecordedResult(requestFingerprint, resultRef, occurredAt));
            }
        }

        @Override
        public synchronized void abandon(String scopedKey) {
            RecordedResult current = rows.get(scopedKey);
            if (current != null && current.resultRef() == null) {
                rows.remove(scopedKey);
            }
        }

        @Override
        public synchronized void record(String scopedKey, String requestFingerprint, String resultRef,
                                        Instant occurredAt) {
            rows.putIfAbsent(scopedKey, new RecordedResult(requestFingerprint, resultRef, occurredAt));
        }
    }
    static final class FakeBoardRepository implements BoardRepository {

        final java.util.Map<String, com.feige.v2.platform.operation.Board> byCode = new java.util.LinkedHashMap<>();

        @Override
        public boolean insert(com.feige.v2.platform.operation.Board board) {
            return byCode.putIfAbsent(board.tenantId() + "/" + board.code(), board) == null;
        }

        @Override
        public boolean update(com.feige.v2.platform.operation.Board board, long expectedVersion) {
            com.feige.v2.platform.operation.Board current = byCode.get(board.tenantId() + "/" + board.code());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            byCode.put(board.tenantId() + "/" + board.code(), board.withVersion(expectedVersion + 1));
            return true;
        }

        @Override
        public java.util.Optional<com.feige.v2.platform.operation.Board> findById(PublicId id) {
            return byCode.values().stream().filter(board -> board.id().equals(id)).findFirst();
        }

        @Override
        public java.util.Optional<com.feige.v2.platform.operation.Board> findByCode(long tenantId, String code) {
            return java.util.Optional.ofNullable(byCode.get(tenantId + "/" + code));
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<com.feige.v2.platform.operation.Board> listActive(
                long tenantId, PublicId cursor, int limit) {
            throw new UnsupportedOperationException("管理端写路径用例不消费用户侧列表");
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
        public boolean updateCopy(com.feige.v2.platform.operation.Activity activity, long expectedVersion) {
            com.feige.v2.platform.operation.Activity current = rows.get(activity.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            rows.put(activity.id(), activity.withVersion(expectedVersion + 1));
            return true;
        }

        @Override
        public boolean updateState(com.feige.v2.platform.operation.Activity activity, long expectedVersion) {
            com.feige.v2.platform.operation.Activity current = rows.get(activity.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            rows.put(activity.id(), activity.withVersion(expectedVersion + 1));
            return true;
        }

        @Override
        public long countSignedUp(PublicId activityId) {
            return 0L;
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<com.feige.v2.platform.operation.Activity> listVisible(
                long tenantId, PublicId cursor, int limit) {
            throw new UnsupportedOperationException("管理端写路径用例不消费用户侧列表");
        }

        @Override
        public int closeExpired(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("管理端写路径用例不消费过期清扫");
        }
    }
}
