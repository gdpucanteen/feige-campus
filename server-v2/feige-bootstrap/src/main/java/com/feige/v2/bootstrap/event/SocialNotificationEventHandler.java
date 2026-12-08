package com.feige.v2.bootstrap.event;

import java.util.Objects;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationDelivery;

/**
 * {@code notification.issued}（feige.v2.notify.queue）→ 平台站内通知。
 *
 * <p>生产者是 social 上下文的 {@code NotificationApplicationService#issue}：社交动作
 * （评论/回复/点赞/收藏/转发/关注/提及/私信/系统）落社交通知事实后发一条 issued 事件，
 * 由本处理器把它接进平台侧 {@link NotificationApplicationService#notifyRecipient}，
 * 完成"站内事实 + 外部渠道编排"的 V2 半区（Task 9/10 交接里"有拓扑无处理器"的 8 条队列之一）。
 *
 * <p><b>收件人与操作者只用负载里的既有事实，不猜</b>：
 * <ul>
 *   <li>收件人 = {@code payload.recipientId}（生产者已定）；</li>
 *   <li>操作者从 {@code payload.scopedIdempotencyKey} 解析——它是 social
 *       {@code Notification.scopeOf} 的单点构造产物，格式为
 *       {@code recipientId:actorId:action:targetId}，或逐消息口径（论坛 P1-3，DM）在尾部
 *       再拼一段去重令牌 {@code ...:targetId:token}。前四段与本负载其余字段交叉校验，
 *       不一致即契约漂移（死信）。{@code system} 段按约定映射为 null 操作者；
 *       令牌段不参与事实对照，但必须透传给平台事实键——否则同会话第二条私信会在
 *       平台侧被判 DUPLICATE、不发 WS 推送（论坛审查 2026-10-01 P1-N1）。</li>
 * </ul>
 *
 * <p><b>两个如实的降级</b>（不是丢事实，是负载里本来就没有）：
 * <ul>
 *   <li>{@code targetType} 不在负载里：平台事实的 {@code target_type} 落 NULL
 *       （幂等键里以 {@code -} 占位），不自猜目标类型；</li>
 *   <li>{@code contentId} 不传给命令：通知正文策略判定要求"收件人的服务端访问快照"
 *       （{@code NotificationCommand#recipientViewer}），事件负载里没有这个事实、消费侧
 *       也没有解析它的端口；而本处理器的标题是<b>固定动作模板、不含任何内容文本</b>，
 *       正文按收件人权限在 social 读路径现解析——没有可泄露的文本，就没有必须做的判定。
 *       一旦未来模板要带内容摘录，必须先给消费侧接收件人快照端口，而不是直接拼。</li>
 * </ul>
 *
 * <p>幂等：Inbox（eventId）+ 通知事实唯一键（recipient + dedupeKey）双层兜底，重放安全。
 */
public final class SocialNotificationEventHandler {

    /** 通知类型（{@code notification.kind} 列）：社交动作类统一归 SOCIAL，供退订口径使用。 */
    public static final String KIND = "SOCIAL";

    /**
     * social {@code Notification.NotificationAction} 的镜像白名单。feige-platform 明令
     * 禁止 import social（见 {@code NotificationChannelGateway} 类注释），这里只镜像枚举名；
     * social 侧枚举是封闭集合，出现白名单之外的取值即契约漂移 → 死信。
     */
    private static final Set<String> KNOWN_ACTIONS = Set.of("COMMENT", "REPLY", "LIKE", "COLLECT", "REPOST",
            "FOLLOW", "REPORT", "MENTION", "DIRECT_MESSAGE", "SYSTEM",
            "PARTY_JOIN", "PARTY_QUIT");

    /**
     * 走微信订阅消息渠道的动作白名单（E1）：评论/回复/举报结果。
     * 微信订阅消息是"用户每点一次允许才能下发一条"的配额制，必须留给需要及时处理的通知，
     * 点赞/收藏/转发/关注/提及/私信不挤占配额。
     */
    private static final Set<String> WECHAT_ACTIONS = Set.of("COMMENT", "REPLY", "REPORT");

    private final NotificationApplicationService notifications;

    public SocialNotificationEventHandler(NotificationApplicationService notifications) {
        this.notifications = Objects.requireNonNull(notifications, "notifications");
    }

    public String handleNotificationIssued(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId recipientId = EventPayloads.requirePublicId(payload, "recipientId");
        String action = EventPayloads.requireText(payload, "action");
        PublicId targetId = EventPayloads.requirePublicId(payload, "targetId");
        String scopedKey = EventPayloads.requireText(payload, "scopedIdempotencyKey");
        if (!KNOWN_ACTIONS.contains(action)) {
            throw ErrorCode.VALIDATION_FAILED.of("notification.issued 携带未登记的动作: " + action);
        }
        ScopedKey scoped = scopedKeyOf(scopedKey, recipientId, action, targetId);
        if ("DIRECT_MESSAGE".equals(action)) {
            // 私信正文与到达由 DirectMessageApplicationService 按会话权限单独投递。
            // 再复制一条平台通知并异步 WS 广播，会在权限撤销后仍暴露“该会话有新消息”的活动事实。
            return "notification-issued:DM_DIRECT_DELIVERY";
        }

        // 微信订阅消息仅接"需要用户及时处理"的动作：评论/回复/举报结果。
        // 点赞/收藏/转发/关注/提及/私信不挤占订阅消息配额（微信订阅消息是一次性配额，
        // 用户每点一次"允许"才能下发一条，必须留给高价值通知）。
        String kind = kindOf(action);
        String route = routeOf(action, targetId, payload);
        java.util.Set<NotificationDelivery.Channel> channels =
                WECHAT_ACTIONS.contains(action)
                        ? java.util.Set.of(NotificationDelivery.Channel.WEBSOCKET,
                                NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                                NotificationDelivery.Channel.WECHAT_OFFICIAL)
                        : java.util.Set.of(NotificationDelivery.Channel.WEBSOCKET);
        NotificationApplicationService.NotificationOutcome outcome = notifications.notifyRecipient(
                new NotificationApplicationService.NotificationCommand(
                        EventPayloads.requireTenant(envelope), recipientId, scoped.actorId(), action, kind,
                        null, targetId, null, envelope.eventId(), titleOf(action), null, route,
                        null, null, channels, envelope.traceId(),
                        scoped.dedupeToken()));
        return "notification-issued:" + outcome.status()
                + (outcome.notificationId() == null ? "" : ":" + outcome.notificationId().value());
    }

    /**
     * 通知类型（配置表 lookup key）：评论/回复归 SOCIAL_COMMENT、举报结果归 SOCIAL_REPORT，
     * 其余社交动作归 SOCIAL（不发微信，只是站内事实）。与 notification_channel_config 的种子行对齐。
     */
    private static String kindOf(String action) {
        return switch (action) {
            case "COMMENT", "REPLY" -> "SOCIAL_COMMENT";
            case "REPORT" -> "SOCIAL_REPORT";
            default -> "SOCIAL";
        };
    }

    /** Reuse the producer's exact post/root/comment route. Legacy events can still identify their post. */
    private static String routeOf(String action, PublicId targetId, JsonNode payload) {
        if (action.equals("REPORT")) return "/v2/pages/reports/index";
        if (!Set.of("COMMENT", "REPLY", "MENTION").contains(action)) return null;
        String content = EventPayloads.optionalText(payload, "contentId");
        if (content == null) return "/v2/pages-trade/notifications/index";
        String post = "/v2/pages/content-detail/index?id=" + EventPayloads.parsePublicId(content, "contentId").value();
        String route = EventPayloads.optionalText(payload, "route");
        String prefix = post + "&rootCommentId=";
        String suffix = "&commentId=" + targetId.value();
        if (route != null && route.startsWith(prefix) && route.endsWith(suffix)
                && route.length() == prefix.length() + 36 + suffix.length()) {
            String root = route.substring(prefix.length(), prefix.length() + 36);
            return prefix + EventPayloads.parsePublicId(root, "rootCommentId").value() + suffix;
        }
        return post;
    }

    /** 解析产物：操作者 + 可选去重令牌（逐消息口径，仅 DM 携带）。 */
    private record ScopedKey(PublicId actorId, String dedupeToken) {
    }

    /**
     * 从幂等键解析操作者与去重令牌。键格式是 {@code Notification.scopeOf} 的固定产物
     * {@code recipientId:actorId:action:targetId}，或逐消息口径在尾部再拼一段令牌
     * （UUID 与动作词都不含冒号，可安全分割）。前四段与负载逐段对不上即生产者/消费者
     * 契约漂移：宁可死信让人看，不可错认操作者（错认会让幂等键把不同人的通知合并，
     * 那是丢事实）。
     */
    private static ScopedKey scopedKeyOf(String scopedKey, PublicId recipientId, String action,
                                         PublicId targetId) {
        String[] segments = scopedKey.split(":", -1);
        if ((segments.length != 4 && segments.length != 5)
                || (segments.length == 5 && segments[4].isBlank())
                || !segments[0].equals(recipientId.value())
                || !segments[2].equals(action)
                || !segments[3].equals(targetId.value())) {
            throw ErrorCode.VALIDATION_FAILED
                    .of("notification.issued 幂等键与负载事实不一致: " + scopedKey);
        }
        PublicId actor = "system".equals(segments[1]) ? null
                : EventPayloads.parsePublicId(segments[1], "scopedIdempotencyKey");
        return new ScopedKey(actor, segments.length == 5 ? segments[4] : null);
    }

    /**
     * 标题 = 固定动作模板。与 social 侧模板同一套动作词，但<b>不内嵌操作者标识</b>：
     * 负载里只有真实 actorId（匿名场景的对外别名 {@code exposedActorId} 不在负载里），
     * 把真实 ID 拼进标题等于把"谁在看"和"谁做的"绑死，绕过匿名披露规则。
     */
    private static String titleOf(String action) {
        return switch (action) {
            case "COMMENT" -> "你的内容收到了新评论";
            case "REPLY" -> "你的评论收到了新回复";
            case "LIKE" -> "你的内容收到了新的赞";
            case "COLLECT" -> "你的内容被收藏了";
            case "REPOST" -> "你的内容被转发了";
            case "FOLLOW" -> "有同学关注了你";
            case "REPORT" -> "收到新的举报";
            case "MENTION" -> "有同学在内容中提到了你";
            case "DIRECT_MESSAGE" -> "你收到一条新的私信";
            case "SYSTEM" -> "系统通知";
            // 组局（并行批次 V145 content_party_close）：报名/退出通知走站内信面
            case "PARTY_JOIN" -> "有同学加入了你的组局";
            case "PARTY_QUIT" -> "有同学退出了你的组局";
            default -> throw new IllegalStateException("动作已过白名单校验，不应到达此处: " + action);
        };
    }
}
