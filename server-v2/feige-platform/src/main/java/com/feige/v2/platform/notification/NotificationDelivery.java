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
        String route,
        boolean masked,
        String payloadToken,
        String phoneE164,
        String traceId,
        Instant createdAt) {

    /** 渠道；站内信由事实表本身承担，这里只列外部触达渠道。 */
    public enum Channel {
        WEBSOCKET,
        SMS,
        PUSH,
        /**
         * 微信小程序订阅消息（{@code cgi-bin/message/subscribe/send}）。
         *
         * <p>与 PUSH 的区别：PUSH 是设备厂商通道（APNs/FCM），WECHAT_SUBSCRIBE 走微信侧
         * 订阅消息模板——用户必须先在小程序内点过"允许订阅"，服务端才能在一次有效订阅内
         * 下发一条模板消息。模板 ID 由微信公众平台申请后配置，未配置时适配器在投递时
         * 显式 fail-closed（ChannelException 非重试），降级为仅站内信。
         */
        WECHAT_SUBSCRIBE,
        /**
         * 微信服务号模板消息（{@code cgi-bin/message/template/send}）。
         *
         * <p>与 {@link #WECHAT_SUBSCRIBE} 的区别：服务号模板消息是关注服务号后可下发的
         * 长期模板（不需要每次点"允许订阅"），支持 {@code url}（H5）与 {@code miniprogram}
         * （跳小程序）两个跳转通道。模板 ID 同样需在微信公众平台申请，未配置 fail-closed。
         */
        WECHAT_OFFICIAL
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
