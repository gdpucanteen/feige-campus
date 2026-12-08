package com.feige.v2.web.rest.messaging;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.notification.NotificationFact;
import com.feige.v2.platform.notification.PlatformNotificationInboxService;
import com.feige.v2.social.application.NotificationApplicationService;
import com.feige.v2.social.application.NotificationApplicationService.NotificationView;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.Notification.NotificationAction;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 通知信托付面（契约 {@code GET /api/v2/notifications} 与 {@code PUT /api/v2/notifications/{}/read}）。
 *
 * <h2>出口只做投影，不做判定</h2>
 * {@link NotificationView#body()} 已经是通知域按<b>收件人</b>重算过内容访问判定之后的结果：
 * 无权时它是占位文案、{@link NotificationView#exposedActorId()} 同时被清空。这里若再按
 * {@link NotificationView#allowed()} 二次改写正文，就会多出一个"第二出口"——两条链路的结论一旦
 * 分叉，谁被看到什么就说不清了。所以正文与操作者标识一律原样搬运。
 *
 * <h2>字段缺席的原因（逐项登记）</h2>
 * 契约 {@code Notification} 的 {@code eventId}、{@code body} 在领域视图里没有对应事实：
 * 领域渲染的是<b>一句</b>完整展示文案，契约却分 {@code title}/{@code body} 两段——文案落到
 * 必填的 {@code title} 上，{@code body} 缺席；摘要端口明确禁止二次截断，所以也不做"截 120 字"的粉饰
 * （长度口径差异见交付报告）。{@code targetType}/{@code targetId}/{@code contentId} 自论坛 P1-4/5
 * 修复起投影（见 {@link Notification} 记录注释），{@code eventId} 仍缺席。
 *
 * <h2>幂等头</h2>
 * GET 的 {@code category} 按契约的枚举取值集合以字符串收下，交给领域解释（未知类目 → 400
 * {@code VALIDATION_FAILED}）：绑定成枚举会让类型不匹配绕过 {@code RestErrorHandler} 变成 500。
 * 读取用现造的每请求幂等键（{@code pageOf} 走 {@code ViewerAccess}，本就不需要键，只有
 * {@code markReadView} 需要的 {@link SocialCommandContext} 才在结构上要求它）；
 * PUT 契约声明头必填，缺失即 400。
 */
@RestController
@RequestMapping("/api/v2/notifications")
public class V2NotificationController {

    /** 每条通知最多带 5 个操作者展示信息（前端堆叠 3 个 + "+N"计数）。 */
    private static final int MAX_ACTORS_PER_ITEM = 5;
    /** 每页去重后最多查 30 个不同操作者（上限防作者查询随页深放大）。 */
    private static final int MAX_ACTOR_LOOKUPS_PER_PAGE = 30;

    private final NotificationApplicationService notifications;
    private final com.feige.v2.content.port.AuthorQueryPort authors;
    private final StudentVerificationApplicationService profiles;
    private final com.feige.v2.social.application.FollowApplicationService follows;
    private final PlatformNotificationInboxService inbox;

    public V2NotificationController(NotificationApplicationService notifications,
                                    com.feige.v2.content.port.AuthorQueryPort authors,
                                    StudentVerificationApplicationService profiles,
                                    com.feige.v2.social.application.FollowApplicationService follows,
                                    PlatformNotificationInboxService inbox) {
        this.notifications = notifications;
        this.authors = authors;
        this.profiles = profiles;
        this.follows = follows;
        this.inbox = inbox;
    }

    @GetMapping("/unread-counts")
    public NotificationUnreadCounts unreadCounts(HttpServletRequest request) {
        SocialCommandContext ctx = readContext(request);
        ActiveTenant actor = ctx.tenant();
        java.util.Map<String, Long> counts = new java.util.LinkedHashMap<>(
                notifications.unreadCountsByCategory(ctx.viewerAccess(), actor.tenantId()));
        inbox.unreadCounts(actor.actorId(), actor.tenantId())
                .forEach((category, count) -> counts.merge(category, count, Long::sum));
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        return new NotificationUnreadCounts(counts, total);
    }

    @GetMapping
    public NotificationListResponse list(@RequestParam(required = false) String cursor,
                                         @RequestParam(defaultValue = "20") int limit,
                                         @RequestParam(defaultValue = "false") boolean unreadOnly,
                                         @RequestParam(required = false) String category,
                                         HttpServletRequest request) {
        SocialCommandContext ctx = readContext(request);
        ViewerAccess viewer = ctx.viewerAccess();
        CursorPage<NotificationView> page = notifications.pageOf(viewer, ctx.tenantId(), unreadOnly, category, cursor,
                limit);
        List<Notification> items = page.items().stream().map(V2NotificationController::toWire).toList();
        List<Notification> merged = mergeReactionActorIds(items);
        return new NotificationListResponse(enrichActors(viewer, merged),
                page.nextCursor(), page.hasMore(), notifications.unreadCount(viewer, ctx.tenantId()));
    }

    /**
     * 同目标 REACTION 相邻行合并 actorIds（论坛 B9 聚合读取， Threads "A、B 等 N 人"同型）：
     * 每行仍是独立事实（行内审计/分页不动），仅在出口把同一目标的连续 REACTION 行合成一条，
     * actorIds 汇聚各行的操作者；FE 按 actorIds.size()>1 渲染"等 N 人"。非 REACTION 行不参与合并。
     */
    private static List<Notification> mergeReactionActorIds(List<Notification> items) {
        List<Notification> merged = new java.util.ArrayList<>(items.size());
        java.util.Map<String, Notification> openReactionByTarget = new java.util.LinkedHashMap<>();
        for (Notification item : items) {
            if (item.category() != NotificationCategory.REACTION || item.targetId() == null) {
                flushOpenReaction(openReactionByTarget, merged);
                merged.add(item);
                continue;
            }
            String key = item.targetType() + "|" + item.targetId() + "|" + item.contentId() + "|" + item.category()
                    + "|" + (item.actorIds() == null);
            Notification open = openReactionByTarget.get(key);
            if (open == null) {
                openReactionByTarget.put(key, item);
                continue;
            }
            // 同目标已有打开的 REACTION 行：合并 actorIds，标题取首行
            java.util.LinkedHashSet<String> actorIds = new java.util.LinkedHashSet<>(
                    open.actorIds() == null ? List.of() : open.actorIds());
            if (item.actorIds() != null) {
                actorIds.addAll(item.actorIds());
            }
            openReactionByTarget.put(key, new Notification(open.id(), open.category(),
                    open.title(), List.copyOf(actorIds), open.targetType(), open.targetId(),
                    open.contentId(), open.snippet(), open.mediaId(), open.read() && item.read(), open.createdAt(), null,
                    open.route(), open.outcome(), open.decisionReason(),
                    java.util.stream.Stream.concat(open.memberIds().stream(), item.memberIds().stream()).toList(),
                    open.unreadMemberCount() + item.unreadMemberCount()));
        }
        flushOpenReaction(openReactionByTarget, merged);
        return List.copyOf(merged);
    }

    private static void flushOpenReaction(java.util.Map<String, Notification> open,
                                          java.util.List<Notification> merged) {
        merged.addAll(open.values());
        open.clear();
    }

    public record NotificationReadBatchRequest(List<String> notificationIds) { }

    @PutMapping("/read-batch")
    public NotificationReadAllReceipt markNotificationBatchRead(
            @RequestBody NotificationReadBatchRequest body, HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        if (body.notificationIds() == null || body.notificationIds().isEmpty() || body.notificationIds().size() > 100) {
            throw ErrorCode.VALIDATION_FAILED.of("请选择 1 至 100 条通知");
        }
        return new NotificationReadAllReceipt(notifications.markBatchRead(ctx,
                body.notificationIds().stream().map(V2NotificationController::parseId).toList()));
    }

    @PutMapping("/{id}/read")
    public Notification markRead(@PathVariable String id, HttpServletRequest request) {
        PublicId notificationId = parseId(id);
        return toWire(notifications.markReadView(commandContext(request), notificationId));
    }

    /**
     * 全部已读（契约 {@code markAllNotificationsRead}）：本校当前账号一次性置读。
     * 领域按消息行幂等（已读保持已读），无未读时 markedCount=0，重放安全。
     */
    @PutMapping("/read-all")
    public NotificationReadAllReceipt markAllRead(@RequestParam(required = false) String category, HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        int marked = category == null ? notifications.markAllRead(ctx, ctx.tenantId())
                : notifications.markAllRead(ctx, ctx.tenantId(), requireCategory(category));
        return new NotificationReadAllReceipt(marked);
    }

    /** 契约 {@code NotificationListResponse}：分页三元组 + 未读总数。 */
    public record NotificationListResponse(List<Notification> items, String nextCursor, boolean hasMore,
                                           Long unreadCount) {
    }

    /** 契约 {@code NotificationUnreadCounts}：category → 未读数（九个类目恒在，未命中为 0）。 */
    public record NotificationUnreadCounts(java.util.Map<String, Long> counts, long total) {
    }

    /**
     * 契约 {@code Notification}（投影领域视图确实持有的事实）。
     *
     * <p>{@code targetType/targetId} 回答"点这条通知去哪"：评论类通知的 targetId 是触发通知的
     * 那条评论（幂等键按互动事实发，论坛 P1-4/5），{@code contentId} 才是承载内容的帖子——
     * 客户端跳内容详情用 {@code contentId}、锚到具体楼层用 {@code targetId}，两者职责不同，
     * 不做改名合并。{@code snippet}/{@code mediaId} 是承载内容的正文摘要与首图（Threads 活动
     * 行"动作句 + 灰色预览 + 缩略图"三件套），标题自 2026-10-08 批次起只承载动作句。
     *
     * <p>{@code outcome}/{@code decisionReason} 是举报裁决结论与理由摘要（PMX-P1-12）：领域按
     * 通知自己的事件键回读举报行得到，交付面只搬运、不判定；平台通知（{@code NotificationFact}）
     * 没有这个事实源，两格恒缺席。
     */
    public record Notification(String id, NotificationCategory category, String title, List<String> actorIds,
                               String targetType, String targetId, String contentId, String snippet,
                               String mediaId, boolean read, Instant createdAt, List<NotificationActor> actors,
                               String route, String outcome, String decisionReason, List<String> memberIds, int unreadMemberCount) {
    }

    /** 契约 {@code NotificationActor}：公开展示别名（匿名内容为稳定别名），不含真实身份。 */
    public record NotificationActor(String actorId, String handle, Boolean following) {
    }

    /** 契约 {@code NotificationCategory} 的取值域。 */
    private static String requireCategory(String category) {
        try {
            return NotificationCategory.valueOf(category).name();
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("未知通知类目");
        }
    }

    public enum NotificationCategory {
        COMMENT, REPLY, REACTION, FOLLOW, DM, SYSTEM, TRADE, VERIFICATION, REMINDER, PARTY
    }

    /** 契约 {@code NotificationReadAllReceipt}。 */
    public record NotificationReadAllReceipt(long markedCount) {
    }

    /**
     * 平台通知收件箱（契约 {@code listPlatformNotifications}）：交易/跑腿/审核/运营。
     *
     * <p>社交通知仍走 {@code GET /notifications} 的策略渲染链；本端点只取平台事实，
     * 返回已落库的标题/正文/route。分类是读取时派生，不新增存储列。
     */
    @GetMapping("/platform")
    public NotificationListResponse listPlatform(@RequestParam(required = false) String cursor,
                                                 @RequestParam(defaultValue = "20") int limit,
                                                 @RequestParam(defaultValue = "false") boolean unreadOnly,
                                                 @RequestParam(required = false) String category,
                                                 HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        if (category != null && !category.isBlank() && !PlatformNotificationInboxService.isPlatformCategory(category)) {
            throw ErrorCode.VALIDATION_FAILED.of("平台通知分类必须是 TRADE/SYSTEM/VERIFICATION/REMINDER");
        }
        CursorPage<NotificationFact> page = inbox.page(actor.actorId(), actor.tenantId(), category,
                unreadOnly, cursor, limit);
        return new NotificationListResponse(page.items().stream().map(V2NotificationController::toWire).toList(),
                page.nextCursor(), page.hasMore(), inbox.unreadCount(actor.actorId(), actor.tenantId()));
    }

    /** 平台通知单条置读；只允许操作本人的行（404 不区分不存在/不属于本人）。 */
    @PutMapping("/platform/{id}/read")
    public Notification markPlatformRead(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request, "标记平台通知已读");
        NotificationFact fact = inbox.markRead(parseId(id), actor.actorId(), actor.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("平台通知不存在"));
        return toWire(fact);
    }

    /** 平台通知全部置读；返回实际生效行数（幂等重放为 0）。 */
    @PutMapping("/platform/read-all")
    public NotificationReadAllReceipt markAllPlatformRead(@RequestParam(required = false) String category, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request, "标记平台通知全部已读");
        return new NotificationReadAllReceipt(category == null ? inbox.markAllRead(actor.actorId(), actor.tenantId())
                : inbox.markAllRead(actor.actorId(), actor.tenantId(), requireCategory(category)));
    }

    private static void requireIdempotencyKey(HttpServletRequest request, String action) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of(action + "必须携带 Idempotency-Key 头");
        }
    }

    private static Notification toWire(NotificationFact fact) {
        return new Notification(fact.id().value(),
                NotificationCategory.valueOf(PlatformNotificationInboxService.categoryOf(fact.kind())),
                fact.title() == null ? fact.kind() : fact.title(), null,
                platformTargetType(fact.kind(), fact.targetType()),
                fact.targetId() == null ? null : fact.targetId().value(), null,
                fact.body(), null, fact.readAt() != null, fact.createdAt(), null,
                platformRoute(fact.kind(), fact.targetType(), fact.route()),
                // 举报结论两格只属于社交侧的举报结果通知：平台事实没有这个真源，恒缺席而不是给一个空串。
                null, null, List.of(fact.id().value()), fact.readAt() == null ? 1 : 0);
    }

    /** CommerceNotifier 的存储目标仅区分 order/listing；API 按受控模板命名空间恢复订单领域。 */
    private static String platformTargetType(String kind, String targetType) {
        if (!"order".equals(targetType) || kind == null) {
            return targetType;
        }
        if (kind.startsWith("errand.")) {
            return "ERRAND_ORDER";
        }
        if (kind.startsWith("secondhand.")) {
            return "SECONDHAND_ORDER";
        }
        return targetType;
    }

    /** CommerceNotifier 不存角色；已知卖家事件补充路由，避免二手通知统一落到买家订单列表。 */
    private static String platformRoute(String kind, String targetType, String route) {
        if (route != null && !route.isBlank()) {
            return route;
        }
        if (!"order".equals(targetType) || kind == null) {
            return route;
        }
        return switch (kind) {
            case "secondhand.order.created", "secondhand.order.paid", "secondhand.refund.requested",
                    "secondhand.refund.withdrawn", "secondhand.refund.failed", "secondhand.escrow.failed",
                    "secondhand.escrow.released", "secondhand.order.closed" ->
                    "/v2/pages-trade/secondhand-order/index?tab=SELLER";
            default -> route;
        };
    }

    // ------------------------------------------------------------------ 私有

    private static Notification toWire(NotificationView view) {
        return new Notification(view.notificationId().value(), categoryOf(view.action()), view.body(),
                view.exposedActorId() == null ? null : List.of(view.exposedActorId().value()),
                view.targetType() == null ? null : view.targetType().name(),
                view.targetId() == null ? null : view.targetId().value(),
                view.contentId() == null ? null : view.contentId().value(),
                view.snippet(), view.mediaId() == null ? null : view.mediaId().value(),
                view.read(), view.createdAt(), null, view.route(),
                view.outcome() == null ? null : view.outcome().name(), view.decisionReason(),
                List.of(view.notificationId().value()), view.read() ? 0 : 1);
    }

    /**
     * 操作者展示信息（头像堆叠）：对合并后的 actorIds 去重查公开作者别名，
     * 每条只带前 {@link #MAX_ACTORS_PER_ITEM} 个、每页最多查 {@link #MAX_ACTOR_LOOKUPS_PER_PAGE} 个
     * 不同操作者。只补展示别名、不改写任何可见性结论——被域内清空 actorIds 的行没有可查的操作者，
     * actors 整键缺席；查询不到作者的 actor 同样缺席，前端以 actorIds.length 兜底计数。
     * 关注态（{@code following}）用一次 IN 查询批量判定，供关注类通知的行内按钮初始态。
     */
    private List<Notification> enrichActors(ViewerAccess viewer, List<Notification> items) {
        java.util.LinkedHashSet<String> distinct = new java.util.LinkedHashSet<>();
        for (Notification item : items) {
            if (item.actorIds() == null) continue;
            for (String actorId : item.actorIds()) {
                if (distinct.size() >= MAX_ACTOR_LOOKUPS_PER_PAGE) break;
                distinct.add(actorId);
            }
            if (distinct.size() >= MAX_ACTOR_LOOKUPS_PER_PAGE) break;
        }
        if (distinct.isEmpty()) {
            return items;
        }
        java.util.Map<String, com.feige.v2.contracts.identity.AuthorSnapshot> known = new java.util.HashMap<>();
        for (String actorId : distinct) {
            if (!PublicId.isValid(actorId)) continue;
            authors.findAuthor(PublicId.parse(actorId))
                    .ifPresent(snapshot -> known.put(actorId, snapshot));
        }
        if (known.isEmpty()) {
            return items;
        }
        java.util.Set<String> followedActorIds = new java.util.HashSet<>();
        try {
            List<com.feige.v2.kernel.id.PublicId> candidates = known.keySet().stream()
                    .map(PublicId::parse).toList();
            for (com.feige.v2.kernel.id.PublicId id : follows.followingAmong(viewer, candidates)) {
                followedActorIds.add(id.value());
            }
        } catch (RuntimeException ex) {
            // 关注态是增强信息：查询失败按"全未关注"渲染，绝不让列表读整页失败。
        }
        List<Notification> enriched = new java.util.ArrayList<>(items.size());
        for (Notification item : items) {
            enriched.add(withActors(item, known, followedActorIds));
        }
        return List.copyOf(enriched);
    }

    private static Notification withActors(Notification item,
                                           java.util.Map<String, com.feige.v2.contracts.identity.AuthorSnapshot> known,
                                           java.util.Set<String> followedActorIds) {
        if (item.actorIds() == null || item.actorIds().isEmpty()) {
            return item;
        }
        List<NotificationActor> actors = item.actorIds().stream()
                .limit(MAX_ACTORS_PER_ITEM)
                .map(known::get)
                .filter(java.util.Objects::nonNull)
                .map(snapshot -> new NotificationActor(snapshot.authorId().value(), snapshot.handle(),
                        followedActorIds.contains(snapshot.authorId().value())))
                .toList();
        if (actors.isEmpty()) {
            return item;
        }
        return new Notification(item.id(), item.category(), item.title(), item.actorIds(),
                item.targetType(), item.targetId(), item.contentId(), item.snippet(), item.mediaId(),
                item.read(), item.createdAt(), actors, item.route(), item.outcome(), item.decisionReason(),
                item.memberIds(), item.unreadMemberCount());
    }

    /**
     * 领域动作 → 契约类目，是 {@code NotificationApplicationService#actionsOfCategory} 的反向口径
     * （REACTION 是赞/收藏/转发三个计数动作的归档类目）。
     *
     * <p>REPORT 与 MENTION 属于系统类通知：契约没有单独类目，统一归入 SYSTEM，
     * 保证已落库的通知不会因为历史动作值导致整个列表返回 503。
     */
    private static NotificationCategory categoryOf(NotificationAction action) {
        return switch (action) {
            case COMMENT -> NotificationCategory.COMMENT;
            case REPLY -> NotificationCategory.REPLY;
            case LIKE, COLLECT, REPOST -> NotificationCategory.REACTION;
            case FOLLOW -> NotificationCategory.FOLLOW;
            case DIRECT_MESSAGE -> NotificationCategory.DM;
            case SYSTEM -> NotificationCategory.SYSTEM;
            case REPORT, MENTION -> NotificationCategory.SYSTEM;
            case PARTY_JOIN, PARTY_QUIT -> NotificationCategory.PARTY;
        };
    }

    private SocialCommandContext commandContext(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("标记通知已读必须携带 Idempotency-Key 头");
        }
        return context(request, key);
    }

    private SocialCommandContext readContext(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        return context(request, key == null ? IdempotencyKey.of(PublicId.random().value()) : key);
    }

    private SocialCommandContext context(HttpServletRequest request, IdempotencyKey key) {
        ActiveTenant tenant = V2Requests.tenant(request);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(tenant.actorId(), tenant.tenantId());
        return new SocialCommandContext(tenant, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }

    /** 与私信侧同口径：非法 ID 与不存在无法区分，按契约声明的 404 收口。 */
    private static PublicId parseId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("通知不存在");
        }
        return PublicId.parse(raw);
    }
}
