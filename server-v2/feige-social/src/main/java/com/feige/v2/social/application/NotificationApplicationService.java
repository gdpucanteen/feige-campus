package com.feige.v2.social.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.domain.ContentSummary;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.domain.Report;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ContentSummaryQueryPort;
import com.feige.v2.social.port.DomainEventPublisher;
import com.feige.v2.social.port.IdempotentNotificationRepository;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import com.feige.v2.social.port.ReportOutcomeQueryPort;

/**
 * 通知用例。
 *
 * <p>两条硬规则：
 * <ol>
 *   <li><b>幂等</b>：业务级唯一键 = 收件人 + 操作者 + 动作 + 目标，事件级唯一键 = 稳定 eventId。
 *       同一事件重放只落一条事实；两个不同的人做同一动作绝不能合并成一条。</li>
 *   <li><b>正文脱敏</b>：通知存储里<b>不存正文</b>，展示/推送时按收件人的权限重新解析内容访问判定。
 *       判定被拒时只出现占位文案，操作者身份也一并不披露。</li>
 * </ol>
 */
public final class NotificationApplicationService {

    private final IdempotentNotificationRepository notifications;
    private final ContentAccessQueryPort contentAccess;
    private final ContentSummaryQueryPort contentSummaries;
    private final RealtimeDeliveryPort realtime;
    private final DomainEventPublisher events;
    private final com.feige.v2.social.port.NotificationMuteQueryPort muteQuery;
    private final java.util.function.Supplier<SocialOperationSettings> settings;
    private final TimeProvider time;

    // 可选（通知落库埋点）：默认 noop，纯社交单测环境零感知；生产装配期由 bootstrap 注入。
    private volatile com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    /**
     * 可选（举报结论回读，PMX-P1-12）：默认 {@link ReportOutcomeQueryPort#NONE}，未接线时举报结果
     * 通知退回历史口径「系统通知」（宁可少说结论，也不给渲染链加一条必须存在的依赖）。
     * 装配由 {@code SocialConfiguration.compose} 在组装时挂上——它和通知服务共用同一个
     * {@code ReportRepository}，不存在跨上下文取数。
     */
    private volatile ReportOutcomeQueryPort reportOutcomes = ReportOutcomeQueryPort.NONE;
    private volatile ActionDecisionPort actionDecisions;
    private java.util.function.Function<ViewerAccess, java.util.function.Consumer<Notification>> referenceAccess =
            viewer -> notice -> {};

    public void setReferenceAccess(java.util.function.Function<ViewerAccess, java.util.function.Consumer<Notification>> access) {
        referenceAccess = Objects.requireNonNull(access);
    }

    /** 举报结论只读端口：装配期注入。 */
    public void setReportOutcomes(ReportOutcomeQueryPort reportOutcomes) {
        this.reportOutcomes = reportOutcomes == null ? ReportOutcomeQueryPort.NONE : reportOutcomes;
    }

    /** 私信通知的列表和未读聚合复用商品/普通会话现行历史权限。 */
    public void setActionDecisions(ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions);
    }

    /** 业务指标端口：装配期由 bootstrap 在 compose 后注入。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = metrics == null ? com.feige.v2.kernel.observability.V2Metrics.noop() : metrics;
    }

    public NotificationApplicationService(IdempotentNotificationRepository notifications,
                                          ContentAccessQueryPort contentAccess,
                                          ContentSummaryQueryPort contentSummaries,
                                          RealtimeDeliveryPort realtime, DomainEventPublisher events,
                                          com.feige.v2.social.port.NotificationMuteQueryPort muteQuery,
                                          java.util.function.Supplier<SocialOperationSettings> settings,
                                          TimeProvider time) {
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.contentAccess = Objects.requireNonNull(contentAccess, "contentAccess");
        this.contentSummaries = Objects.requireNonNull(contentSummaries, "contentSummaries");
        this.realtime = Objects.requireNonNull(realtime, "realtime");
        this.events = Objects.requireNonNull(events, "events");
        this.muteQuery = Objects.requireNonNull(muteQuery, "muteQuery");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * @param eventId 业务级事件键——{@code notification.event_id} 列，标记"这条通知由哪个业务动作触发"。
     *                <b>它不是 UUID、也不得进事件信封</b>（见 {@link #publishIssued}）：DM/评论回复/关注/点赞
     *                都拼了形如 {@code dm:<msgId>} 的稳定键，用来在同一事件扇出多收件人时把多行归到一起，
     *                并支撑 {@code findByEventId} 的重放查找。真正的幂等唯一性在
     *                {@code (recipient_id, dedupe_key)} 联合唯一键上，不在这一列。
     */
    public record Issuance(PublicId recipientId, PublicId actorId, Notification.NotificationAction action,
                           Notification.NotificationTargetType targetType, PublicId targetId, PublicId contentId,
                           long tenantId, String eventId, PublicId exposedActorId, String dedupeToken,
                           String actorAlias, String route) {

        /** 历史口径（无消息维度/无路由）的便捷构造：幂等键与既有事实完全同形。 */
        public Issuance(PublicId recipientId, PublicId actorId, Notification.NotificationAction action,
                        Notification.NotificationTargetType targetType, PublicId targetId, PublicId contentId,
                        long tenantId, String eventId, PublicId exposedActorId) {
            this(recipientId, actorId, action, targetType, targetId, contentId, tenantId, eventId, exposedActorId,
                    null, null, null);
        }

        /** 带消息维度的历史口径便捷构造（DM 逐消息键）：actorAlias/route=null。 */
        public Issuance(PublicId recipientId, PublicId actorId, Notification.NotificationAction action,
                        Notification.NotificationTargetType targetType, PublicId targetId, PublicId contentId,
                        long tenantId, String eventId, PublicId exposedActorId, String dedupeToken) {
            this(recipientId, actorId, action, targetType, targetId, contentId, tenantId, eventId, exposedActorId,
                    dedupeToken, null, null);
        }

        public Issuance {
            Objects.requireNonNull(recipientId, "recipientId");
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(targetType, "targetType");
            Objects.requireNonNull(targetId, "targetId");
            Objects.requireNonNull(eventId, "eventId");
            if (action != Notification.NotificationAction.SYSTEM && actorId == null) {
                throw ErrorCode.VALIDATION_FAILED.of("社交动作通知必须有操作者");
            }
            if (actorAlias != null && actorAlias.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("通知操作者昵称不能为空白");
            }
        }
    }

    /** @param outcome CREATED / REPLAY / SELF_SKIPPED */
    public record Receipt(Outcome outcome, Notification notification, String reason) {

        public enum Outcome {
            CREATED, REPLAY, SELF_SKIPPED
        }

        public boolean created() {
            return outcome == Outcome.CREATED;
        }
    }

    /**
     * 收件人视角的通知呈现结果。
     *
     * @param snippet 承载内容按读者权限解出的正文摘要（码点截断 120，Threads 活动行灰色预览同型）；
     *                无权/已删/无正文类目为 {@code null}。标题只承载动作句，摘要在本字段单独下发。
     * @param mediaId 承载内容首图媒体 ID（APPROVED）；无图或缺席为 {@code null}，客户端经
     *                既有媒体下载端点换短时链渲染缩略图（与 feed 封面同一通道）。
     * @param route   服务端下发的落地页路径（{@code notification.route}）；历史行与非导航类通知为
     *                {@code null}，客户端退回按类目派生。
     * @param outcome 举报裁决结论（PMX-P1-12）：只在举报结果通知、且举报行已走到终态时非空。
     *                值直接取举报行的 {@code Report.Status}，不在通知里另存一份治理文本。
     * @param decisionReason 裁决理由摘要（同样码点截断 120）；与 outcome 同进同出。
     */
    public record NotificationView(PublicId notificationId, Notification.NotificationAction action,
                                   boolean allowed, ErrorCode denial, String body, PublicId exposedActorId,
                                   PublicId contentId, Notification.NotificationTargetType targetType,
                                   PublicId targetId, boolean read, java.time.Instant createdAt,
                                   java.time.Instant readAt, String snippet, PublicId mediaId,
                                   String route, Report.Status outcome, String decisionReason) {

        public NotificationView {
            if (!allowed && !AccessDecision.MASKED_EXCERPT.equals(body)) {
                throw new V2Exception(ErrorCode.CONTENT_VISIBILITY_DENIED, "被拒通知携带了非占位正文，已阻断输出");
            }
            // 被挡下来的通知不能只把正文换成占位、结论照发（PMX-P1-12）：可见性结论对整行生效，
            // 否则"看不到内容却看得到裁决"就成了第二条出口。
            if (!allowed && (route != null || outcome != null || decisionReason != null)) {
                throw new V2Exception(ErrorCode.CONTENT_VISIBILITY_DENIED, "被拒通知携带了裁决结论或路由，已阻断输出");
            }
        }

        /** 历史口径便捷构造（无 snippet/首图/结论）：供既有调用与测试逐步迁移。 */
        public NotificationView(PublicId notificationId, Notification.NotificationAction action,
                                boolean allowed, ErrorCode denial, String body, PublicId exposedActorId,
                                PublicId contentId, Notification.NotificationTargetType targetType,
                                PublicId targetId, boolean read, java.time.Instant createdAt,
                                java.time.Instant readAt) {
            this(notificationId, action, allowed, denial, body, exposedActorId, contentId, targetType,
                    targetId, read, createdAt, readAt, null, null, null, null, null);
        }

        public boolean unread() {
            return !read;
        }
    }

    // ------------------------------------------------------------------ 写入

    public Receipt issue(Issuance issuance) {
        if (issuance.recipientId().equals(issuance.actorId())) {
            // 自己的动作不通知自己：既省一次扇出，也避免"自己点赞自己也收到"的口径混乱。
            return new Receipt(Receipt.Outcome.SELF_SKIPPED, null, "收件人即操作者");
        }
        // 退订检查（论坛 B9）：收件人按类型退订后不落站内行、不推渠道。
        if (muteQuery.isMuted(issuance.tenantId(), issuance.recipientId(), issuance.action())) {
            return new Receipt(Receipt.Outcome.SELF_SKIPPED, null, "收件人已退订该类通知");
        }
        Notification candidate = Notification.of(PublicId.random(), issuance.eventId(), issuance.recipientId(),
                issuance.actorId(), issuance.action(), issuance.targetType(), issuance.targetId(),
                issuance.contentId(), issuance.tenantId(), issuance.exposedActorId(), time.now(),
                issuance.dedupeToken(), issuance.actorAlias(), issuance.route());
        return notifications.insertIfNew(candidate)
                .map(inserted -> {
                    publishIssued(inserted);
                    // 仅"真正落库一条新通知"计 success；SELF_SKIPPED（自发/退订）与 REPLAY（幂等重放）
                    // 不是新通知事实，不计。type 取动作名（COMMENT/LIKE/FOLLOW/SYSTEM…）。
                    metrics.notificationSend(issuance.action().name(), "success");
                    return new Receipt(Receipt.Outcome.CREATED, inserted, null);
                })
                .orElseGet(() -> new Receipt(Receipt.Outcome.REPLAY,
                        notifications.findByEventId(issuance.eventId())
                                .orElseGet(() -> notifications.findByScope(candidate.scopedIdempotencyKey())
                                        .orElseThrow()),
                        "幂等重放"));
    }

    /** 批量扇出：每条收件人各自落事实，幂等键互不影响。 */
    public List<Receipt> issueAll(List<Issuance> issuances) {
        List<Receipt> receipts = new ArrayList<>(issuances.size());
        issuances.forEach(issuance -> receipts.add(issue(issuance)));
        return List.copyOf(receipts);
    }

    // ------------------------------------------------------------------ 读取（出口）

    public CursorPage<NotificationView> pageOf(ViewerAccess viewer, long tenantId, boolean unreadOnly, String cursor,
                                               int limit) {
        CursorPage<Notification> page = notifications.pageOf(viewer.actorId(), tenantId, unreadOnly, cursor,
                settings.get().clamp(limit, 100));
        return new CursorPage<>(visibleViews(renderAll(viewer, tenantId, page.items())),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 契约 {@code NotificationCategory} → 领域动作集合。
     *
     * <p>契约的 REACTION 是领域三个计数动作（赞/收藏/转发）的归档口径；
     * TRADE / VERIFICATION / REMINDER 属交易与身份上下文，社交事实表里没有对应动作——
     * 显式返回空集合而不是抛错：客户端按该类目拉取时得到空页，等相应上下文接入后自然有数据。
     */
    public static java.util.Set<Notification.NotificationAction> actionsOfCategory(String category) {
        if (category == null || category.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("通知类目不能为空");
        }
        return switch (category.toUpperCase(Locale.ROOT)) {
            case "COMMENT" -> java.util.Set.of(Notification.NotificationAction.COMMENT);
            case "REPLY" -> java.util.Set.of(Notification.NotificationAction.REPLY);
            case "REACTION" -> java.util.Set.of(Notification.NotificationAction.LIKE,
                    Notification.NotificationAction.COLLECT, Notification.NotificationAction.REPOST);
            case "FOLLOW" -> java.util.Set.of(Notification.NotificationAction.FOLLOW);
            case "DM" -> java.util.Set.of(Notification.NotificationAction.DIRECT_MESSAGE);
            case "SYSTEM" -> java.util.Set.of(Notification.NotificationAction.SYSTEM,
                    Notification.NotificationAction.REPORT, Notification.NotificationAction.MENTION);
            case "PARTY" -> java.util.Set.of(Notification.NotificationAction.PARTY_JOIN,
                    Notification.NotificationAction.PARTY_QUIT);
            case "TRADE", "VERIFICATION", "REMINDER" -> java.util.Set.of();
            default -> throw ErrorCode.VALIDATION_FAILED.of("未知通知类目: " + category);
        };
    }

    /**
     * 带类目过滤的列表（GET /api/v2/notifications?category=...）。
     *
     * <p>仓储分页键不含 action，过滤发生在渲染阶段：游标仍指向未过滤流的下一页，
     * 因此可能出现"本页为空但 hasMore=true"——客户端按契约继续翻页即可，
     * 比在内存里吞掉整段游标可靠（不会漏掉后面同类的通知）。
     */
    public CursorPage<NotificationView> pageOf(ViewerAccess viewer, long tenantId, boolean unreadOnly,
                                               String category, String cursor, int limit) {
        if (category == null || category.isBlank()) {
            return pageOf(viewer, tenantId, unreadOnly, cursor, limit);
        }
        java.util.Set<Notification.NotificationAction> actions = actionsOfCategory(category);
        CursorPage<Notification> page = notifications.pageOf(viewer.actorId(), tenantId, unreadOnly, cursor,
                settings.get().clamp(limit, 100));
        List<Notification> matched = page.items().stream()
                .filter(notification -> actions.contains(notification.action()))
                .toList();
        return new CursorPage<>(visibleViews(renderAll(viewer, tenantId, matched)), page.nextCursor(), page.hasMore());
    }

    public NotificationView viewFor(ViewerAccess viewer, PublicId notificationId) {
        return render(viewer, load(notificationId));
    }

    /**
     * 标记已读并返回读后视图（契约 {@code PUT /api/v2/notifications/{id}/read} 返回 200 + 通知）。
     *
     * <p>幂等语义：已读再标已读返回同一事实（{@code read=true}、首次 readAt），不产生新行。
     */
    public NotificationView markReadView(SocialCommandContext ctx, PublicId notificationId) {
        markRead(ctx, notificationId);
        return viewFor(ctx.viewerAccess(), notificationId);
    }

    /**
     * 通知正文渲染：涉及内容的通知必须先按<b>收件人</b>过一次内容访问判定。
     *
     * <p>判定被拒时返回占位文案，同时清空操作者标识——通知标题里带"某某评论了 TA"
     * 已经足够泄露"谁写了什么"。单条入口（详情/标已读/WS 投递）自己回读一次结论；
     * 列表走 {@link #renderAll} 的按页批量，两条路给同一个渲染结果。
     */
    public NotificationView render(ViewerAccess viewer, Notification notification) {
        return render(viewer, notification, outcomeOf(notification), referenceAccess.apply(viewer));
    }

    private NotificationView render(ViewerAccess viewer, Notification notification,
                                    ReportOutcomeQueryPort.Outcome outcome, java.util.function.Consumer<Notification> access) {
        if (notification.tenantId() != viewer.activeTenantId() || !notification.recipientId().equals(viewer.actorId())) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "只能查看自己的通知");
        }
        try {
            access.accept(notification);
        } catch (V2Exception denied) {
            if (denied.errorCode().httpStatus() != 403 && denied.errorCode().httpStatus() != 404) throw denied;
            if (outcome != null) {
                return new NotificationView(notification.notificationId(), notification.action(), true, null,
                        templateOf(notification, outcome), null, null, null, null, notification.read(),
                        notification.createdAt(), notification.readAt(), null, null, ReportApplicationService.REPORT_OUTCOME_ROUTE,
                        outcome.status(), reasonOf(outcome));
            }
            return masked(notification, denied.errorCode());
        }
        if (!notification.bodyBearing()) {
            return presented(notification, outcome);
        }
        AccessDecision decision = contentAccess.decideReadSafely(viewer, notification.contentId());
        if (!decision.allowed()) {
            return masked(notification, decision.errorCodeOrDefault());
        }
        ContentSummary summary = contentSummaries.summaryFor(viewer, notification.contentId());
        if (summary.gated() || summary.deleted()) {
            // 摘要端口自己也判定了一次无权：两条链路的结论必须一致，否则说明有一侧漏判。
            return masked(notification, ErrorCode.CONTENT_VISIBILITY_DENIED);
        }
        return new NotificationView(notification.notificationId(), notification.action(), true, null,
                templateOf(notification, outcome), notification.exposedActorId(), notification.contentId(),
                notification.targetType(), notification.targetId(), notification.read(),
                notification.createdAt(), notification.readAt(),
                snippetOf(summary.text()), summary.firstMediaId(), notification.route(),
                outcome == null ? null : outcome.status(), reasonOf(outcome));
    }

    /**
     * 可读通知的出栈形状（不涉及内容访问的类目：点赞/关注/私信/系统）。
     * 举报结论（{@code outcome}/{@code decisionReason}）只在回读得到终态裁决时出场，
     * 读不到就整对缺席——前端据此退回"没有结论"，不给一个编造出来的结论。
     */
    private NotificationView masked(Notification notification, ErrorCode denial) {
        return new NotificationView(notification.notificationId(), notification.action(), false, denial,
                AccessDecision.MASKED_EXCERPT, null, null, null, null, notification.read(),
                notification.createdAt(), notification.readAt());
    }

    private NotificationView presented(Notification notification, ReportOutcomeQueryPort.Outcome outcome) {
        return new NotificationView(notification.notificationId(), notification.action(), true, null,
                templateOf(notification, outcome), notification.exposedActorId(), null,
                notification.targetType(), notification.targetId(), notification.read(),
                notification.createdAt(), notification.readAt(), null, null, notification.route(),
                outcome == null ? null : outcome.status(), reasonOf(outcome));
    }

    // ------------------------------------------------------------------ 实时推送（WS 出口）

    /**
     * 推送给收件人：正文在离开本方法前重新过一次判定。
     *
     * <p>"连接建立时有权限"不等于"这条消息现在有权限"：策略变更、内容删除、作者掉认证
     * 都发生在连接之后，因此每次投递都必须现问现答。
     */
    public RealtimeDeliveryPort.Outcome pushToRecipient(ViewerAccess recipientViewer, PublicId notificationId) {
        Notification notification = load(notificationId);
        NotificationView view = render(recipientViewer, notification);
        RealtimeDeliveryPort.Receipt receipt = new RealtimeDeliveryPort.Receipt(recipientViewer.actorId(),
                notification.contentId(), notification.notificationId(), view.body(), notification.eventId());
        // 投递结果不再另发一条事件：OUTCOME 属于基础设施观测面，落成事件会让"通知已发"出现两个真源。
        return realtime.deliver(receipt).outcome();
    }

    public long unreadCount(ViewerAccess viewer, long tenantId) {
        if (viewer.anonymous()) {
            throw new V2Exception(ErrorCode.TENANT_CONTEXT_MISSING, "未登录不能查询未读数");
        }
        long count = notifications.unreadCount(viewer.actorId(), tenantId);
        return Math.max(0L, count - deniedDirectMessageCount(viewer, tenantId));
    }

    /**
     * 社交未读按类目聚合（P2-10）：一次 GROUP BY action，再按与 {@link #actionsOfCategory} 互逆的
     * 映射归档；六个社交类目恒在（未命中补 0），平台四类目由控制器合并。
     */
    public java.util.Map<String, Long> unreadCountsByCategory(ViewerAccess viewer, long tenantId) {
        java.util.Objects.requireNonNull(viewer, "viewer");
        if (viewer.anonymous() || viewer.activeTenantId() != tenantId) {
            throw new V2Exception(ErrorCode.TENANT_CONTEXT_MISSING, "未登录或学校上下文不匹配，不能查询通知未读数");
        }
        java.util.Map<String, Long> counts = new java.util.LinkedHashMap<>();
        for (String category : java.util.List.of("COMMENT", "REPLY", "REACTION", "FOLLOW", "DM", "SYSTEM")) {
            counts.put(category, 0L);
        }
        notifications.unreadCountsByAction(viewer.actorId(), tenantId)
                .forEach((action, count) -> counts.merge(categoryOfAction(action), count, Long::sum));
        counts.compute("DM", (key, count) -> Math.max(0L, (count == null ? 0L : count)
                - deniedDirectMessageCount(viewer, tenantId)));
        return counts;
    }

    private long deniedDirectMessageCount(ViewerAccess viewer, long tenantId) {
        ActionDecisionPort decisions = actionDecisions;
        if (decisions == null) return 0L;
        ActiveTenant actor = ActiveTenant.of(tenantId, viewer.actorId());
        var contributions = notifications.unreadDirectMessageTargets(viewer.actorId(), tenantId);
        long denied = contributions.stream()
                .filter(row -> !row.validParticipantScope())
                .mapToLong(com.feige.v2.social.port.IdempotentNotificationRepository.UnreadDirectMessageTarget::count)
                .sum();
        for (BusinessAction action : List.of(BusinessAction.DM_HISTORY_READ,
                BusinessAction.SECONDHAND_DM_HISTORY)) {
            List<ActionDecisionPort.Target> targets = contributions.stream()
                    .filter(row -> row.validParticipantScope())
                    .filter(row -> row.consultation() == (action == BusinessAction.SECONDHAND_DM_HISTORY))
                    .map(row -> new ActionDecisionPort.Target(row.conversationId(), row.peerId(), action))
                    .toList();
            var deniedTargets = decisions.deniedTargets(actor, targets).keySet();
            denied += contributions.stream()
                    .filter(com.feige.v2.social.port.IdempotentNotificationRepository.UnreadDirectMessageTarget::validParticipantScope)
                    .filter(row -> row.consultation() == (action == BusinessAction.SECONDHAND_DM_HISTORY))
                    .filter(row -> deniedTargets.contains(row.conversationId()))
                    .mapToLong(com.feige.v2.social.port.IdempotentNotificationRepository.UnreadDirectMessageTarget::count)
                    .sum();
        }
        return denied;
    }

    private static List<NotificationView> visibleViews(List<NotificationView> views) {
        return views.stream()
                .filter(view -> view.action() != Notification.NotificationAction.DIRECT_MESSAGE || view.allowed())
                .toList();
    }

    /** 动作 → 契约类目（与 {@link #actionsOfCategory} 同一张表的逆映射）。 */
    public static String categoryOfAction(Notification.NotificationAction action) {
        return switch (action) {
            case COMMENT -> "COMMENT";
            case REPLY -> "REPLY";
            case LIKE, COLLECT, REPOST -> "REACTION";
            case FOLLOW -> "FOLLOW";
            case DIRECT_MESSAGE -> "DM";
            case SYSTEM, REPORT, MENTION -> "SYSTEM";
            case PARTY_JOIN, PARTY_QUIT -> "PARTY";
        };
    }

    public void markRead(SocialCommandContext ctx, PublicId notificationId) {
        Notification notification = load(notificationId);
        if (!notification.recipientId().equals(ctx.actorId())) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "只能标记自己的通知");
        }
        notifications.markRead(notificationId, notification.markRead(time.now()));
    }

    void markDirectMessageReadThrough(SocialCommandContext ctx, PublicId conversation, PublicId anchor, java.time.Instant at) {
        notifications.markDirectMessageReadThrough(ctx.actorId(), ctx.tenantId(), conversation, anchor, at);
    }

    public int markBatchRead(SocialCommandContext ctx, List<PublicId> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > 100 || ids.stream().anyMatch(java.util.Objects::isNull)) {
            throw ErrorCode.VALIDATION_FAILED.of("请选择 1 至 100 条通知");
        }
        return notifications.markBatchRead(ctx.actorId(), ctx.tenantId(), ids.stream().distinct().toList(), time.now());
    }

    public int markAllRead(SocialCommandContext ctx, long tenantId) {
        return notifications.markAllRead(ctx.actorId(), tenantId, time.now());
    }

    public int markAllRead(SocialCommandContext ctx, long tenantId, String category) {
        ctx.tenant().requireSameTenant(tenantId);
        if (java.util.Set.of("TRADE", "VERIFICATION", "REMINDER").contains(category)) return 0;
        return notifications.markAllRead(ctx.actorId(), tenantId, time.now(), actionsOfCategory(category));
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 整页渲染：结论按页<b>批量</b>回读一次（PMX-P1-12）。逐条问会把一次通知列表读打成
     * 1 + N 次举报查询——一页里最多 100 行，那就是一页 100 次查询。
     */
    private List<NotificationView> renderAll(ViewerAccess viewer, long tenantId, List<Notification> items) {
        if (items.isEmpty()) return List.of();
        java.util.Map<PublicId, ReportOutcomeQueryPort.Outcome> outcomes = outcomesOfPage(tenantId, items);
        var access = referenceAccess.apply(viewer);
        List<NotificationView> views = new ArrayList<>(items.size());
        for (Notification notification : items) {
            views.add(render(viewer, notification, outcomeOf(notification, outcomes), access));
        }
        return List.copyOf(views);
    }

    private java.util.Map<PublicId, ReportOutcomeQueryPort.Outcome> outcomesOfPage(
            long tenantId, List<Notification> items) {
        List<PublicId> reportIds = new ArrayList<>();
        for (Notification item : items) {
            PublicId reportId = ReportOutcomeEvent.reportIdOf(item.eventId());
            if (reportId != null) {
                reportIds.add(reportId);
            }
        }
        return reportIds.isEmpty() ? java.util.Map.of() : reportOutcomes.outcomesOf(tenantId, reportIds);
    }

    private static ReportOutcomeQueryPort.Outcome outcomeOf(Notification notification,
                                                            java.util.Map<PublicId,
                                                                    ReportOutcomeQueryPort.Outcome> outcomes) {
        PublicId reportId = ReportOutcomeEvent.reportIdOf(notification.eventId());
        return reportId == null ? null : outcomes.get(reportId);
    }

    /** 单条读路径（详情 / 标已读 / WS 投递）：一行一次查询，与批量口径同一个端口。 */
    private ReportOutcomeQueryPort.Outcome outcomeOf(Notification notification) {
        PublicId reportId = ReportOutcomeEvent.reportIdOf(notification.eventId());
        if (reportId == null) {
            return null;
        }
        return reportOutcomes.outcomesOf(notification.tenantId(), List.of(reportId)).get(reportId);
    }

    private Notification load(PublicId notificationId) {
        return notifications.findById(notificationId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("通知不存在"));
    }

    /**
     * 标题 = 纯动作句（"某某 关注了你"），不再拼接正文摘要：正文摘要自 2026-10-08 批次起
     * 走 {@link NotificationView#snippet()} 单独下发（Threads 活动行"动作句 + 灰色预览"两段式，
     * 合一句会让标题与摘要重复展示同一段文本）。模板只使用动作词与公开别名。
     *
     * <p>举报结果通知是这条规矩的唯一例外（PMX-P1-12）：它的标题必须自己说清成立还是驳回——
     * 结论此前只在 {@code content_report} 行上，通知只写着「系统通知」，举报人收到的是"有事"
     * 而不是"什么事"。措辞只报裁决本身，不替被举报对象的处置结果打包票（成立未必解封/下架到人）。
     */
    private String templateOf(Notification notification, ReportOutcomeQueryPort.Outcome outcome) {
        // 匿名评论的标题昵称（D9，V139）：操作者确被脱敏且签发了 persona 昵称 → 用昵称
        // （"秋天的木 评论了你发布的内容"，与评论区口径一致）；其余动作保持「同学 + 前 8 位」历史口径。
        String actor = notification.exposedActorId() == null ? "系统"
                : (notification.actorMasked() && notification.actorAlias() != null
                        ? notification.actorAlias()
                        : "同学 " + notification.exposedActorId().value().substring(0, 8));
        return switch (notification.action()) {
            case COMMENT -> actor + " 评论了你发布的内容";
            case REPLY -> actor + " 回复了你的评论";
            case LIKE -> actor + " 赞了你的内容";
            case COLLECT -> actor + " 收藏了你的内容";
            case REPOST -> actor + " 转发了你的内容";
            case FOLLOW -> actor + " 关注了你";
            case REPORT -> "收到新的举报";
            case MENTION -> actor + " 提到了你";
            case PARTY_JOIN -> actor + " 报名了你的组局";
            case PARTY_QUIT -> actor + " 退出了你的组局";
            case DIRECT_MESSAGE -> actor + " 给你发来一条私信";
            case SYSTEM -> outcome == null ? "系统通知" : outcomeTitle(outcome.status());
        };
    }

    /** 举报结论标题：只认两个人看得懂的终态词汇，未裁决/折叠态不冒充结论（回退由调用方给）。 */
    private static String outcomeTitle(Report.Status status) {
        return switch (status) {
            case UPHELD -> "你的举报已核实成立";
            case REJECTED -> "你的举报未通过核实（已驳回）";
            case PENDING, FOLDED -> "系统通知";
        };
    }

    /** 裁决理由摘要：与 {@link #snippetOf} 同一码点截断口径（契约 decisionReason maxLength=120）。 */
    private static String reasonOf(ReportOutcomeQueryPort.Outcome outcome) {
        return outcome == null ? null : snippetOf(outcome.decisionReason());
    }

    /**
     * 摘要码点截断（契约 Notification.snippet maxLength=120）：119 + 省略号，与标题同一口径；
     * 空白正文不给 snippet（前端以缺席渲染"无预览"而不是渲染一条空行）。
     */
    private static String snippetOf(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.codePointCount(0, trimmed.length()) <= 120) {
            return trimmed;
        }
        return trimmed.codePoints().limit(119)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append) + "…";
    }

    /**
     * 事件信封的 {@code eventId} 是<b>这条通知事实自己的身份</b>，不是触发它的业务键。
     *
     * <p>两个键各自有各自的落点，混用会同时踩两颗坑：
     * <ul>
     *   <li>outbox 的 {@code id} 列由 {@code UuidBytes.toBytes(eventId)} 派生（BINARY(16) 主键），
     *       消费侧 Inbox 也以它去重——业务键（{@code dm:<msgId>}、{@code <id>:reply}、
     *       {@code follow:a:b}、{@code react:...}）不是 UUID，真实装配下直接
     *       {@code UUID string too large} → 私信/评论回复/关注/点赞通知整链 500。</li>
     *   <li>即便键是合法 UUID，"同一业务事件扇出给多个收件人"会让多行共用一个 eventId，
     *       第二行起撞 outbox 主键并被 {@code append} 的重复键分支静默吞掉——通知事实落了库、
     *       投递事件却永远不发。</li>
     * </ul>
     * 业务键继续存在 {@code notification.event_id} 列里做分组与重放查找（V13 注明该列是普通索引，
     * 唯一性由联合唯一键 {@code (recipient_id, dedupe_key)} 承担），它不进信封。
     */
    private void publishIssued(Notification notification) {
        events.publish(DomainEventEnvelope.of(EventKind.NOTIFICATION_ISSUED,
                notification.notificationId().value(),
                notification.notificationId().value(), notification.tenantId(), notification.createdAt(), null,
                new IssuedPayload(notification.recipientId().value(), notification.action().name(),
                        notification.targetId().value(), notification.contentId() == null ? null
                        : notification.contentId().value(), Notification.scopeOf(notification.recipientId(),
                        notification.actorMasked() ? notification.exposedActorId() : notification.actorId(),
                        notification.action(), notification.targetId(), notification.dedupeToken()),
                        notification.route())));
    }

    public record IssuedPayload(String recipientId, String action, String targetId, String contentId,
                                String scopedIdempotencyKey, String route) {
        public IssuedPayload(String recipientId, String action, String targetId, String contentId, String scopedIdempotencyKey) {
            this(recipientId, action, targetId, contentId, scopedIdempotencyKey, null);
        }
    }
}
