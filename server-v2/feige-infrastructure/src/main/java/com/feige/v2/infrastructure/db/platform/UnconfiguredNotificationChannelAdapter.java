package com.feige.v2.infrastructure.db.platform;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.NotificationChannelGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link NotificationChannelGateway} 的<b>拒绝式</b>实现：当前环境没有接入任何真实外部渠道
 * （微信订阅消息 / 短信服务商 / WebSocket 网关）时，每一条外部投递都显式失败
 * （CAPABILITY_NOT_CONFIGURED，HTTP 503）。
 *
 * <p>为什么是 fail-closed 而不是"记条日志就算送达"（与 {@code storage.UnconfiguredBlobStorageAdapter}
 * 同一形状、同一理由）：
 * <ul>
 *   <li>通知链路的可靠性建立在"渠道回执可判定"之上：装作成功等于把重试任务、降级到站内信、
 *       免打扰延后这些语义整个架空——站内事实行永远落库（{@code NotificationFactGateway}），
 *       外部触达是**增量**，静默丢失比显式 503 更难排查；</li>
 *   <li>不可重试失败（用户已退订、token 失效）必须来自真实渠道的回执，占位实现无法区分
 *       可重试与不可重试，装作成功会让"该降级的没降级、该重试的不重试"。</li>
 * </ul>
 *
 * <p>接入方式：为每个渠道实现真实 provider（微信订阅消息的模板/配额管理、短信服务商签名、
 * WS 在线推送），在装配处用 {@code @Primary} 替换本类并删除注册；{@code deliver} 的实现必须
 * 把"可重试（网络抖动、限流）"与"不可重试（号码无效、已退订）"区分抛出 {@link ChannelException}。
 * 替换前本类注册点打印 WARN（见 static 块），避免"外部通知已启用"的错觉。
 */
public final class UnconfiguredNotificationChannelAdapter implements NotificationChannelGateway {

    private static final Logger log = LoggerFactory.getLogger(UnconfiguredNotificationChannelAdapter.class);
    private static final String WHY = "外部通知渠道需要真实 provider（微信订阅消息/短信服务商/WS 网关）；"
            + "当前环境未配置，按 fail-closed 拒绝而不是装作送达，避免重试与降级语义被架空";

    private final NotificationDelivery.Channel channel;

    static {
        log.warn("NotificationChannelGateway 存在拒绝式实现注册：外部投递一律 CAPABILITY_NOT_CONFIGURED。"
                + "接入真实渠道 provider 后请用真实适配器替换。");
    }

    public UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel channel) {
        this.channel = Objects.requireNonNull(channel, "channel");
    }

    /** 便捷工厂：三个外部渠道各一个实例（站内信是事实行本身，不是渠道）。 */
    public static List<NotificationChannelGateway> allChannels() {
        return List.of(new UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel.WEBSOCKET),
                new UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel.SMS),
                new UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel.PUSH));
    }

    @Override
    public NotificationDelivery.Channel channel() {
        return channel;
    }

    /**
     * 拒绝式桩必须如实申报"没有接真实 provider"：交付面对不可回滚的一次性投递
     * （管理员重置口令的临时密码）靠这一格在触碰任何状态之前先行拒绝。
     */
    @Override
    public boolean externallyWired() {
        return false;
    }

    @Override
    public void deliver(NotificationDelivery delivery) throws ChannelException {
        throw refuse();
    }

    @Override
    public void deliverAll(List<NotificationDelivery> deliveries) throws ChannelException {
        throw refuse();
    }

    /** 渠道在线状态在没有 WS 网关时同样不可判定：一律视为离线（保守收窄，不放宽）。 */
    public static final class UnconfiguredPresenceGateway implements PresenceGateway {

        @Override
        public boolean online(PublicId accountId) {
            return false;
        }

        @Override
        public Optional<String> activeSessionDevice(PublicId accountId) {
            return Optional.empty();
        }
    }

    private ChannelException refuse() {
        return new ChannelException("通知渠道 " + channel + " 不可用：" + WHY,
                ErrorCode.CAPABILITY_NOT_CONFIGURED.of("通知渠道 " + channel + " 未配置"), false);
    }
}
