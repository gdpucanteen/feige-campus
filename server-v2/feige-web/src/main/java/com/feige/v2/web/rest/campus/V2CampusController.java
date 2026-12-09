package com.feige.v2.web.rest.campus;

import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.Activity;
import com.feige.v2.platform.operation.ActivityApplicationService;
import com.feige.v2.platform.operation.ActivitySignup;
import com.feige.v2.platform.operation.ActivitySignupApplicationService;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.operation.Board;
import com.feige.v2.platform.operation.BoardApplicationService;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.web.rest.admin.AdminStateVocabulary;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.money.V2PaymentController;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 校园公共信息的用户侧交付面（契约 {@code GET /api/v2/{announcements,activities,boards}} 与
 * {@code POST /api/v2/feedback}）。
 *
 * <p>管理端能建公告/活动/板块（{@code POST /api/v2/admin/*}），这一侧是它们的<b>读出口</b>：
 * <ul>
 *   <li>公告/活动/板块/反馈四条路由的租户一律取服务端签发的 {@link V2Requests#tenant}
 *       （activeTenantId 即本校），都不接收任何 schoolId 参数——"看哪个学校"不是请求方可表达的事；
 *       唯一例外是 {@code GET /api/v2/campuses}（V78 公开校区列表）：匿名可调，
 *       原因与暴露面见 {@link #publicCampuses()}；</li>
 *   <li>可见集合在应用服务/适配器里固定：公告只出 PUBLISHED 且在有效期（{@code listLive}），
 *       活动排除 DRAFT/CANCELLED（{@code visibleActivities}），板块只出 active
 *       （{@code activeBoards}）——"哪些状态对客户端可见"不是请求参数；</li>
 *   <li>分页与全域同口径：{@code cursor + limit} 进、{@code items + nextCursor + hasMore} 出，
 *       游标是资源 ID（UUIDv7），拼错的游标 400 而不是静默从头翻。</li>
 * </ul>
 *
 * <p>反馈提交（{@code POST /api/v2/feedback}）是这一侧唯一的写路径：工单归属与类型都取自
 * 服务端事实（账号来自签名态、category 走契约枚举），幂等键必填——弱网双击不该变成两张工单。
 */
@RestController
@RequestMapping("/api/v2")
public class V2CampusController {

    private final ActionDecisionPort actions;
    private final OperationApplicationService operations;
    private final ActivityApplicationService activities;
    private final ActivitySignupApplicationService signups;
    private final BoardApplicationService boards;
    private final StudentVerificationApplicationService profiles;
    private final com.feige.v2.identity.application.CampusAdminService campuses;
    private final ActivityTicketPaymentSupport tickets;
    private final UnitOfWork unitOfWork;

    public V2CampusController(OperationApplicationService operations,
                              ActivityApplicationService activities,
                              ActivitySignupApplicationService signups,
                              BoardApplicationService boards,
                              StudentVerificationApplicationService profiles,
                              com.feige.v2.identity.application.CampusAdminService campuses,
                              ActivityTicketPaymentSupport tickets,
                              UnitOfWork unitOfWork, ActionDecisionPort actions) {
        this.actions = Objects.requireNonNull(actions, "actions");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.activities = Objects.requireNonNull(activities, "activities");
        this.signups = Objects.requireNonNull(signups, "signups");
        this.boards = Objects.requireNonNull(boards, "boards");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.campuses = Objects.requireNonNull(campuses, "campuses");
        this.tickets = Objects.requireNonNull(tickets, "tickets");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    // ------------------------------------------------------------------ 公开校区

    /**
     * 公开校区列表（契约 {@code GET /api/v2/campuses}，V78）。
     *
     * <p>这是本类唯一不取 {@link V2Requests#tenant} 的路由：注册页在用户拿到令牌<b>之前</b>就要
     * 选校区，小程序"定位到校"要在登录前做就近匹配。匿名可接受的原因：返回的只有校区 ID/名称/坐标，
     * 用于注册页选校区与就近检测——没有任何账号、成员关系或业务数据，学校清单本就是
     * "这个平台服务哪些学校"的公开事实（与 {@code /api/v2/auth/register} 同属公开集，
     * 在 {@code V2GatewayProperties.DEFAULT_PUBLIC_PATHS} 里逐条登记，带了坏令牌照样 401）。
     *
     * <p>只出 ACTIVE 校区、按领域 {@code School.schoolId} 升序（这一格对外叫 {@code tenantId}，
     * 契约铁律不在响应体里说 schoolId；
     * {@code findAll} 的固定排序，学校行数以个位数计，
     * 不需要游标分页）；{@code latitude}/{@code longitude} 为 null 时响应里不发该格
     * （NON_NULL 序列化），客户端按"无坐标不参与就近检测"降级。
     */
    @GetMapping("/campuses")
    public CampusPublicListResponse publicCampuses() {
        List<CampusPublicCampusView> items = campuses.publicDirectory().stream()
                .map(c -> new CampusPublicCampusView(V2Wire.tenant(c.schoolId()), c.name(), c.latitude(), c.longitude()))
                .toList();
        return new CampusPublicListResponse(items);
    }

    /**
     * 契约 {@code CampusPublicCampus}：只有公开事实三件套——校区是谁、叫什么、在哪。
     *
     * <p>对外键名与线格式都是契约的 {@code tenantId}（铁律：响应体不得出现 {@code schoolId}；
     * {@code TenantId} 是十进制字符串，BIGINT 直接进 JSON number 会在 2^53 以上静默失真）；
     * 值取自领域 {@code CampusAdminService.PublicCampus.schoolId()}，那一侧的访问器不改名。
     */
    public record CampusPublicCampusView(String tenantId, String name, BigDecimal latitude, BigDecimal longitude) {
    }

    public record CampusPublicListResponse(List<CampusPublicCampusView> items) {
    }

    // ------------------------------------------------------------------ 公告

    /**
     * 已发布公告列表（契约 {@code GET /api/v2/announcements}）。
     *
     * <p>候选由 {@code liveAnnouncements} 给出：state=PUBLISHED 且 publish_at ≤ now 且未过
     * expire_at。到期收敛任务尚未跑到的那条过期公告同样进不来（谓词在 SQL 里），本类不复述过滤。
     */
    @GetMapping("/announcements")
    public UserAnnouncementPage announcements(@RequestParam(required = false) String cursor,
                                              @RequestParam(defaultValue = "20") int limit,
                                              HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<Announcement> page = operations.liveAnnouncements(viewer(request), actor.tenantId(),
                parseCursor(cursor), limit);
        return new UserAnnouncementPage(page.items().stream().map(V2CampusController::announcementView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 契约 {@code UserAnnouncement}：只回已发布态，body 是公告正文（公告本就是发给全校读的）。 */
    public record UserAnnouncementView(String id, String tenantId, String title, String body, String audience,
                                              String state,
                                       Instant publishedAt, Instant createdAt) {
    }

    public record UserAnnouncementPage(List<UserAnnouncementView> items, String nextCursor, boolean hasMore) {
    }

    private static UserAnnouncementView announcementView(Announcement announcement) {
        return new UserAnnouncementView(announcement.id().value(), V2Wire.tenant(announcement.tenantId()),
                AdminStateVocabulary.requirePresent("Announcement.title", announcement.title(),
                        announcement.id()),
                announcement.body(),
                announcement.audience(),
                AdminStateVocabulary.requireEmitted("Announcement.state", announcement.state(),
                        announcement.id()),
                announcement.publishAt(), announcement.createdAt());
    }

    // ------------------------------------------------------------------ 活动

    /** 活动列表（契约 {@code GET /api/v2/activities}）：可见集合见 {@link #activities} 的口径说明。 */
    @GetMapping("/activities")
    public UserActivityPage activities(@RequestParam(required = false) String cursor,
                                       @RequestParam(defaultValue = "20") int limit,
                                       HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<Activity> page = activities.visibleActivities(actor, parseCursor(cursor), limit);
        return new UserActivityPage(page.items().stream().map(V2CampusController::activityView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 活动详情（契约 {@code GET /api/v2/activities/{activityId}}）：低代码数据源
     * ds-activity-detail 的背书端点（2026-10-02 staging 实测登记的缺口）。不可见状态
     * （DRAFT/CANCELLED）与跨租户 id 由领域 byId 统一 404，不区分「不存在」与「不可见」。
     */
    @GetMapping("/activities/{activityId}")
    public UserActivityView activity(@PathVariable String activityId, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return activityView(activities.byId(actor, requireActivityId(activityId)));
    }

    /**
     * 契约 {@code UserActivity}。{@code signedUpCount} 自 V94 起是 {@code activity.signed_up_count}
     * 上的真实事实（占座数，不含候补与已取消），不再是"没这个事实就不发"的缺席字段。
     * {@code capacity = 0} 表示不限名额——客户端不要把它渲染成"0/0"。
     */
    public record UserActivityView(String id, String tenantId, String title, String description, String location,
                                   String state, Integer capacity, Long ticketAmountMinor, String currency,
                                   Instant startsAt, Instant endsAt, Integer signedUpCount,
                                   PublicId coverMediaId) {
    }

    public record UserActivityPage(List<UserActivityView> items, String nextCursor, boolean hasMore) {
    }

    // ------------------------------------------------------------------ 活动报名（V94）

    /**
     * 报名（契约 {@code POST /api/v2/activities/{activityId}/signups}）。
     *
     * <p><b>201 / 200 的分界是"有没有新建事实"</b>：首次报名 201；已经报过（含已签到）
     * 返回 200 + 现状，因为报名是幂等的（目标状态就是"我报上了"）。重复提交返回 409 会让
     * 弱网重试的用户以为没报上，然后再点一次——这是把幂等写成冲突的典型代价。
     *
     * <p>占座成功是 SIGNED_UP、满员进候补是 WAITLISTED，<b>两种都是报名成功</b>：
     * 用 201/202 区分会让客户端把"进候补"当异常处理，而候补本身就是正常结果。
     */
    @PostMapping("/activities/{activityId}/signups")
    public ResponseEntity<ActivitySignupReceiptView> signUp(@PathVariable String activityId,
                                                            HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        String traceId = TraceIdFilter.of(request);
        record SignupOutcome(ActivitySignupReceiptView body, boolean created) {
        }
        SignupOutcome outcome = unitOfWork.inTransaction(() -> {
            ActivitySignupApplicationService.SignupReceipt receipt =
                    signups.signup(actor, requireActivityId(activityId));
            // 付费活动：报名即锁座，支付意图与报名回链必须在同一事务里成立；
            // 建单失败会让整个报名（含占用的座位）一起回滚，不留下「锁着座却没有收银台」的死单。
            // 免费活动不触碰资金面：付款能力未装配也不能影响免费报名。
            V2PaymentController.PaymentView payment = receipt.activity().fee().isPositive()
                    ? tickets.ensureIntent(actor, receipt.activity(), receipt.signup(), traceId) : null;
            return new SignupOutcome(new ActivitySignupReceiptView(signupView(receipt.signup()),
                    activityView(receipt.activity()), payment), receipt.created());
        });
        return ResponseEntity.status(outcome.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(outcome.body());
    }

    /** 我在该活动的报名事实（契约 {@code GET /api/v2/activities/{activityId}/signups/me}）：未报名 404。 */
    @GetMapping("/activities/{activityId}/signups/me")
    public ActivitySignupView mySignup(@PathVariable String activityId, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return signupView(signups.mySignup(actor, requireActivityId(activityId)));
    }

    /**
     * 取消报名（契约 {@code DELETE /api/v2/activities/{activityId}/signups/me}）。
     *
     * <p>200 带回收执而不是 204：回执里的 {@code promoted} 是"你的取消把一位候补递补上了座"这一事实，
     * 用户有权看到自己的操作产生了什么后果（同 ER 系列的"不伪装成功"口径）。
     */
    @DeleteMapping("/activities/{activityId}/signups/me")
    public ActivitySignupCancelView cancelSignUp(@PathVariable String activityId, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        String traceId = TraceIdFilter.of(request);
        record CancelOutcome(ActivitySignupApplicationService.CancelReceipt receipt,
                             V2PaymentController.RefundView refund) {
        }
        CancelOutcome outcome = unitOfWork.inTransaction(() -> {
            ActivitySignupApplicationService.CancelReceipt receipt =
                    signups.cancel(actor, requireActivityId(activityId));
            // 已支付报名：撤销报名与登记原路退款必须同提交；退款受理失败则取消一起回滚，
            // 不能出现「座位已经没了、钱还留在平台」的半程状态。
            V2PaymentController.RefundView refund = receipt.refund()
                    .map(instruction -> tickets.refund(actor, instruction, traceId))
                    .orElse(null);
            return new CancelOutcome(receipt, refund);
        });
        ActivitySignupApplicationService.CancelReceipt receipt = outcome.receipt();
        return new ActivitySignupCancelView(signupView(receipt.cancelled()),
                receipt.promoted().map(V2CampusController::signupView).orElse(null),
                activityView(receipt.activity()), outcome.refund());
    }

    /** 我的报名列表（契约 {@code GET /api/v2/activities/signups/mine}）。 */
    @GetMapping("/activities/signups/mine")
    public ActivitySignupPage mySignups(@RequestParam(required = false) String cursor,
                                        @RequestParam(defaultValue = "20") int limit,
                                        HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<ActivitySignup> page = signups.listMine(actor, parseCursor(cursor), limit);
        return new ActivitySignupPage(page.items().stream().map(V2CampusController::signupView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 契约 {@code ActivitySignupItem}。{@code checkedInAt} 只在 CHECKED_IN 有值，
     * null 由 NON_NULL 序列化省掉——不按"1970-01-01"冒充"还没签到"。
     * {@code paymentOrderId}/{@code paidAt} 只对付费出票有值（V132）。
     */
    public record ActivitySignupView(String id, String activityId, String accountId, String state,
                                     String paymentOrderId, Instant paidAt, Instant checkedInAt,
                                     Instant createdAt, Instant updatedAt) {
    }

    public record ActivitySignupPage(List<ActivitySignupView> items, String nextCursor, boolean hasMore) {
    }

    public record ActivitySignupReceiptView(ActivitySignupView signup, UserActivityView activity,
                                            V2PaymentController.PaymentView payment) {
    }

    public record ActivitySignupCancelView(ActivitySignupView signup, ActivitySignupView promoted,
                                           UserActivityView activity, V2PaymentController.RefundView refund) {
    }

    private static ActivitySignupView signupView(ActivitySignup signup) {
        return new ActivitySignupView(signup.id().value(), signup.activityId().value(),
                signup.accountId().value(),
                AdminStateVocabulary.requireEmitted("ActivitySignupItem.state", signup.state(), signup.id()),
                signup.paymentOrderId() == null ? null : signup.paymentOrderId().value(), signup.paidAt(),
                signup.checkedInAt(), signup.createdAt(), signup.updatedAt());
    }

    private static PublicId requireActivityId(String activityId) {
        if (!PublicId.isValid(activityId)) {
            throw ErrorCode.VALIDATION_FAILED.of("activityId 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(activityId);
    }

    private static UserActivityView activityView(Activity activity) {
        return new UserActivityView(activity.id().value(), V2Wire.tenant(activity.tenantId()),
                AdminStateVocabulary.requirePresent("Activity.title", activity.title(), activity.id()),
                activity.description(),
                activity.location(),
                AdminStateVocabulary.requireEmitted("Activity.state", activity.state(), activity.id()),
                activity.capacity(), activity.fee().minor(), activity.fee().currency(),
                activity.startsAt(), activity.endsAt(), activity.signedUpCount(), activity.coverMediaId());
    }

    // ------------------------------------------------------------------ 板块

    /**
     * 板块列表（契约 {@code GET /api/v2/boards}）：只出 active 板块，INACTIVE 板块不进客户端导航。
     * {@code description} 在 board 表上没有列（管理端建单对非空值响亮拒绝），响应里同样没有这一格。
     */
    @GetMapping("/boards")
    public UserBoardPage boards(@RequestParam(required = false) String cursor,
                                @RequestParam(defaultValue = "20") int limit,
                                HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        actions.require(actor, null, null, BusinessAction.FORUM_BOARD_READ);
        CursorPage<Board> page = boards.activeBoards(actor.tenantId(), parseCursor(cursor), limit);
        return new UserBoardPage(page.items().stream().map(V2CampusController::boardView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 契约 {@code Board}（用户侧子集）：state 由 active 位推导，本出口恒为 ACTIVE。 */
    public record UserBoardView(String id, String tenantId, String name, String slug, String description,
                                Boolean requiresVerification, Integer sortIndex, String state) {
    }

    public record UserBoardPage(List<UserBoardView> items, String nextCursor, boolean hasMore) {
    }

    private static UserBoardView boardView(Board board) {
        return new UserBoardView(board.id().value(), V2Wire.tenant(board.tenantId()),
                AdminStateVocabulary.requirePresent("Board.name", board.name(), board.id()),
                board.code(), board.description(), board.verifiedOnly(), board.sortOrder(),
                AdminStateVocabulary.requireEmitted("Board.state",
                        board.active() ? "ACTIVE" : "INACTIVE", board.id()));
    }

    // ------------------------------------------------------------------ 反馈

    /**
     * 我的反馈列表（契约 {@code GET /api/v2/feedback}）：归属只取签名账号。
     *
     * <p>列表视图由服务层 {@code redacted()} 抹掉联系方式，但保留 reply/repliedAt——
     * 管理员回复是用户可见的事实；没有这个读端点，V36 落库的 reply 永远到不了用户眼前。
     */
    @GetMapping("/feedback")
    public FeedbackListView listMyFeedback(@RequestParam(required = false) String cursor,
                                           @RequestParam(defaultValue = "20") int limit,
                                           HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<FeedbackTicket> page = operations.listMyFeedback(actor, cursorOf(cursor), limit);
        return new FeedbackListView(page.items().stream().map(V2CampusController::feedbackView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private static FeedbackView feedbackView(FeedbackTicket ticket) {
        return new FeedbackView(ticket.id().value(),
                AdminStateVocabulary.requireEmitted("Feedback.category", ticket.kind(), ticket.id()),
                ticket.detail(),
                AdminStateVocabulary.requireEmitted("Feedback.state", ticket.state(), ticket.id()),
                AdminStateVocabulary.emitOrOmit("Feedback.outcome", ticket.outcome()),
                ticket.reply(), ticket.createdAt(), ticket.repliedAt(), ticket.responseDeadline(),
                ticket.resolutionDeadline());
    }

    private static PublicId cursorOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    /**
     * 提交反馈工单（契约 {@code POST /api/v2/feedback}，201）。
     *
     * <p>缺 {@code Idempotency-Key} 直接 400；同键重放返回首次那条工单（唯一键
     * {@code uk_feedback_idem} 仲裁，不先读后写）。{@code subject} 在工单表上没有列——
     * 非空值响亮拒绝而不是收下就丢，那会让用户以为标题已提交。
     */
    @PostMapping("/feedback")
    @ResponseStatus(HttpStatus.CREATED)
    public FeedbackReceiptView submitFeedback(@RequestBody @Valid FeedbackCreateRequest body,
                                              HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("提交反馈必须携带 Idempotency-Key 头");
        }
        if (body.subject() != null && !body.subject().isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "feedback_ticket 表没有 subject 列：契约该字段当前没有落点，请先登记迁移再传");
        }
        FeedbackTicket ticket = operations.submitFeedback(actor,
                AdminStateVocabulary.requireEmitted("Feedback.category", body.category().name()),
                body.body(), key.scopedTo(actor.actorId(), "feedback.submit"));
        return new FeedbackReceiptView(ticket.id().value(),
                AdminStateVocabulary.requireEmitted("Feedback.state", ticket.state(), ticket.id()),
                ticket.createdAt());
    }

    /**
     * 契约 {@code FeedbackCreateRequest}：category 取值与工单表的 kind 词表同源
     * （{@code AdminStateVocabulary.FEEDBACK_CATEGORY}），未声明字段由全局
     * {@code fail-on-unknown-properties} 拒成 400。
     */
    public record FeedbackCreateRequest(@NotNull FeedbackCategory category,
                                        @Size(max = 64) String subject,
                                        @NotBlank @Size(max = 4000) String body) {
    }

    /** 契约 {@code Feedback.category} 的取值集合（= FeedbackTicket 领域 kind 词表）。 */
    public enum FeedbackCategory {
        BUG, SUGGESTION, ABUSE, PAYMENT, OTHER
    }

    /** 契约 {@code Feedback} 的提交回执子集：刚提交的工单没有 reply/repliedAt 可回。 */
    public record FeedbackReceiptView(String id, String state, Instant createdAt,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) Instant responseDeadline,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) Instant resolutionDeadline) {
        public FeedbackReceiptView(String id, String state, Instant createdAt) {
            this(id, state, createdAt, null, null);
        }
    }

    /** 契约 {@code Feedback} 的用户侧列表投影：不含租户/提交者/联系方式，保留回复事实。 */
    public record FeedbackView(String id, String category, String content, String state, String outcome, String reply,
                               Instant createdAt, Instant repliedAt,
                               @JsonInclude(JsonInclude.Include.NON_NULL) Instant responseDeadline,
                               @JsonInclude(JsonInclude.Include.NON_NULL) Instant resolutionDeadline) {
    }

    /** 契约 {@code FeedbackListResponse}。 */
    public record FeedbackListView(List<FeedbackView> items, String nextCursor, boolean hasMore) {
    }

    // ------------------------------------------------------------------ 私有

    /** 读路径的读者快照：公告侧"能否读该校"用它判定（本校恒可读）。 */
    private ViewerAccess viewer(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new ViewerAccess(actor.actorId(), actor.role(), actor.tenantId(), snapshot.status(),
                snapshot.verificationSchoolId(), snapshot.policyVersion(), actor.viewScope());
    }

    /** 游标是资源 ID：拼错的游标 400（VALIDATION_FAILED），不静默当作首页。 */
    private static PublicId parseCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return PublicId.parse(raw);
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
    }
}
