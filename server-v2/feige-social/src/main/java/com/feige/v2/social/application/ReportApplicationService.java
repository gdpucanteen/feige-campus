package com.feige.v2.social.application;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.domain.ContentInteractionVerb;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ContentModerationPort;
import com.feige.v2.social.port.DirectMessageReportAccessPort;
import com.feige.v2.social.port.ReportRepository;
import com.feige.v2.social.port.SecondhandListingVisibilityPort;

/**
 * 举报用例与"举报联动折叠"。
 *
 * <p>折叠阈值按<b>去重后的独立举报人数</b>计算，同一人重复举报只留痕不计数；
 * 折叠本身是可逆的可见性事实（评论留在库里可申诉），内容侧的折叠通过端口请求，
 * 社交侧不直接改内容状态。
 */
public final class ReportApplicationService {

    /**
     * 举报结果通知的落地页：小程序"我的举报"结果页（{@code apps/mini-program/src/app.config.ts}
     * 注册路径，数据源就是本服务的 {@link #myReports}）。V111 起 {@code notification.route} 是
     * 站内信与微信渠道共用的跳转路径，所以这里给的是小程序真路由（{@code /v2/} 前缀），
     * 不是渠道侧那批 {@code /pages/**} 历史模板。
     */
    static final String REPORT_OUTCOME_ROUTE = "/v2/pages/reports/index";

    private final ReportRepository reports;
    private final CommentRepository comments;
    private final CommentApplicationService commentService;
    private final ContentAccessQueryPort contentAccess;
    private final ContentModerationPort contentModeration;
    private final com.feige.v2.social.port.SocialActorQueryPort actors;
    private final NotificationApplicationService notifications;
    private final java.util.function.Supplier<SocialOperationSettings> settings;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final SecondhandListingVisibilityPort listingVisibility;
    private final DirectMessageReportAccessPort directMessageReports;
    private DirectMessageReportAuthorizer directMessageReportAuthorizer;

    @FunctionalInterface
    public interface DirectMessageReportAuthorizer {
        void requireReportable(ActiveTenant reporter, PublicId messageId);
    }

    public ReportApplicationService(ReportRepository reports, CommentRepository comments,
                                    CommentApplicationService commentService,
                                    ContentAccessQueryPort contentAccess,
                                    ContentModerationPort contentModeration,
                                    com.feige.v2.social.port.SocialActorQueryPort actors,
                                    NotificationApplicationService notifications,
                                    java.util.function.Supplier<SocialOperationSettings> settings,
                                    TimeProvider time, UnitOfWork unitOfWork,
                                    SecondhandListingVisibilityPort listingVisibility,
                                    DirectMessageReportAccessPort directMessageReports) {
        this.reports = Objects.requireNonNull(reports, "reports");
        this.comments = Objects.requireNonNull(comments, "comments");
        this.commentService = Objects.requireNonNull(commentService, "commentService");
        this.contentAccess = Objects.requireNonNull(contentAccess, "contentAccess");
        this.contentModeration = Objects.requireNonNull(contentModeration, "contentModeration");
        this.actors = Objects.requireNonNull(actors, "actors");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.listingVisibility = Objects.requireNonNull(listingVisibility, "listingVisibility");
        this.directMessageReports = Objects.requireNonNull(directMessageReports, "directMessageReports");
    }

    /** The history policy check is invoked from {@link #fileInTx} inside the report write unit of work. */
    public void setDirectMessageReportAuthorizer(DirectMessageReportAuthorizer authorizer) {
        this.directMessageReportAuthorizer = Objects.requireNonNull(authorizer, "authorizer");
    }

    /** @param foldedByThreshold 本次举报是否刚好触发自动折叠 */
    public record Filing(Report report, boolean duplicate, long distinctReporters, boolean foldedByThreshold) {
    }

    public Filing file(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType,
                       Report.Reason reason, String detail) {
        return unitOfWork.inTransaction(() -> fileInTx(ctx, targetId, targetType, reason, detail));
    }

    /** 举报整链（事实登记 + 阈值折叠 + 举报联动收口评论）一个工作单元。 */
    private Filing fileInTx(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType,
                            Report.Reason reason, String detail) {
        requireCanSeeTarget(ctx, targetId, targetType);
        long tenantId = tenantOf(ctx, targetId, targetType);
        Report candidate = Report.pending(PublicId.random(), targetId, targetType, tenantId, ctx.actorId(), reason,
                detail, time.now(), false);
        Optional<Report> inserted = reports.insertIfNew(candidate);
        if (inserted.isEmpty()) {
            // 重复举报只留一条痕迹：按"未折叠"返回，避免举报人通过返回码猜阈值。
            return new Filing(candidate, true, reports.distinctReporters(targetId, targetType), false);
        }
        long reporters = reports.distinctReporters(targetId, targetType);
        if (reporters < settings.get().reportFoldThreshold()) {
            return new Filing(inserted.get(), false, reporters, false);
        }
        Report folded = inserted.get().folded(time.now());
        reports.update(folded);
        boolean applied = foldTarget(ctx, targetId, targetType, folded.reportId());
        return new Filing(folded, false, reporters, applied);
    }

    /** 管理员裁决：成立则维持折叠，驳回则解除折叠。 */
    public Report decide(SocialCommandContext ctx, PublicId reportId, Report.Status outcome, String reason) {
        if (!ctx.administrative()) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "只有管理员可裁决举报");
        }
        return unitOfWork.inTransaction(() -> decideInTx(ctx, reportId, outcome, reason));
    }

    /**
     * 举报目标预览（论坛 B1.5 盲裁收口）：被举报评论正文对裁决人解密。
     * 管理员守卫在交付层（administrator 过滤器），租户归属在这里裁决——跨校评论 404。
     * 配图引用（V64）随评论聚合事实下发：裁决人经管理端媒体预览端点逐张查看
     * （仅 APPROVED 可签，未过审的图签不出 = 如实不可见）。
     */
    public CommentPreview commentPreview(SocialCommandContext ctx, PublicId commentId) {
        if (!ctx.administrative()) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "只有管理员可查看举报目标");
        }
        Comment comment = comments.findById(commentId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("被举报评论不存在"));
        ctx.tenant().requireSameTenant(comment.tenantId());
        return new CommentPreview(comment.id(), comment.contentId(), comment.persistedBodyForStorage(),
                comment.status(), comment.anonymous(), comment.createdAt(), comment.mediaIds());
    }

    /** 举报目标预览视图（契约 {@code AdminCommentDetail}）。 */
    public record CommentPreview(PublicId commentId, PublicId contentId, String body, CommentStatus status,
                                 boolean anonymous, java.time.Instant createdAt, List<PublicId> mediaIds) {

        /** 防御性拷贝：预览是只读快照（SpotBugs EI_EXPOSE_REP/REP2）。 */
        public CommentPreview {
            mediaIds = mediaIds == null ? List.of() : List.copyOf(mediaIds);
        }

        @Override
        public List<PublicId> mediaIds() {
            return List.copyOf(mediaIds);
        }
    }

    /** 管理端举报队列行：裁决理由不回读（走 operation_audit），duplicate 是存储口径（库里无行）。 */
    public record ReportAdminView(PublicId reportId, PublicId targetId, ReactionTargetType targetType,
                                  PublicId reporterId, Report.Reason reason, String detail, Report.Status status,
                                  java.time.Instant createdAt, java.time.Instant decidedAt, PublicId decidedBy) {
    }

    /** 队列页大小上限（管理端读取，配合 SocialOperationSettings 钳制）。 */
    static final int QUEUE_PAGE_CEILING = 50;

    /**
     * 举报队列（本校、按状态过滤、时间倒序游标分页）。管理端裁决工作台的数据源：
     * 待处理 + 已折叠两态是"待裁决"，成立/驳回是历史。折叠后的评论只有走到这里的
     * REJECTED 裁决才会解封（{@code decideInTx} 的 releaseFold）。
     */
    public CursorPage<ReportAdminView> queue(SocialCommandContext ctx, java.util.Collection<Report.Status> states,
                                             String cursor, int limit) {
        if (!ctx.administrative()) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "只有管理员可查看举报队列");
        }
        CursorPage<Report> page = reports.pageByState(ctx.tenantId(), states, cursor,
                settings.get().clamp(limit, QUEUE_PAGE_CEILING));
        List<ReportAdminView> views = page.items().stream()
                .map(report -> new ReportAdminView(report.reportId(), report.targetId(), report.targetType(),
                        report.reporterId(), report.reason(), report.detail(), report.status(),
                        report.createdAt(), report.decidedAt(), report.decidedBy()))
                .toList();
        return new CursorPage<>(List.copyOf(views), page.nextCursor(), page.hasMore());
    }

    /**
     * 举报人结果列表（M2 残余：举报结果页）：只返回本人提交的举报，含待处理/已折叠/成立/驳回
     * 与人工裁决理由。租户与账号全部取自服务端上下文，不接受查询参数指定他人。
     */
    public CursorPage<MyReportView> myReports(SocialCommandContext ctx, String cursor, int limit) {
        CursorPage<Report> page = reports.pageByReporter(ctx.tenantId(), ctx.actorId(), cursor,
                settings.get().clamp(limit, QUEUE_PAGE_CEILING));
        List<MyReportView> views = page.items().stream()
                .map(report -> new MyReportView(report.reportId(), report.targetId(), report.targetType(),
                        report.reason(), report.detail(), report.status(), report.createdAt(),
                        report.decidedAt(), report.decisionReason()))
                .toList();
        return new CursorPage<>(List.copyOf(views), page.nextCursor(), page.hasMore());
    }

    public Report myReport(SocialCommandContext ctx, PublicId reportId) {
        return reports.findById(reportId)
                .filter(report -> report.tenantId() == ctx.tenantId())
                .filter(report -> report.reporterId().equals(ctx.actorId()))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("举报案件不存在"));
    }

    /** 举报人结果行：不暴露裁决人账号（举报人只需要结果与理由）。 */
    public record MyReportView(PublicId reportId, PublicId targetId, ReactionTargetType targetType,
                               Report.Reason reason, String detail, Report.Status status,
                               java.time.Instant createdAt, java.time.Instant decidedAt, String decisionReason) {
    }

    /**
     * 管理端按举报人取举报（2026-11-08 时间线扩类）：治理视角行 ReportAdminView，
     * 租户谓词由仓储实现强制；管理员闸在 Web 层（与其它 timeline 链一致）。
     */
    public CursorPage<ReportAdminView> adminReportsByReporter(long tenantId, PublicId reporterId, String cursor, int limit) {
        CursorPage<Report> page = reports.pageByReporter(tenantId, reporterId, cursor,
                settings.get().clamp(limit, QUEUE_PAGE_CEILING));
        List<ReportAdminView> views = page.items().stream()
                .map(report -> new ReportAdminView(report.reportId(), report.targetId(), report.targetType(),
                        report.reporterId(), report.reason(), report.detail(), report.status(),
                        report.createdAt(), report.decidedAt(), report.decidedBy()))
                .toList();
        return new CursorPage<>(List.copyOf(views), page.nextCursor(), page.hasMore());
    }

    private Report decideInTx(SocialCommandContext ctx, PublicId reportId, Report.Status outcome, String reason) {
        Report report = reports.findById(reportId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("举报不存在"));
        // 裁决是治理写：先确认这条举报属于当前学校，再动被举报对象。少了这一步，
        // 任一管理员拿到别校的举报 ID 就能驳回它并把对方被折叠的评论放出来。
        ctx.tenant().requireSameTenant(report.tenantId());
        if (report.status() == Report.Status.UPHELD || report.status() == Report.Status.REJECTED) {
            // 终态守卫（论坛审查 2026-10-01 P2-6）：此前 UPHELD⇄REJECTED 可反复翻转，每次都重复
            // 触发解封/维持联动与审计行；控制器要求的 Idempotency-Key 只进上下文未消费，
            // 网关同键重试即翻案。终态拒绝是可靠防线（重试拿到 409"已裁决"而非翻转）。
            throw ErrorCode.CONFLICT.of("举报已裁决（" + report.status() + "），不可再次裁决");
        }
        Report decided = report.decide(ctx.actorId(), outcome, reason, time.now());
        reports.update(decided);
        if (outcome == Report.Status.REJECTED) {
            // 解封前提：该目标再无其他未决举报（论坛审查 2026-10-01 P2-7）——5 人举报折叠的
            // 评论不能第 1 份被驳回就解封，其余 4 份"挂着但已解封"。
            boolean othersUndecided = reports.pendingFor(decided.targetId(), decided.targetType(), 2).stream()
                    .anyMatch(other -> !other.reportId().equals(decided.reportId()));
            if (!othersUndecided) {
                releaseFold(ctx, decided);
            }
        }
        // 闭环通知：举报人必须在裁决落定后收到站内信（成立/驳回都发）。eventId 用举报行 ID 保证
        // 一次裁决只扇出一条（终态守卫已挡住重复裁决，这里再叠一层幂等键双保险）；尊重举报人对
        // SYSTEM 类通知的退订设置。LISTING 商品举报虽已开用户入口，但通知目标类型枚举没有 LISTING
        // 槽位（扩展目标类型是独立契约变更），暂不发；COURSE 无入口，不发。
        notifyReporterOutcome(decided);
        return decided;
    }

    /**
     * 给举报人发"举报已处理"站内信（SYSTEM 类，不回传正文）。
     *
     * <p>通知只带两样自己的事实：目标 ID（被举报对象，历史口径，幂等键要用它）与
     * {@code route}（举报结果页，PMX-P1-12——"去看结论"的落点，不是被举报对象）。
     * <b>结论本身不落通知</b>：成立/驳回与理由的唯一真源是这条举报行，读侧按 {@link ReportOutcomeEvent}
     * 的键回读，避免同一句治理文本存两份各说一套。
     */
    private void notifyReporterOutcome(Report report) {
        Notification.NotificationTargetType targetType = switch (report.targetType()) {
            case CONTENT -> Notification.NotificationTargetType.CONTENT;
            case COMMENT -> Notification.NotificationTargetType.COMMENT;
            case USER -> Notification.NotificationTargetType.USER;
            // LISTING 补位（W2-I-P2-005 收口）：商品举报的裁决结论此前只有 CONTENT/COMMENT/USER
            // 三档有通知——举报人对自己报的商品拿不到任何反馈。契约 Notification.targetType 是
            // 自由字符串（非枚举），目标类型扩列无需契约变更。
            case LISTING -> Notification.NotificationTargetType.LISTING;
            // COURSE 无用户入口（举报 REST 入口未开通），保持不发。
            case COURSE -> null;
            // 私信案件沿用举报结果页专属 route；通知只携带目标类型与消息 ID，不复制私信正文。
            case DIRECT_MESSAGE -> Notification.NotificationTargetType.DIRECT_MESSAGE;
        };
        if (targetType == null) {
            return;
        }
        notifications.issue(new NotificationApplicationService.Issuance(
                report.reporterId(), null, Notification.NotificationAction.SYSTEM,
                targetType, report.targetId(), null, report.tenantId(),
                ReportOutcomeEvent.eventId(report.reportId()), null, null, null, REPORT_OUTCOME_ROUTE));
    }

    // ------------------------------------------------------------------ 内部

    /** 举报要求"看得见目标"：否则任何人都能用举报接口枚举受闸门保护的内容。 */
    private void requireCanSeeTarget(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType) {
        switch (targetType) {
            case CONTENT -> requireAllowed(contentAccess.decideInteract(ctx.viewerAccess(), targetId,
                    ContentInteractionVerb.REPORT));
            case COMMENT -> {
                Comment comment = comments.findById(targetId)
                        .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在"));
                if (comment.anonymous() || comment.parentId() != null && comments.findById(comment.rootId())
                        .filter(root -> root.tenantId() == comment.tenantId()
                                && root.contentId().equals(comment.contentId()) && !root.anonymous())
                        .isEmpty()) {
                    throw ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在");
                }
                requireAllowed(contentAccess.decideInteract(ctx.viewerAccess(), comment.contentId(),
                        ContentInteractionVerb.REPORT));
            }
            case USER -> {
                // 用户主页举报不设内容闸门，但目标必须真实存在（B2）：零校验会让任意 UUID 都能
                // 开出工单，污染管理端裁决队列。归属学校校验落在 tenantOf 的 USER 分支（取目标账号
                // 的 homeSchoolId 再 requireSameTenant）——论坛审查 2026-10-12 P2-2。
                if (actors.findActor(targetId).isEmpty()) {
                    throw ErrorCode.RESOURCE_NOT_FOUND.of("被举报用户不存在");
                }
            }
            case DIRECT_MESSAGE -> {
                if (directMessageReportAuthorizer == null) {
                    throw ErrorCode.ACCESS_DENIED.of("当前无法验证私信历史访问权限");
                }
                directMessageReportAuthorizer.requireReportable(ctx.tenant(), targetId);
                if (!directMessageReports.reportableBy(ctx.tenantId(), ctx.actorId(), targetId)) {
                    throw ErrorCode.RESOURCE_NOT_FOUND.of("私信不存在或不可举报");
                }
            }
            case LISTING -> {
                // 商品举报入口接线后（V2 尾项收口）：可见性闸复用收藏夹 LISTING 的唯一事实源
                // （同租户 + ON_SALE + 未软删）。已下架/已售出/跨校/不存在的商品与"看不见"同答 404——
                // 否则任意 UUID 都能开出工单，且 404/201 差异构成商品存在性预言机。
                if (!listingVisibility.visibleInTenant(ctx.tenantId(), targetId)) {
                    throw ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在或已下架");
                }
            }
            case COURSE -> {
                // 课程举报 REST 入口尚未开通：领域预留目标类型，收到即 404（与"看不见"同答）。
            }
        }
    }

    private long tenantOf(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType) {
        long tenantId = switch (targetType) {
            case CONTENT -> contentAccess.tenantOf(targetId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在"));
            case COMMENT -> comments.findById(targetId)
                    .map(Comment::tenantId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在"));
            case LISTING, COURSE, DIRECT_MESSAGE -> ctx.tenantId();
            // 用户目标的租户 = 目标账号的归属学校（论坛审查 2026-10-12 P2-2）：此前直接返回
            // ctx.tenantId()，让下面的 requireSameTenant 恒真——A 校可对 B 校用户开举报工单并落入
            // A 校队列（A 校管理员可见 B 校用户 PublicId），404/201 差异还构成全局账号存在性预言机。
            case USER -> {
                AuthorSnapshot target = actors.findActor(targetId)
                        .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("被举报用户不存在"));
                if (target.homeSchoolId() == null) {
                    throw new V2Exception(ErrorCode.TENANT_MISMATCH, "被举报用户没有归属学校，无法受理");
                }
                yield target.homeSchoolId();
            }
        };
        ctx.tenant().requireSameTenant(tenantId);
        return tenantId;
    }

    private void requireAllowed(AccessDecision decision) {
        if (decision == null || !decision.allowed()) {
            throw new V2Exception(decision == null ? ErrorCode.ACCESS_DENIED : decision.errorCodeOrDefault(),
                    "无权举报该目标");
        }
    }

    private boolean foldTarget(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType,
                              PublicId reportId) {
        return switch (targetType) {
            case CONTENT -> contentModeration.requestCollapse(targetId, reportId, ctx.actorId(),
                    "举报达到自动折叠阈值");
            case COMMENT -> {
                commentService.foldByReport(ctx, targetId);
                yield true;
            }
            case LISTING, COURSE, USER, DIRECT_MESSAGE -> false;
        };
    }

    private void releaseFold(SocialCommandContext ctx, Report report) {
        if (report.targetType() == ReactionTargetType.COMMENT) {
            commentService.unfold(ctx, report.targetId());
        } else if (report.targetType() == ReactionTargetType.CONTENT) {
            contentModeration.requestExpand(report.targetId(), report.reportId(), ctx.actorId(), "举报驳回，解除折叠");
        }
    }
}
