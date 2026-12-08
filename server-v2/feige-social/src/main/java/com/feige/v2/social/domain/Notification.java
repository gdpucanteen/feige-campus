package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 通知事实。
 *
 * <p>幂等键 = 收件人 + 操作者 + 动作 + 目标（缺一不可）：
 * <ul>
 *   <li>少 actorId：两个人点赞同一条内容会被合并成一条，第二个人"没被通知"；</li>
 *   <li>少 targetId：同一人对同一条内容的点赞与收藏会被合并；</li>
 *   <li>少 recipientId：扇出时只有一个收件人能收到。</li>
 * </ul>
 *
 * <p>通知<b>不存正文</b>：{@code templateArgs} 只允许出现动作词与公开别名，
 * 正文在展示时按收件人权限重新解析（见 {@code NotificationApplicationService#renderBody}）。
 */
    public record Notification(
            PublicId notificationId,
            String eventId,
            String scopedIdempotencyKey,
            PublicId recipientId,
            PublicId actorId,
            NotificationAction action,
            NotificationTargetType targetType,
            PublicId targetId,
            PublicId contentId,
            long tenantId,
            Instant createdAt,
            Instant readAt,
            PublicId exposedActorId,
            boolean read,
            /** 消息维度去重令牌（论坛 P1-3）：DM 传消息 ID；其余动作为 null（键与历史口径完全一致）。 */
            String dedupeToken,
            /**
             * 匿名操作者展示昵称（D9，V139）：评论链对匿名评论传入 persona 昵称，标题渲染
             * 「{昵称} 评论了你…」替代「同学 xxxxxxxx」；仅当操作者确被脱敏（exposedActorId
             * ≠ actorId）且本字段非空时采用，其余动作恒 null（历史口径不变）。
             */
            String actorAlias,
            /**
             * 客户端落地路由（PMX-P1-12，列 {@code notification.route} 由 V111 建）：站内信与微信渠道
             * 共用的小程序页面路径。社交侧此前一律不落（前端按 targetType 猜），举报结果通知开始带
             * "去看结论"的落点——路由是导航事实而不是治理文本，所以随写侧落库、读侧原样回给客户端。
             */
            String route) {

    public enum NotificationAction {
        COMMENT, REPLY, LIKE, COLLECT, REPOST, FOLLOW, REPORT, MENTION, DIRECT_MESSAGE, SYSTEM,
        /** 组局动作通知（组局生命周期 P0-8，2026-11-06）：收件人=组织者，targetType=CONTENT。 */
        PARTY_JOIN, PARTY_QUIT
    }

    public enum NotificationTargetType {
        CONTENT, COMMENT, USER, CONVERSATION, DIRECT_MESSAGE,
        /** 二手商品（V65 收藏已带 LISTING 目标；举报结果通知补位，W2-I-P2-005 收口） */
        LISTING
    }

    public Notification {
        Objects.requireNonNull(notificationId, "notificationId");
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(targetType, "targetType");
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(createdAt, "createdAt");
        if (eventId == null || eventId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("通知必须携带稳定 eventId（Inbox 唯一键）");
        }
        if (action != NotificationAction.SYSTEM && actorId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("社交动作通知必须有操作者，否则无法生成不可合并的幂等键");
        }
        if (!scopedIdempotencyKey.equals(scopeOf(recipientId, actorId, action, targetId, dedupeToken))) {
            throw ErrorCode.VALIDATION_FAILED.of("通知幂等键与收件人/操作者/动作/目标(消息维度)不一致");
        }
        if (action == NotificationAction.COMMENT || action == NotificationAction.REPLY) {
            if (contentId == null) {
                throw ErrorCode.VALIDATION_FAILED.of("评论类通知必须能追溯到内容，才能按内容策略脱敏");
            }
        }
    }

    /** 幂等键的唯一生成处：任何调用方都不允许自己拼，避免"少拼一段"导致的错误合并。 */
    public static String scopeOf(PublicId recipientId, PublicId actorId, NotificationAction action,
                                 PublicId targetId) {
        return scopeOf(recipientId, actorId, action, targetId, null);
    }

    /**
     * 带消息维度的幂等键（论坛 P1-3，PM 拍板逐消息口径）：token 非空时键再拼一段
     * {@code ":token"}——DM 通知传消息 ID，targetId 仍是会话 ID（导航不变），
     * 同会话每条消息各自成键，不再被会话级去重吞掉。
     */
    public static String scopeOf(PublicId recipientId, PublicId actorId, NotificationAction action,
                                 PublicId targetId, String dedupeToken) {
        String base = recipientId.value() + ":" + (actorId == null ? "system" : actorId.value()) + ":" + action
                + ":" + targetId.value();
        return dedupeToken == null ? base : base + ":" + dedupeToken;
    }

    public static Notification of(PublicId notificationId, String eventId, PublicId recipientId, PublicId actorId,
                                  NotificationAction action, NotificationTargetType targetType, PublicId targetId,
                                  PublicId contentId, long tenantId, PublicId exposedActorId, Instant createdAt) {
        return of(notificationId, eventId, recipientId, actorId, action, targetType, targetId, contentId,
                tenantId, exposedActorId, createdAt, null);
    }

    /** 带消息维度的工厂：dedupeToken 非空时幂等键按 (target, token) 发，导航语义仍由 targetId 承担。 */
    public static Notification of(PublicId notificationId, String eventId, PublicId recipientId, PublicId actorId,
                                  NotificationAction action, NotificationTargetType targetType, PublicId targetId,
                                  PublicId contentId, long tenantId, PublicId exposedActorId, Instant createdAt,
                                  String dedupeToken) {
        return of(notificationId, eventId, recipientId, actorId, action, targetType, targetId, contentId,
                tenantId, exposedActorId, createdAt, dedupeToken, null);
    }

    /**
     * 带匿名操作者昵称的工厂（D9，V139）：仅评论链对匿名评论传 {@code actorAlias}，
     * 其余动作传 null（历史口径不变）。幂等键与昵称无关——同一事实换昵称不产生第二条通知。
     */
    public static Notification of(PublicId notificationId, String eventId, PublicId recipientId, PublicId actorId,
                                  NotificationAction action, NotificationTargetType targetType, PublicId targetId,
                                  PublicId contentId, long tenantId, PublicId exposedActorId, Instant createdAt,
                                  String dedupeToken, String actorAlias) {
        return of(notificationId, eventId, recipientId, actorId, action, targetType, targetId, contentId, tenantId,
                exposedActorId, createdAt, dedupeToken, actorAlias, null);
    }

    /**
     * 带落地路由的工厂（PMX-P1-12）：举报结果通知把"去看结论"的页面路径随事实一起落库。
     * 路由与幂等键无关——同一事实换路由不产生第二条通知。
     */
    public static Notification of(PublicId notificationId, String eventId, PublicId recipientId, PublicId actorId,
                                  NotificationAction action, NotificationTargetType targetType, PublicId targetId,
                                  PublicId contentId, long tenantId, PublicId exposedActorId, Instant createdAt,
                                  String dedupeToken, String actorAlias, String route) {
        return new Notification(notificationId, eventId, scopeOf(recipientId, actorId, action, targetId, dedupeToken),
                recipientId, actorId, action, targetType, targetId, contentId, tenantId, createdAt, null,
                exposedActorId, false, dedupeToken, actorAlias, route);
    }

    /**
     * 操作者是否以脱敏身份出场（exposedActorId ≠ 真实 actorId，即匿名操作）：
     * 标题渲染只在脱敏且携带昵称时用 {@code actorAlias}。
     */
    public boolean actorMasked() {
        return exposedActorId != null && !exposedActorId.equals(actorId);
    }

    public Notification markRead(Instant now) {
        return read ? this : new Notification(notificationId, eventId, scopedIdempotencyKey, recipientId, actorId,
                action, targetType, targetId, contentId, tenantId, createdAt, now, exposedActorId, true, dedupeToken,
                actorAlias, route);
    }

    /** 涉及正文展示的动作：展示前必须按收件人重新过一次内容访问判定。 */
    public boolean bodyBearing() {
        return contentId != null;
    }
}
