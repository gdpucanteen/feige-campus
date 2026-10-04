package com.feige.v2.social.port;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.Notification.NotificationAction;

/**
 * 通知退订查询端口（论坛 B9）：收件人可在设置页按类型退订通知，
 * 退订后 {@code issue()} 不再为该收件人落站内行、不推渠道。
 *
 * <p>数据源：V17 {@code notification_preference.muted_kinds}（CSV）。
 * 实现在 feige-infrastructure，读侧与渠道分发共用同一份偏好。
 */
public interface NotificationMuteQueryPort {

    /** 收件人是否已退订该类通知；true = issue() 跳过行创建与渠道推送。 */
    boolean isMuted(long tenantId, PublicId recipientId, NotificationAction action);
}
