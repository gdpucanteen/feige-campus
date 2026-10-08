package com.feige.v2.web.rest.campus;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.Activity;
import com.feige.v2.platform.operation.ActivityApplicationService;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.operation.Board;
import com.feige.v2.platform.operation.BoardApplicationService;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.web.rest.admin.AdminStateVocabulary;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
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
 *   <li>租户一律取服务端签发的 {@link V2Requests#tenant}（activeTenantId 即本校），
 *       四条路由都不接收任何 schoolId 参数——"看哪个学校"不是请求方可表达的事；</li>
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

    private final OperationApplicationService operations;
    private final ActivityApplicationService activities;
    private final BoardApplicationService boards;
    private final StudentVerificationApplicationService profiles;

    public V2CampusController(OperationApplicationService operations,
                              ActivityApplicationService activities,
                              BoardApplicationService boards,
                              StudentVerificationApplicationService profiles) {
        this.operations = Objects.requireNonNull(operations, "operations");
        this.activities = Objects.requireNonNull(activities, "activities");
        this.boards = Objects.requireNonNull(boards, "boards");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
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
    public record UserAnnouncementView(String id, String tenantId, String title, String body, String state,
                                       Instant publishedAt, Instant createdAt) {
    }

    public record UserAnnouncementPage(List<UserAnnouncementView> items, String nextCursor, boolean hasMore) {
    }

    private static UserAnnouncementView announcementView(Announcement announcement) {
        return new UserAnnouncementView(announcement.id().value(), V2Wire.tenant(announcement.tenantId()),
                AdminStateVocabulary.requirePresent("Announcement.title", announcement.title(),
                        announcement.id()),
                announcement.body(),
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
        CursorPage<Activity> page = activities.visibleActivities(actor.tenantId(), parseCursor(cursor), limit);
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
        if (!PublicId.isValid(activityId)) {
            throw ErrorCode.VALIDATION_FAILED.of("activityId 不是合法的 UUIDv7 标识");
        }
        return activityView(activities.byId(actor, PublicId.parse(activityId)));
    }

    /**
     * 契约 {@code UserActivity}。{@code signedUpCount} 是报名事实表（本期未装配）的计数，
     * 列表行没有这个事实就不发——不按 0 冒充"没人报名"。
     */
    public record UserActivityView(String id, String tenantId, String title, String description, String state,
                                   Integer capacity, Long ticketAmountMinor, String currency, Instant startsAt,
                                   Instant endsAt) {
    }

    public record UserActivityPage(List<UserActivityView> items, String nextCursor, boolean hasMore) {
    }

    private static UserActivityView activityView(Activity activity) {
        return new UserActivityView(activity.id().value(), V2Wire.tenant(activity.tenantId()),
                AdminStateVocabulary.requirePresent("Activity.title", activity.title(), activity.id()),
                activity.description(),
                AdminStateVocabulary.requireEmitted("Activity.state", activity.state(), activity.id()),
                activity.capacity(), activity.fee().minor(), activity.fee().currency(),
                activity.startsAt(), activity.endsAt());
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
        CursorPage<Board> page = boards.activeBoards(actor.tenantId(), parseCursor(cursor), limit);
        return new UserBoardPage(page.items().stream().map(V2CampusController::boardView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 契约 {@code Board}（用户侧子集）：state 由 active 位推导，本出口恒为 ACTIVE。 */
    public record UserBoardView(String id, String tenantId, String name, String slug, Boolean requiresVerification,
                                Integer sortIndex, String state) {
    }

    public record UserBoardPage(List<UserBoardView> items, String nextCursor, boolean hasMore) {
    }

    private static UserBoardView boardView(Board board) {
        return new UserBoardView(board.id().value(), V2Wire.tenant(board.tenantId()),
                AdminStateVocabulary.requirePresent("Board.name", board.name(), board.id()),
                board.code(), board.verifiedOnly(), board.sortOrder(),
                AdminStateVocabulary.requireEmitted("Board.state",
                        board.active() ? "ACTIVE" : "INACTIVE", board.id()));
    }

    // ------------------------------------------------------------------ 反馈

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
    public record FeedbackReceiptView(String id, String state, Instant createdAt) {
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
