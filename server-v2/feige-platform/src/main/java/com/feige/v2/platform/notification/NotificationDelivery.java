package com.feige.v2.platform.notification;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 一次渠道投递。
 *
 * <p>{@link #payloadToken()} 与 {@link #phoneE164()} 只会在对应渠道被选中时填充，
 * 且必须是服务端从偏好端口取到的值 —— 不接受客户端提交的手机号。
 */
public record NotificationDelivery(
        PublicId notificationId,
        long tenantId,
        PublicId recipientId,
        Channel channel,
        String kind,
        String title,
        String body,
        boolean masked,
        String payloadToken,
        String phoneE164,
        String traceId,
        Instant createdAt) {

    /** 渠道；站内信由事实表本身承担，这里只列外部触达渠道。 */
    public enum Channel {
        WEBSOCKET,
        SMS,
        PUSH
    }

    public NotificationDelivery {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(recipientId, "recipientId");
    }

    /** 投递失败后重投时使用的任务 businessKey：同一事实同一渠道只排一次。 */
    public String retryBusinessKey() {
        return notificationId.value() + ":" + channel.name();
    }
}
