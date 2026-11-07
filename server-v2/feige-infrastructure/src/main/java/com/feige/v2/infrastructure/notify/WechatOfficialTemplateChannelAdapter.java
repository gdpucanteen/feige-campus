package com.feige.v2.infrastructure.notify;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.port.WechatBindingRepository;
import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.infrastructure.identity.WxOfficialWechatGateway;
import com.feige.v2.infrastructure.observability.AdapterMetrics;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.NotificationChannelConfigPort;
import com.feige.v2.platform.port.NotificationChannelGateway;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 微信服务号模板消息渠道（{@code cgi-bin/message/template/send}）。
 *
 * <p>与 {@link WechatSubscribeMessageChannelAdapter}（小程序订阅消息）的区别：
 * <ul>
 *   <li>订阅消息：用户每点一次"允许订阅"才能下发一条，配额制；</li>
 *   <li>服务号模板消息：用户关注服务号后，可按模板长期下发（不需要每次点允许）。</li>
 * </ul>
 *
 * <p>跳转双通道（都按 kind 配置决定走哪个）：
 * <ul>
 *   <li>{@code miniprogram}：{@code delivery.route()} 作为 pagepath，appid 复用小程序 appid
 *       （{@code feige.v2.identity.wechat.app-id}）；route 为空时不挂 miniprogram 节点；</li>
 *   <li>{@code url}：H5 网页链接；本适配器当前不主动拼 url（需配置 H5 基地址，二期接入），
 *       保留字段位，route 即视为小程序跳转。</li>
 * </ul>
 *
 * <p>openid 复用 {@link WechatBindingRepository}（用户关注服务号 + 绑定微信后的 openid）。
 * 未配置模板 ID（{@code notification_channel_config.official_template_id} 空）或管理端把
 * {@code channel_flags.official} 关掉时，抛非重试 {@link ChannelException}，降级站内信——fail-closed。
 *
 * <p>errcode 分类与订阅消息渠道同（40001/42001 可重试，43101 已退订/40003/47003 不可重试）。
 */
public final class WechatOfficialTemplateChannelAdapter implements NotificationChannelGateway {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String TEMPLATE_SEND_URL =
            "https://api.weixin.qq.com/cgi-bin/message/template/send?access_token=";

    private final HttpTransport transport;
    private final WxOfficialWechatGateway wechatGateway;
    private final WechatBindingRepository bindings;
    private final NotificationChannelConfigPort channelConfig;
    /** 跳转小程序 appid（miniprogram.appid）；空 = 不挂 miniprogram 节点。 */
    private final String miniprogramAppId;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final AdapterMetrics metrics;

    public WechatOfficialTemplateChannelAdapter(HttpTransport transport,
                                                WxOfficialWechatGateway wechatGateway,
                                                WechatBindingRepository bindings,
                                                NotificationChannelConfigPort channelConfig,
                                                String miniprogramAppId,
                                                Duration connectTimeout,
                                                Duration readTimeout,
                                                AdapterMetrics metrics) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.wechatGateway = Objects.requireNonNull(wechatGateway, "wechatGateway");
        this.bindings = Objects.requireNonNull(bindings, "bindings");
        this.channelConfig = Objects.requireNonNull(channelConfig, "channelConfig");
        this.miniprogramAppId = miniprogramAppId == null || miniprogramAppId.isBlank()
                ? null : miniprogramAppId.trim();
        this.connectTimeout = Objects.requireNonNull(connectTimeout, "connectTimeout");
        this.readTimeout = Objects.requireNonNull(readTimeout, "readTimeout");
        this.metrics = metrics == null ? AdapterMetrics.noop() : metrics;
    }

    @Override
    public NotificationDelivery.Channel channel() {
        return NotificationDelivery.Channel.WECHAT_OFFICIAL;
    }

    @Override
    public boolean externallyWired() {
        return true;
    }

    @Override
    public void deliver(NotificationDelivery delivery) throws ChannelException {
        long started = System.nanoTime();
        try {
            doDeliver(delivery);
            metrics.onCall("wechat-official", "deliver", "ok", elapsedMs(started));
        } catch (ChannelException ex) {
            metrics.onCall("wechat-official", "deliver", ex.retryable() ? "retryable" : "dropped",
                    elapsedMs(started));
            throw ex;
        }
    }

    private void doDeliver(NotificationDelivery delivery) throws ChannelException {
        // 0) 配置与开关：未配置 = 显式 fail-closed；管理端关掉 official 开关 = 降级站内信
        NotificationChannelConfigPort.ConfigView config = channelConfig.findByKind(delivery.kind()).orElse(null);
        if (config == null) {
            throw new ChannelException("服务号模板消息未配置 kind=" + delivery.kind()
                    + "（notification_channel_config 无该行），降级站内信", false);
        }
        if (!config.flags().official()) {
            throw new ChannelException("服务号渠道已被管理端关闭 kind=" + delivery.kind()
                    + "（channel_flags.official=false），降级站内信", false);
        }
        String templateId = config.officialTemplateId();
        if (templateId == null || templateId.isBlank()) {
            throw new ChannelException("服务号模板消息模板 ID 未配置 kind=" + delivery.kind()
                    + "，请在微信公众平台申请模板后填入 official_template_id", false);
        }

        // 1) openid：复用绑定表（关注服务号 + 绑定微信后的 openid）
        Optional<WechatBindingRepository.WechatBindingView> binding =
                bindings.findByAccount(delivery.tenantId(), delivery.recipientId());
        if (binding.isEmpty()) {
            throw new ChannelException("收件人 " + delivery.recipientId().value()
                    + " 未绑定微信 openid，无法下发服务号模板消息", false);
        }
        String openid = binding.get().openid();

        // 2) access_token
        String accessToken;
        try {
            accessToken = wechatGateway.getAccessToken();
        } catch (RuntimeException ex) {
            throw new ChannelException("微信 access_token 获取失败", ex, true);
        }

        // 3) 组装负载：touser/template_id/data + 可选 miniprogram 跳转
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("touser", openid);
        payload.put("template_id", templateId);
        // 小程序跳转：delivery.route 即 pagepath（如 /v2/pages-trade/errand-order/index?id=xxx，NT-06）
        if (delivery.route() != null && !delivery.route().isBlank() && miniprogramAppId != null) {
            Map<String, Object> miniprogram = new LinkedHashMap<>();
            miniprogram.put("appid", miniprogramAppId);
            miniprogram.put("pagepath", delivery.route());
            payload.put("miniprogram", miniprogram);
        }
        payload.put("data", templateData(delivery, config));

        byte[] body;
        try {
            body = MAPPER.writeValueAsBytes(payload);
        } catch (tools.jackson.core.JacksonException encodingFailure) {
            throw new ChannelException("服务号模板消息负载序列化失败", encodingFailure, false);
        }

        JsonNode response;
        try {
            HttpTransport.Response http = transport.send(new HttpTransport.Request(
                    "POST", TEMPLATE_SEND_URL + urlEncode(accessToken),
                    Map.of("Content-Type", "application/json"), body, connectTimeout, readTimeout));
            response = MAPPER.readTree(http.body());
        } catch (IOException networkFailure) {
            throw new ChannelException("服务号模板消息网络失败 notificationId=" + delivery.notificationId(),
                    networkFailure, true);
        } catch (tools.jackson.core.JacksonException parseFailure) {
            throw new ChannelException("服务号模板消息响应解析失败", parseFailure, true);
        }

        int errcode = response.path("errcode").asInt(0);
        if (errcode == 0) {
            return;
        }
        String errmsg = response.path("errmsg").asText("");
        if (errcode == 40001 || errcode == 42001) {
            throw new ChannelException("微信 access_token 失效（" + errcode + "），下轮重试取新 token", true);
        }
        if (errcode == 43101) {
            throw new ChannelException("用户已取消关注/退订（" + errcode + "），不再下发", false);
        }
        if (errcode == 40003 || errcode == 47003 || errcode == 40037) {
            throw new ChannelException("服务号模板消息配置错误（" + errcode + " " + errmsg + "），"
                    + "请检查模板 ID 与 data 字段名", false);
        }
        throw new ChannelException("服务号模板消息被拒 errcode=" + errcode + " " + errmsg, true);
    }

    /**
     * 服务号模板 data：用 first/remark + keyword1/keyword2 形状（最常见服务号模板）。
     * field_mapping 的 titleField/bodyField 映射到 keyword1/keyword2。
     */
    private static Map<String, Object> templateData(NotificationDelivery delivery,
                                                      NotificationChannelConfigPort.ConfigView config) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("first", Map.of("value", delivery.title() == null ? "" : delivery.title()));
        String body = delivery.body() == null || delivery.body().isBlank()
                ? delivery.title()
                : delivery.body();
        // 字段名按 field_mapping（默认 thing1/thing2 名不适用服务号模板，这里落到 keyword1/keyword2）
        String keyword1 = config.fieldMapping().titleField() == null || config.fieldMapping().titleField().isBlank()
                ? "keyword1" : config.fieldMapping().titleField();
        String keyword2 = config.fieldMapping().bodyField() == null || config.fieldMapping().bodyField().isBlank()
                ? "keyword2" : config.fieldMapping().bodyField();
        // P2：title 与 keyword2 同规则截断（keyword 字段超长同样会被微信拒收，别只防 body）。
        String title = delivery.title() == null ? "" : delivery.title();
        data.put(keyword1, Map.of("value", title.length() > 50 ? title.substring(0, 50) : title));
        data.put(keyword2, Map.of("value", body.length() > 50 ? body.substring(0, 50) : body));
        data.put("remark", Map.of("value", "点击查看详情"));
        return data;
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private static String urlEncode(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
