package com.feige.v2.platform.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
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
}
