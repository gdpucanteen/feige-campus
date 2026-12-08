package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.notification.NotificationFact;

/**
 * 通知事实端口（social 上下文实现，落 {@code notification} 表）。
 *
 * <p>唯一键 {@code uk_notification_dedupe (recipient_id, dedupe_key)}：
 * {@code dedupe_key = actorId + action + targetId}，所以"同一事件重复投递只落一条事实"、
 * "两个不同的人点赞同一条内容不能被合并成一条"都由这个键承担。
 * 平台侧只负责按规则生成键并调用本端口，不自己维护事实。
 */
public interface NotificationFactGateway {

    /** @return true 表示本次真正新增了事实；false 表示重复投递（幂等命中） */
    boolean appendIfAbsent(NotificationFact fact);

    Optional<NotificationFact> findByDedupeKey(PublicId recipientId, String dedupeKey);

    /**
     * 按主键回查单条事实：渠道重试任务（businessKey = notificationId:CHANNEL）重建投递时用。
     * 事实已不存在（被清理）时返回 empty——重试任务应就此结单而不是失败重投。
     */
    Optional<NotificationFact> findById(PublicId notificationId);

    /** 按来源事件回查：验证"同事件重复只有一条"。 */
    List<NotificationFact> findBySourceEvent(String sourceEventId);

    void markDelivered(PublicId notificationId, String channel);

    /**
     * 运营推送频率限流（V126）：统计某收件人自 {@code since} 起已收到的运营推送条数。
     * 判定口径 = {@code event_id} 以 {@link NotificationFact#ADMIN_PUSH_EVENT_PREFIX} 开头——
     * V126 起所有运营推送的 sourceEventId 都是 "admin-push:&lt;taskId&gt;"，与业务事件
     * （交易/社交）的 eventId 不撞前缀。
     */
    int countAdminPushesSince(PublicId recipientId, Instant since);

    /**
     * 平台通知收件箱（交易/跑腿/审核/运营）。与社交通知读取路径分离：
     * 社交行按动作词表有独立的渲染/脱敏链路，这里只取「非社交动作、非 SOCIAL*」的平台事实，
     * 返回标题/正文/route 已落库的行。无实现时显式拒绝，绝不静默返回空页。
     */
    default CursorPage<NotificationFact> pageInbox(PublicId recipientId, long tenantId, boolean unreadOnly,
                                                   String cursor, int limit) {
        throw new UnsupportedOperationException("pageInbox is not implemented by " + getClass().getSimpleName());
    }

    /** 平台通知未读数；与 {@link #pageInbox} 同一行集合口径。 */
    default long unreadInboxCount(PublicId recipientId, long tenantId) {
        throw new UnsupportedOperationException("unreadInboxCount is not implemented by " + getClass().getSimpleName());
    }

    /** 按 kind 分组的未读数（P2-10）：分类在应用层由 kind 派生，一次 GROUP BY 取齐。 */
    default java.util.Map<String, Long> unreadInboxCountsByKind(PublicId recipientId, long tenantId) {
        throw new UnsupportedOperationException(
                "unreadInboxCountsByKind is not implemented by " + getClass().getSimpleName());
    }

    /** 置读单条平台事实；不存在/不属于该收件人时返回 empty（调用方按 404 收口）。 */
    default Optional<NotificationFact> markInboxRead(PublicId notificationId, PublicId recipientId,
                                                     long tenantId, Instant readAt) {
        throw new UnsupportedOperationException("markInboxRead is not implemented by " + getClass().getSimpleName());
    }

    /** 全部平台通知置读，返回实际生效行数。 */
    default int markAllInboxRead(PublicId recipientId, long tenantId, Instant readAt, String category) {
        throw new UnsupportedOperationException("category read-all unavailable");
    }

    default int markAllInboxRead(PublicId recipientId, long tenantId, Instant readAt) {
        throw new UnsupportedOperationException("markAllInboxRead is not implemented by " + getClass().getSimpleName());
    }
}
