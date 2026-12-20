package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.NotificationChannelConfigPort;

/** 管理端渠道开关必须真正影响外发请求；关闭时保持原来的仅站内事实口径。 */
class NotificationRequestedChannelsTest {

    private static NotificationChannelConfigPort config(String kind, boolean subscribe,
                                                        boolean official) {
        var view = new NotificationChannelConfigPort.ConfigView(
                kind, "", "", "", new NotificationChannelConfigPort.ChannelFlags(
                        subscribe, official, true),
                NotificationChannelConfigPort.FieldMapping.defaults(), "admin", Instant.now());
        return new NotificationChannelConfigPort() {
            @Override
            public Optional<ConfigView> findByKind(String requested) {
                return kind.equals(requested) ? Optional.of(view) : Optional.empty();
            }

            @Override
            public List<ConfigView> listAll() {
                return List.of(view);
            }

            @Override
            public void upsert(String requestedKind, String subscribeTemplateId,
                               String officialTemplateId, String routeTemplate,
                               String channelFlagsJson, String fieldMappingJson, String updatedBy) {
                throw new UnsupportedOperationException("测试不需要写入");
            }
        };
    }

    @Test
    @DisplayName("无配置/无开关时保持仅站内（WS 由调用者决定）")
    void keepsInAppOnlyByDefault() {
        assertThat(NotificationRequestedChannels.forKind(null, "SECURITY_ALERT", true))
                .containsExactly(NotificationDelivery.Channel.WEBSOCKET);
        assertThat(NotificationRequestedChannels.forKind(null, "REMINDER_APPROVAL", false))
                .isEmpty();
        assertThat(NotificationRequestedChannels.forKind(
                config("SECURITY_ALERT", false, false), "SECURITY_ALERT", true))
                .containsExactly(NotificationDelivery.Channel.WEBSOCKET);
    }

    @Test
    @DisplayName("管理端显式打开哪个微信开关，生产者才申报哪个外发通道")
    void externalChannelsFollowAdminFlags() {
        assertThat(NotificationRequestedChannels.forKind(
                config("SECURITY_ALERT", true, false), "SECURITY_ALERT", true))
                .containsExactlyInAnyOrder(NotificationDelivery.Channel.WEBSOCKET,
                        NotificationDelivery.Channel.WECHAT_SUBSCRIBE);
        assertThat(NotificationRequestedChannels.forKind(
                config("REMINDER_APPROVAL", true, true), "REMINDER_APPROVAL", false))
                .containsExactlyInAnyOrder(NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                        NotificationDelivery.Channel.WECHAT_OFFICIAL);
        // 配置的是别的 kind 时不能串到当前通知上
        assertThat(NotificationRequestedChannels.forKind(
                config("REMINDER_APPROVAL", true, true), "SECURITY_ALERT", true))
                .containsExactly(NotificationDelivery.Channel.WEBSOCKET);
    }
}
