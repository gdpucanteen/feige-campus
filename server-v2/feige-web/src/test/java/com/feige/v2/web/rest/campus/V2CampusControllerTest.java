package com.feige.v2.web.rest.campus;

import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.SchoolStatus;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.identity.application.CampusAdminService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.Activity;
import com.feige.v2.platform.operation.ActivityApplicationService;
import com.feige.v2.platform.operation.ActivitySignup;
import com.feige.v2.platform.operation.ActivitySignupApplicationService;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.operation.Board;
import com.feige.v2.platform.operation.BoardApplicationService;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 校园公共信息用户侧交付面（契约 {@code listPublicCampuses} / {@code listAnnouncements} /
 * {@code listActivities} / {@code listBoards} / {@code submitFeedback}）。
 *
 * <p>最值钱的三条断言：<b>租户只来自签名态</b>（schoolId 参数进不了任何查询）、
 * <b>响应就是契约形状</b>（non_null 序列化下没有"编出来的字段"）、
 * <b>写路径必须有幂等键</b>（feedback 缺键 400，重放由服务层唯一键仲裁）。
 * 公开校区列表是唯一例外：匿名可调（注册页选校/就近检测），但公开 ≠ 忽略令牌。
 */
@DisplayName("校园信息用户侧交付面（公告/活动/板块只读 + 反馈提交）")
class V2CampusControllerTest {

    private static final PublicId ACCOUNT = PublicId.random();
    private static final long TENANT = 101L;
    private static final long OTHER_TENANT = 202L;
    /** byId(ActiveTenant, …) 桩用：与 tenants.authenticate("student-token") 签发的租户态一致。 */
    private static final ActiveTenant STUDENT_TENANT = new ActiveTenant(ACCOUNT, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    private static final Instant T0 = Instant.parse("2026-09-19T08:00:00Z");

    private OperationApplicationService operations;
    private ActivityApplicationService activities;
    private com.feige.v2.platform.operation.ActivitySignupApplicationService signups;
    private BoardApplicationService boards;
    private CampusAdminService campuses;
    private ActivityTicketPaymentSupport tickets;
    private MockMvc mvc;
    private final ActionDecisionPort actions = mock(ActionDecisionPort.class);

    @BeforeEach
    void setUp() {
        operations = mock(OperationApplicationService.class);
        activities = mock(ActivityApplicationService.class);
        signups = mock(com.feige.v2.platform.operation.ActivitySignupApplicationService.class);
        boards = mock(BoardApplicationService.class);
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(ACCOUNT, TENANT, TENANT, ActorRole.STUDENT, 1L, null),
                new TokenClaims("token-1", ACCOUNT, PublicId.random(), TENANT, 1L, TENANT, ActorRole.STUDENT,
                        T0, T0.plusSeconds(900))));
        when(tenants.authenticate("other-school-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(ACCOUNT, OTHER_TENANT, OTHER_TENANT, ActorRole.STUDENT, 1L, null),
                new TokenClaims("token-2", ACCOUNT, PublicId.random(), OTHER_TENANT, 1L, OTHER_TENANT,
                        ActorRole.STUDENT, T0, T0.plusSeconds(900))));
        when(tenants.authenticate("bad-token"))
                .thenThrow(ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌无法验签，请按未登录处理"));
        StudentVerificationApplicationService profiles = mock(StudentVerificationApplicationService.class);
        // 读者快照（公告读路径用它判同校）：平台侧真实口径由 identity 侧用例负责，这里给一个未认证快照
        when(profiles.snapshotFor(any(PublicId.class), org.mockito.ArgumentMatchers.anyLong())).thenReturn(
                new StudentVerificationApplicationService.VerificationSnapshot(
                        ACCOUNT, TENANT, com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED, null,
                        com.feige.v2.contracts.access.SchoolAccessPolicyMode.OFF, 7L, null));
        campuses = mock(CampusAdminService.class);
        tickets = mock(ActivityTicketPaymentSupport.class);

        JsonMapper viewMapper = JsonMapper.builder()
                .addModule(new V2ValueJsonModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .changeDefaultPropertyInclusion(inc -> inc.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new JsonMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        mvc = MockMvcBuilders.standaloneSetup(
                        new V2CampusController(operations, activities, signups, boards, profiles, campuses,
                                tickets, com.feige.v2.kernel.tx.UnitOfWork.passthrough(), actions))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    // ------------------------------------------------------------------ 公开校区

    @Test
    void schoolRuleProtectsNavigation() throws Exception {
        when(boards.activeBoards(eq(TENANT), isNull(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(), null, false));
        org.mockito.Mockito.doThrow(com.feige.v2.kernel.error.ErrorCode.SCHOOL_ACTION_DENIED.of("school rule"))
                .when(actions).require(any(), org.mockito.ArgumentMatchers.isNull(),
                        org.mockito.ArgumentMatchers.isNull(), eq(BusinessAction.FORUM_BOARD_READ));
        mvc.perform(get("/api/v2/boards").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SCHOOL_ACTION_DENIED"));
        verifyNoInteractions(boards);
    }

    @Test
    @DisplayName("GET /campuses 匿名 200：只出 ACTIVE 校区按 tenantId 升序，坐标原样带出")
    void publicCampusesAreAnonymousActiveOnlyAndOrdered() throws Exception {
        // 应用服务只回 ACTIVE 校区（ACTIVE 过滤在 publicDirectory 内）：桩按领域 schoolId 升序给，
        // 控制器不重排、不二次过滤——休眠校区不出现在目录里是服务的事。
        when(campuses.publicDirectory()).thenReturn(List.of(
                new CampusAdminService.PublicCampus(3L, "望麓校区",
                        new BigDecimal("30.5"), new BigDecimal("114.0879")),
                new CampusAdminService.PublicCampus(7L, "未测校区", null, null)));

        mvc.perform(get("/api/v2/campuses"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                // TenantId 是十进制字符串线格式：jsonPath 的 value() 会把 3 与 "3" 判等，
                // 所以这里必须额外钉住"这一格真的是字符串"，否则 BIGINT 回退成 number 也测不出来。
                .andExpect(jsonPath("$.items[0].tenantId").isString())
                .andExpect(jsonPath("$.items[0].tenantId").value("3"))
                .andExpect(jsonPath("$.items[0].name").value("望麓校区"))
                .andExpect(jsonPath("$.items[0].latitude").value(30.5))
                .andExpect(jsonPath("$.items[0].longitude").value(114.0879))
                .andExpect(jsonPath("$.items[1].tenantId").isString())
                .andExpect(jsonPath("$.items[1].tenantId").value("7"))
                .andExpect(jsonPath("$.items[1].latitude").doesNotExist())
                .andExpect(jsonPath("$.items[1].longitude").doesNotExist());

        // 公开路由不依赖任何登录态，也不碰运营读模型。
        verifyNoInteractions(operations, activities, boards);
    }

    @Test
    @DisplayName("公开 ≠ 忽略令牌：带了坏令牌的 /campuses 仍 401，仓储不被触达")
    void publicCampusesRejectInvalidToken() throws Exception {
        mvc.perform(get("/api/v2/campuses").header("Authorization", "Bearer bad-token"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(campuses);
    }

    // ------------------------------------------------------------------ 公告

    @Test
    @DisplayName("GET /announcements：200 契约形状（id/title/body/audience/state/publishedAt/createdAt）")
    void announcementsReturnContractShape() throws Exception {
        Announcement published = new Announcement(PublicId.random(), TENANT, "期中周调整", "请同学们注意",
                Announcement.AUDIENCE_ALL, Announcement.PUBLISHED, T0.minusSeconds(3600), null, 7L, ACCOUNT, 2L, T0);
        when(operations.liveAnnouncements(any(), eq(TENANT), isNull(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(published), null, false));

        mvc.perform(get("/api/v2/announcements").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(published.id().value()))
                .andExpect(jsonPath("$.items[0].tenantId").value("101"))
                .andExpect(jsonPath("$.items[0].title").value("期中周调整"))
                .andExpect(jsonPath("$.items[0].body").value("请同学们注意"))
                .andExpect(jsonPath("$.items[0].audience").value("ALL"))
                .andExpect(jsonPath("$.items[0].state").value("PUBLISHED"))
                .andExpect(jsonPath("$.items[0].publishedAt").value("2026-09-19T07:00:00Z"))
                .andExpect(jsonPath("$.items[0].createdAt").value("2026-09-19T08:00:00Z"))
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    @DisplayName("租户取自签名态：他校令牌查到的是他校的队列，请求参数里的 schoolId 进不了查询")
    void announcementTenantComesFromToken() throws Exception {
        when(operations.liveAnnouncements(any(), eq(OTHER_TENANT), isNull(), eq(20)))
                .thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/announcements")
                        .header("Authorization", "Bearer other-school-token")
                        .param("schoolId", "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        ArgumentCaptor<Long> school = ArgumentCaptor.forClass(Long.class);
        verify(operations).liveAnnouncements(any(), school.capture(), isNull(), eq(20));
        assertThat(school.getValue()).as("schoolId 请求参数不参与判定").isEqualTo(OTHER_TENANT);
    }

    @Test
    @DisplayName("cursor/limit 原样进服务；拼错的游标 400")
    void announcementPagingShape() throws Exception {
        when(operations.liveAnnouncements(any(), eq(TENANT), any(), eq(5))).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/announcements")
                        .header("Authorization", "Bearer student-token")
                        .param("cursor", PublicId.random().value())
                        .param("limit", "5"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/v2/announcements")
                        .header("Authorization", "Bearer student-token")
                        .param("cursor", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("未登录 401：公告列表不成为匿名探测面")
    void announcementsRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v2/announcements"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(operations);
    }

    // ------------------------------------------------------------------ 活动

    @Test
    @DisplayName("GET /activities：200 契约形状；visibleActivities 的租户谓词来自签名态")
    void activitiesReturnContractShape() throws Exception {
        Activity open = Activity.create(PublicId.random(), TENANT, "校园歌手大赛", "本周五晚", null, 50, 0,
                Money.ofCnyMinor(0L), T0.plusSeconds(86400), T0.plusSeconds(90000), null, T0, null);
        when(activities.visibleActivities(any(ActiveTenant.class), isNull(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(open), open.id().value(), true));

        mvc.perform(get("/api/v2/activities").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(open.id().value()))
                .andExpect(jsonPath("$.items[0].title").value("校园歌手大赛"))
                .andExpect(jsonPath("$.items[0].state").value("OPEN"))
                .andExpect(jsonPath("$.items[0].capacity").value(50))
                .andExpect(jsonPath("$.items[0].ticketAmountMinor").value(0))
                .andExpect(jsonPath("$.items[0].currency").value("CNY"))
                .andExpect(jsonPath("$.items[0].startsAt").exists())
                .andExpect(jsonPath("$.items[0].endsAt").exists())
                .andExpect(jsonPath("$.signedUpCount").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").value(open.id().value()))
                .andExpect(jsonPath("$.hasMore").value(true));
    }

    @Test
    @DisplayName("未登录 401 由认证过滤器兜住；limit 校验在应用服务边界（见平台侧用例）")
    void activitiesValidateRequest() throws Exception {
        mvc.perform(get("/api/v2/activities"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(activities);
    }

    @Test
    @DisplayName("GET /activities/{id}：200 契约形状（低代码 ds-activity-detail 的背书端点）")
    void activityDetailReturnsContractShape() throws Exception {
        Activity open = Activity.create(PublicId.random(), TENANT, "校园歌手大赛", "本周五晚", null, 50, 0,
                Money.ofCnyMinor(0L), T0.plusSeconds(86400), T0.plusSeconds(90000), null, T0, null);
        when(activities.byId(STUDENT_TENANT, open.id())).thenReturn(open);

        mvc.perform(get("/api/v2/activities/" + open.id().value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(open.id().value()))
                .andExpect(jsonPath("$.title").value("校园歌手大赛"))
                .andExpect(jsonPath("$.state").value("OPEN"))
                .andExpect(jsonPath("$.capacity").value(50))
                // V94 起 signedUpCount 是 activity.signed_up_count 上的真实事实（此前"没有这个事实就不发"）；
                // 建单未报名的活动上它就是 0，客户端据此渲染"已报 0/50"
                .andExpect(jsonPath("$.signedUpCount").value(0));
    }

    @Test
    @DisplayName("GET /activities/{id}：不可见/跨租户/不存在统一 404；非法 id 400")
    void activityDetailRejectsInvisibleAndMalformed() throws Exception {
        when(activities.byId(eq(STUDENT_TENANT), any()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("活动不存在"));

        mvc.perform(get("/api/v2/activities/" + PublicId.random().value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/v2/activities/not-a-uuid")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(activities, times(1)).byId(any(), any());
    }

    // ------------------------------------------------------------------ 活动报名（V94 / V132）

    @Test
    @DisplayName("免费活动报名：201 回执，无 payment 字段")
    void freeSignupHasNoPayment() throws Exception {
        Activity open = Activity.create(PublicId.random(), TENANT, "校园歌手大赛", null, null, 50, 0,
                Money.ofCnyMinor(0L), T0.plusSeconds(86400), T0.plusSeconds(90000), null, T0, null);
        ActivitySignup row = ActivitySignup.waitlisted(PublicId.random(), TENANT, open.id(), ACCOUNT, T0);
        when(signups.signup(STUDENT_TENANT, open.id())).thenReturn(
                new ActivitySignupApplicationService.SignupReceipt(row, open, true));

        mvc.perform(post("/api/v2/activities/{id}/signups", open.id().value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.signup.state").value("WAITLISTED"))
                .andExpect(jsonPath("$.payment").doesNotExist());
        verifyNoInteractions(tickets);
    }

    @Test
    @DisplayName("付费活动报名：201 回执带 PENDING_PAYMENT 与支付意图（收银台参数随单下发）")
    void paidSignupCarriesPaymentIntent() throws Exception {
        Activity paid = Activity.create(PublicId.random(), TENANT, "付费音乐会", null, null, 50, 0,
                Money.ofCnyMinor(2000L), T0.plusSeconds(86400), T0.plusSeconds(90000), null, T0, null);
        ActivitySignup row = ActivitySignup.pendingPayment(PublicId.random(), TENANT, paid.id(), ACCOUNT,
                T0.plusSeconds(1800), T0);
        when(signups.signup(STUDENT_TENANT, paid.id())).thenReturn(
                new ActivitySignupApplicationService.SignupReceipt(row, paid, true));
        when(tickets.ensureIntent(eq(STUDENT_TENANT), any(), any(), any())).thenReturn(
                new com.feige.v2.web.rest.money.V2PaymentController.PaymentView("pay-1", "ACTIVITY",
                        row.id().value(), 2000L, 0L, "CNY", "WECHAT", "PAYING",
                        java.util.Map.of("timeStamp", "1"), "101", null, T0.plusSeconds(1800), T0, T0));

        mvc.perform(post("/api/v2/activities/{id}/signups", paid.id().value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.signup.state").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.payment.id").value("pay-1"))
                .andExpect(jsonPath("$.payment.bizType").value("ACTIVITY"))
                .andExpect(jsonPath("$.payment.gatewayParams.timeStamp").value("1"));
    }

    @Test
    @DisplayName("取消已支付报名：回执带原路退款单；退款受理与取消走同一事务")
    void cancelPaidSignupReturnsRefund() throws Exception {
        Activity paid = Activity.create(PublicId.random(), TENANT, "付费音乐会", null, null, 50, 0,
                Money.ofCnyMinor(2000L), T0.plusSeconds(86400), T0.plusSeconds(90000), null, T0, null);
        PublicId paymentId = PublicId.random();
        ActivitySignup cancelled = new ActivitySignup(PublicId.random(), TENANT, paid.id(), ACCOUNT,
                ActivitySignup.CANCELLED, paymentId, null, T0.plusSeconds(1800), null, T0, T0, 3L);
        when(signups.cancel(STUDENT_TENANT, paid.id())).thenReturn(
                new ActivitySignupApplicationService.CancelReceipt(cancelled, java.util.Optional.empty(), paid,
                        java.util.Optional.of(new ActivitySignupApplicationService.RefundInstruction(
                                paymentId, ACCOUNT))));
        when(tickets.refund(eq(STUDENT_TENANT), any(), any())).thenReturn(
                new com.feige.v2.web.rest.money.V2PaymentController.RefundView("r-1", paymentId.value(), 2000L,
                        "CNY", "REQUESTED", null, T0, T0));

        mvc.perform(delete("/api/v2/activities/{id}/signups/me", paid.id().value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.signup.state").value("CANCELLED"))
                .andExpect(jsonPath("$.refund.id").value("r-1"))
                .andExpect(jsonPath("$.refund.status").value("REQUESTED"));
    }

    // ------------------------------------------------------------------ 板块

    @Test
    @DisplayName("GET /boards：200 契约形状（slug→code 映射），description 没有事实源所以不出现")
    void boardsReturnContractShape() throws Exception {
        Board board = Board.create(PublicId.random(), TENANT, "secondhand", "二手闲置", false, 3, null);
        when(boards.activeBoards(eq(TENANT), isNull(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(board), null, false));

        mvc.perform(get("/api/v2/boards").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(board.id().value()))
                .andExpect(jsonPath("$.items[0].name").value("二手闲置"))
                .andExpect(jsonPath("$.items[0].slug").value("secondhand"))
                .andExpect(jsonPath("$.items[0].state").value("ACTIVE"))
                .andExpect(jsonPath("$.items[0].sortIndex").value(3))
                .andExpect(jsonPath("$.items[0].description").doesNotExist());
    }

    @Test
    @DisplayName("未登录 401：板块列表同样要登录")
    void boardsRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v2/boards"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(boards);
    }

    // ------------------------------------------------------------------ 反馈

    @Test
    @DisplayName("POST /feedback：201 回执 {id,state,createdAt}，category/body 收型后进服务")
    void feedbackSubmitReturnsReceipt() throws Exception {
        FeedbackTicket ticket = FeedbackTicket.open(PublicId.random(), TENANT, ACCOUNT, "BUG", "页面白屏",
                null, T0);
        when(operations.submitFeedback(any(), eq("BUG"), eq("页面白屏"), any())).thenReturn(ticket);

        mvc.perform(post("/api/v2/feedback")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "feedback-20260919-01")
                        .contentType("application/json")
                        .content("{\"category\":\"BUG\",\"body\":\"页面白屏\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(ticket.id().value()))
                .andExpect(jsonPath("$.state").value("OPEN"))
                .andExpect(jsonPath("$.createdAt").value("2026-09-19T08:00:00Z"));

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(operations).submitFeedback(actor.capture(), eq("BUG"), eq("页面白屏"), any());
        assertThat(actor.getValue().tenantId()).as("工单归属取自签名态").isEqualTo(TENANT);
        assertThat(actor.getValue().actorId()).isEqualTo(ACCOUNT);
    }

    @Test
    @DisplayName("GET /feedback：只查签名账号，列表回显 reply/repliedAt（用户能看到管理员回复）")
    void feedbackListReturnsMyReplies() throws Exception {
        FeedbackTicket ticket = new FeedbackTicket(PublicId.random(), TENANT, ACCOUNT, "BUG", "页面白屏",
                null, "已修复，请更新版本", T0.plusSeconds(3600), FeedbackTicket.CLOSED,
                FeedbackTicket.OUTCOME_RESOLVED, PublicId.random(), T0, T0.plusSeconds(3600), 2L);
        when(operations.listMyFeedback(any(), isNull(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(ticket), null, false));

        mvc.perform(get("/api/v2/feedback")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(ticket.id().value()))
                .andExpect(jsonPath("$.items[0].category").value("BUG"))
                .andExpect(jsonPath("$.items[0].content").value("页面白屏"))
                .andExpect(jsonPath("$.items[0].state").value("CLOSED"))
                .andExpect(jsonPath("$.items[0].outcome").value("RESOLVED"))
                .andExpect(jsonPath("$.items[0].reply").value("已修复，请更新版本"))
                .andExpect(jsonPath("$.hasMore").value(false));

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(operations).listMyFeedback(actor.capture(), isNull(), eq(20));
        assertThat(actor.getValue().tenantId()).as("归属只取签名态").isEqualTo(TENANT);
        assertThat(actor.getValue().actorId()).isEqualTo(ACCOUNT);
    }

    @Test
    @DisplayName("缺 Idempotency-Key 400：弱网双击不能变成两张工单，服务不被调用")
    void feedbackRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/feedback")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"category\":\"BUG\",\"body\":\"页面白屏\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(operations, never()).submitFeedback(any(), any(), any(), any());
    }

    @Test
    @DisplayName("契约外取值收紧：未知 category、空 body、超长 body 都是 400")
    void feedbackValidatesContractShape() throws Exception {
        mvc.perform(post("/api/v2/feedback")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "feedback-20260919-01")
                        .contentType("application/json")
                        .content("{\"category\":\"COMPLIMENT\",\"body\":\"页面白屏\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v2/feedback")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "feedback-20260919-01")
                        .contentType("application/json")
                        .content("{\"category\":\"BUG\",\"body\":\"  \"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v2/feedback")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "feedback-20260919-01")
                        .contentType("application/json")
                        .content("{\"category\":\"BUG\",\"body\":\"" + "长".repeat(4001) + "\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(operations);
    }

    @Test
    @DisplayName("subject 在工单表没有落点：非空值 400 响亮拒绝，不静默吞")
    void feedbackSubjectWithoutBackingColumnIsRejected() throws Exception {
        mvc.perform(post("/api/v2/feedback")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "feedback-20260919-01")
                        .contentType("application/json")
                        .content("{\"category\":\"BUG\",\"subject\":\"白屏\",\"body\":\"页面白屏\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(operations, never()).submitFeedback(any(), any(), any(), any());
    }

    @Test
    @DisplayName("未登录 401：反馈提交不收匿名工单")
    void feedbackRequiresAuthentication() throws Exception {
        mvc.perform(post("/api/v2/feedback")
                        .header("Idempotency-Key", "feedback-20260919-01")
                        .contentType("application/json")
                        .content("{\"category\":\"BUG\",\"body\":\"页面白屏\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(operations);
    }
}
