package com.feige.v2.bootstrap.event;

import java.util.EnumSet;
import java.util.Set;

import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.NotificationChannelConfigPort;

/**
 * 按 notification_channel_config 的渠道开关决定外发通道。
 *
 * <p>给管理人员的 {@code SECURITY_ALERT} / {@code REMINDER_APPROVAL} 此前只申报站内事实
 * （WS 可选），管理端即便保存了渠道开关/模板也没有外发；现在把开关判断前置到生产者：
 * 开关默认关闭时行为与原设计完全一致，运营显式打开订阅/服务号后才会请求外部适配器。
 * 模板仍由适配器按 kind 读取并 fail-closed。
 */
final class NotificationRequestedChannels {

    private NotificationRequestedChannels() {
    }

    static Set<NotificationDelivery.Channel> forKind(NotificationChannelConfigPort config,
                                                     String kind, boolean includeWebsocket) {
        EnumSet<NotificationDelivery.Channel> selected =
                EnumSet.noneOf(NotificationDelivery.Channel.class);
        if (includeWebsocket) {
            selected.add(NotificationDelivery.Channel.WEBSOCKET);
        }
        if (config != null) {
            config.findByKind(kind).ifPresent(view -> {
                if (view.flags().subscribe()) {
                    selected.add(NotificationDelivery.Channel.WECHAT_SUBSCRIBE);
                }
                if (view.flags().official()) {
                    selected.add(NotificationDelivery.Channel.WECHAT_OFFICIAL);
                }
            });
        }
        return Set.copyOf(selected);
    }
}
