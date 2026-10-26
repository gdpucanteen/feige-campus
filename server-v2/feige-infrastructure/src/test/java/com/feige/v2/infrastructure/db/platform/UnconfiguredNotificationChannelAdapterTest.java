package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.NotificationChannelGateway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link UnconfiguredNotificationChannelAdapter} 的 fail-closed 断言：每个外部渠道都显式
 * CAPABILITY_NOT_CONFIGURED（不可重试），不会装作送达。
 */
class UnconfiguredNotificationChannelAdapterTest {

    private final UnconfiguredNotificationChannelAdapter adapter =
            new UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel.PUSH);

    private NotificationDelivery delivery() {
        return new NotificationDelivery(PublicId.random(), 7L, PublicId.random(),
                NotificationDelivery.Channel.PUSH, "LIKE", "标题", "正文", null, false,
                "device-token", null, "trace-1", Instant.parse("2026-09-19T02:00:00Z"));
    }

    @Test
    @DisplayName("deliver：抛 ChannelException，cause 携带 CAPABILITY_NOT_CONFIGURED 且不可重试")
    void deliverFailsClosed() {
        assertThatThrownBy(() -> adapter.deliver(delivery()))
                .isInstanceOf(NotificationChannelGateway.ChannelException.class)
                .satisfies(ex -> {
                    NotificationChannelGateway.ChannelException channelEx =
                            (NotificationChannelGateway.ChannelException) ex;
                    assertThat(channelEx.retryable())
                            .as("未配置不是网络抖动：不可重试，调用方应降级到站内信而不是无限重试")
                            .isFalse();
                    assertThat(channelEx.getCause())
                            .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                            .extracting("errorCode")
                            .isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
                });
    }

    @Test
    @DisplayName("deliverAll 同样 fail-closed；channel() 回报注册渠道；externallyWired() 如实自报未接真实渠道")
    void deliverAllAndChannelReporting() {
        assertThat(adapter.channel()).isEqualTo(NotificationDelivery.Channel.PUSH);
        assertThatThrownBy(() -> adapter.deliverAll(java.util.List.of(delivery())))
                .isInstanceOf(NotificationChannelGateway.ChannelException.class);
        assertThat(adapter.externallyWired())
                .as("交付面对不可回滚的一次性投递（重置凭据）靠这一格在触碰状态前先行拒绝，桩必须自报 false")
                .isFalse();
    }

    @Test
    @DisplayName("PresenceGateway 替身：一律离线（保守收窄），不给 WS 渠道放行依据")
    void presenceOffline() {
        UnconfiguredNotificationChannelAdapter.UnconfiguredPresenceGateway presence =
                new UnconfiguredNotificationChannelAdapter.UnconfiguredPresenceGateway();

        assertThat(presence.online(PublicId.random())).isFalse();
        assertThat(presence.activeSessionDevice(PublicId.random())).isEmpty();
    }

    @Test
    @DisplayName("allChannels 工厂：三个外部渠道各一个实例（站内信是事实行本身，不是渠道）")
    void allChannelsCovered() {
        assertThat(UnconfiguredNotificationChannelAdapter.allChannels())
                .extracting(NotificationChannelGateway::channel)
                .containsExactly(NotificationDelivery.Channel.WEBSOCKET,
                        NotificationDelivery.Channel.SMS, NotificationDelivery.Channel.PUSH);
    }
}
