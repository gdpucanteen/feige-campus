package com.feige.v2.infrastructure.notify;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.platform.port.NotificationChannelConfigPort.ChannelFlags;
import com.feige.v2.platform.port.NotificationChannelConfigPort.ConfigView;
import com.feige.v2.platform.port.NotificationChannelConfigPort.FieldMapping;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 订阅消息跳转页解析：事件 route 优先；固定页模板生效；带占位符的历史模板一律回落默认页。
 *
 * <p>为什么必须钉：占位符在投递链路上没有填充者（delivery 不携 targetId），{@code {id}} 会被渲染成
 * 空串。写入侧已拒绝这种模板，但历史行仍在库里——不回落默认页的话，发送成功、用户点开是坏链接，
 * 从外部看像"通知发出去了但打不开"。
 */
@DisplayName("微信订阅消息跳转页解析")
class WechatSubscribeMessageRoutePageTest {

    private static final String DEFAULT_PAGE = "/pages-trade/notifications/index";

    private static ConfigView config(String routeTemplate) {
        return new ConfigView("TRADE_ORDER", "tmpl-sub-1", null, routeTemplate,
                new ChannelFlags(true, false, true), FieldMapping.defaults(), "admin-1", null);
    }

    @Test
    @DisplayName("事件自带 route 优先于模板（含具体 id）")
    void eventRouteWins() {
        assertThat(WechatSubscribeMessageChannelAdapter.pageOf(
                "/pages-trade/order-detail?id=abc", config("/pages-trade/notifications/index"), DEFAULT_PAGE))
                .isEqualTo("/pages-trade/order-detail?id=abc");
    }

    @Test
    @DisplayName("固定页模板生效（无占位符）")
    void fixedTemplateUsed() {
        assertThat(WechatSubscribeMessageChannelAdapter.pageOf(
                null, config("/pages-trade/secondhand/index"), DEFAULT_PAGE))
                .isEqualTo("/pages-trade/secondhand/index");
    }

    @Test
    @DisplayName("历史行带 {id} 占位符：跳过模板、回落默认页，不生成 id 为空的坏链接")
    void placeholderTemplateFallsBackToDefault() {
        assertThat(WechatSubscribeMessageChannelAdapter.pageOf(
                null, config("/pages-trade/order-detail?id={id}"), DEFAULT_PAGE))
                .isEqualTo(DEFAULT_PAGE);
        assertThat(WechatSubscribeMessageChannelAdapter.pageOf(
                null, config("/pages/notification/{kind}"), DEFAULT_PAGE))
                .isEqualTo(DEFAULT_PAGE);
    }

    @Test
    @DisplayName("无配置 / 空模板：回落默认页")
    void noConfigFallsBackToDefault() {
        assertThat(WechatSubscribeMessageChannelAdapter.pageOf(null, null, DEFAULT_PAGE))
                .isEqualTo(DEFAULT_PAGE);
        assertThat(WechatSubscribeMessageChannelAdapter.pageOf("  ", config("  "), DEFAULT_PAGE))
                .isEqualTo(DEFAULT_PAGE);
    }
}
