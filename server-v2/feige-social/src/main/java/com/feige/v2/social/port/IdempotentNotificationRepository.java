package com.feige.v2.social.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.Notification;

/**
 * 通知仓储端口（DB 事实，不是 Redis TTL）。
 *
 * <p>两个唯一键都要有：
 * <ul>
 *   <li>{@code eventId}：事件级 Inbox 去重，同一事件重放只落一条；</li>
 *   <li>{@code scopedIdempotencyKey}（收件人 + 操作者 + 动作 + 目标）：业务级去重，
 *       保证"两个人点同一条内容"不会被错误合并成一条。</li>
 * </ul>
 */
public interface IdempotentNotificationRepository {

    /** 按会话聚合当前收件人的未读私信通知；不读取通知正文，供会话级权限批量过滤。 */
    record UnreadDirectMessageTarget(PublicId conversationId, PublicId peerId, boolean consultation,
                                     boolean validParticipantScope, long count) { }

    /** @return empty 表示幂等键已存在（重复事件），调用方按首次结果返回 */
    Optional<Notification> insertIfNew(Notification notification);

    Optional<Notification> findByScope(String scopedIdempotencyKey);

    Optional<Notification> findByEventId(String eventId);

    Optional<Notification> findById(PublicId notificationId);

    CursorPage<Notification> pageOf(PublicId recipientId, long tenantId, boolean unreadOnly, String cursor,
                                    int limit);

    long unreadCount(PublicId recipientId, long tenantId);

    /** 按动作分组的未读数（P2-10）：一次 GROUP BY，不按类目逐条扫表。 */
    java.util.Map<Notification.NotificationAction, Long> unreadCountsByAction(PublicId recipientId, long tenantId);

    java.util.List<UnreadDirectMessageTarget> unreadDirectMessageTargets(PublicId recipientId, long tenantId);

    void markRead(PublicId notificationId, Notification read);

    default int markBatchRead(PublicId recipient, long tenant, java.util.List<PublicId> ids, java.time.Instant at) {
        throw new UnsupportedOperationException("batch read unavailable");
    }

    int markDirectMessageReadThrough(PublicId recipient, long tenant, PublicId conversation, PublicId anchor,
                                     java.time.Instant at);

    int markAllRead(PublicId recipientId, long tenantId, java.time.Instant readAt);

    default int markAllRead(PublicId recipientId, long tenantId, java.time.Instant readAt,
                            java.util.Set<Notification.NotificationAction> actions) {
        throw new UnsupportedOperationException("category read-all unavailable");
    }
}
