package com.feige.v2.platform.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationDelivery;

/**
 * 通知投递渠道端口（站内推送 / WebSocket / 短信各一个实现）。
 *
 * <p>平台侧只做渠道编排，通知事实（{@code notification} 表）归 social 上下文，
 * 通过 {@link NotificationFactGateway} 写入，本模块绝不 import social。
 *
 * <p>失败语义：抛 {@link ChannelException}。可重试（网络抖动、限流）与不可重试
 * （号码无效、用户已退订）必须区分 —— 不可重试直接降级到站内信，不进入重试任务。
 */
public interface NotificationChannelGateway {

    NotificationDelivery.Channel channel();

    /**
     * 该网关背后是否接了真实外部 provider。
     *
     * <p>拒绝式桩（{@code UnconfiguredNotificationChannelAdapter}）返回 {@code false}，其余实现
     * 按默认 {@code true} 处理。交付面据此做<b>运行时按渠道能力判定</b>：对"不可回滚的一次性投递"
     * （如管理员重置口令的临时密码），桩环境必须在触碰任何状态之前以 CAPABILITY_NOT_CONFIGURED
     * 拒绝——先旋转凭据再发现送不出去，等于制造一个谁也登不进的账号。默认 true 的方向是安全的：
     * 新增真实渠道忘了覆盖，只会被当成真渠道（投递失败仍有 ChannelException 兜底），绝不会把
     * 真渠道误判成桩。
     */
    default boolean externallyWired() {
        return true;
    }

    void deliver(NotificationDelivery delivery) throws ChannelException;

    /** 批量渠道（如 WS 只推在线用户）用于减少连接数。 */
    default void deliverAll(List<NotificationDelivery> deliveries) throws ChannelException {
        for (NotificationDelivery delivery : deliveries) {
            deliver(delivery);
        }
    }

    class ChannelException extends Exception {

        private final boolean retryable;

        public ChannelException(String message, boolean retryable) {
            super(message);
            this.retryable = retryable;
        }

        public ChannelException(String message, Throwable cause, boolean retryable) {
            super(message, cause);
            this.retryable = retryable;
        }

        public boolean retryable() {
            return retryable;
        }
    }

    /** 用户在线状态（WS 渠道前置判定）。 */
    interface PresenceGateway {
        boolean online(PublicId accountId);

        Optional<String> activeSessionDevice(PublicId accountId);
    }
}
