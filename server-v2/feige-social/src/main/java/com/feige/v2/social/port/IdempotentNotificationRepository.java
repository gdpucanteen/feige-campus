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

    void markRead(PublicId notificationId, Notification read);

    int markAllRead(PublicId recipientId, long tenantId, java.time.Instant readAt);
}
