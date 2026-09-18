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
        boolean read) {

    public enum NotificationAction {
        COMMENT, REPLY, LIKE, COLLECT, REPOST, FOLLOW, REPORT, MENTION, DIRECT_MESSAGE, SYSTEM
    }

    public enum NotificationTargetType {
        CONTENT, COMMENT, USER, CONVERSATION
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
        if (!scopedIdempotencyKey.equals(scopeOf(recipientId, actorId, action, targetId))) {
            throw ErrorCode.VALIDATION_FAILED.of("通知幂等键与收件人/操作者/动作/目标不一致");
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
        return recipientId.value() + ":" + (actorId == null ? "system" : actorId.value()) + ":" + action
                + ":" + targetId.value();
    }

    public static Notification of(PublicId notificationId, String eventId, PublicId recipientId, PublicId actorId,
                                  NotificationAction action, NotificationTargetType targetType, PublicId targetId,
                                  PublicId contentId, long tenantId, PublicId exposedActorId, Instant createdAt) {
        return new Notification(notificationId, eventId, scopeOf(recipientId, actorId, action, targetId), recipientId,
                actorId, action, targetType, targetId, contentId, tenantId, createdAt, null, exposedActorId, false);
    }

    public Notification markRead(Instant now) {
        return read ? this : new Notification(notificationId, eventId, scopedIdempotencyKey, recipientId, actorId,
                action, targetType, targetId, contentId, tenantId, createdAt, now, exposedActorId, true);
    }

    /** 涉及正文展示的动作：展示前必须按收件人重新过一次内容访问判定。 */
    public boolean bodyBearing() {
        return contentId != null;
    }
}
