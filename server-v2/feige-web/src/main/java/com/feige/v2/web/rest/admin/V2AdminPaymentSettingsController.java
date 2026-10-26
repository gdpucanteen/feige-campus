package com.feige.v2.web.rest.admin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 支付渠道配置状态（契约 {@code GET /api/v2/admin/settings/payment-channels}，V69）。
 *
 * <p><b>这条路由刻意只读、只回"配置状态"，绝不回凭据本体</b>：微信商户私钥、APIv3 密钥、
 * 天阙商户密钥只存在于环境变量/密钥服务（{@code docker-v2/.env}），源码、数据库、审计表
 * 都不是它们的家。管理端页面拿这份状态渲染"每个字段配没配好"的清单，
 * 真正的填写动作发生在部署环境的环境变量里——页面同时给出 .env 变量名对照与可直接粘贴的片段。
 *
 * <p>fail-closed 的口径在这里是可见的：{@code feige.v2.payment.wechat.enabled=true} 而五项证书
 * 任一缺失，应用在启动期就拒绝起服（{@code V2WechatPayProperties} 构造器）；
 * 本端点把"当前到底缺哪一项"以 {@code configured=false} 逐格下发。
 * 商户号双向路由（tenant-merchants / merchant-tenants）经 {@link Binder} 原样读出，
 * 商户号只露尾缀。
 */
@RestController
@RequestMapping("/api/v2/admin/settings/payment-channels")
public class V2AdminPaymentSettingsController {

    private final Environment env;

    public V2AdminPaymentSettingsController(Environment env) {
        this.env = env;
    }

    @GetMapping
    public PaymentChannelsView channels(jakarta.servlet.http.HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        return new PaymentChannelsView(List.of(wechatChannel(), tianqueChannel()));
    }
    private ChannelView wechatChannel() {
        boolean enabled = env.getProperty("feige.v2.payment.wechat.enabled", Boolean.class, Boolean.FALSE);
        List<FieldView> fields = new ArrayList<>();
        fields.add(text("WECHAT_APP_ID", "小程序/商户 AppID",
                "feige.v2.payment.wechat.app-id", 4));
        // 微信登陆与内容安全机审读的是另一套凭据（feige.v2.identity.wechat.*），
        // 不与支付侧 WECHAT_APP_SECRET 同键——填了 WECHAT_APP_SECRET 并不会把登陆打开。
        fields.add(text("FEIGE_V2_IDENTITY_WECHAT_APP_ID", "小程序 AppID（微信登陆/内容安全机审）",
                "feige.v2.identity.wechat.app-id", 4));
        fields.add(secret("FEIGE_V2_IDENTITY_WECHAT_APP_SECRET", "小程序 AppSecret（微信登陆/内容安全机审）",
                "feige.v2.identity.wechat.app-secret"));
        fields.add(text("WECHAT_MCH_ID", "商户号 mchId",
                "feige.v2.payment.wechat.merchant-id", 4));
        fields.add(secret("WECHAT_API_V3_KEY", "APIv3 密钥（回调验签/解密）",
                "feige.v2.payment.wechat.api-v3-key"));
        fields.add(text("WECHAT_MCH_SERIAL_NO", "商户证书序列号",
                "feige.v2.payment.wechat.certificate-serial", 6));
        fields.add(secret("WECHAT_MERCHANT_PRIVATE_KEY_PEM", "商户私钥（内联 PEM）",
                "feige.v2.payment.wechat.merchant-private-key"));
        fields.add(secret("WECHAT_PLATFORM_CERT_PEM", "微信平台证书（内联 PEM）",
                "feige.v2.payment.wechat.platform-certificate"));
        fields.add(text("PAYMENT_CALLBACK_IP_WHITELIST", "回调来源 IP 白名单（可选，逗号分隔）",
                "feige.v2.payment.callback-ip-whitelist", 0));
        List<RoutingView> routing = new ArrayList<>();
        for (Map.Entry<Long, String> entry : bindMapLongString("feige.v2.payment.wechat.tenant-merchants")
                .entrySet()) {
            routing.add(new RoutingView("tenant=" + entry.getKey(), maskTail(entry.getValue(), 4)));
        }
        List<CallbackView> callbacks = List.of(
                new CallbackView("支付结果通知", orBlank(env.getProperty("feige.v2.payment.wechat.notify-url"))),
                new CallbackView("退款结果通知", orBlank(env.getProperty("feige.v2.payment.wechat.refund-notify-url"))));
        return new ChannelView(
                AdminStateVocabulary.requireEmitted("PaymentChannelSettings.channel", "WECHAT"),
                "微信支付", enabled, fields, routing, callbacks);
    }

    private ChannelView tianqueChannel() {
        boolean enabled = env.getProperty("feige.v2.payment.tianque.enabled", Boolean.class, Boolean.FALSE);
        boolean paas = "paas".equals(orBlank(env.getProperty("feige.v2.payment.tianque.protocol")));
        List<FieldView> fields = new ArrayList<>();
        List<RoutingView> routing = new ArrayList<>();
        String label;
        if (paas) {
            // PaaS 开放平台（RSA 通用报文）：出站下单/查询/退款 + 平台公钥回调验签。
            label = "随行付/天阙 PaaS（统一下单/退款/回调全量）";
            fields.add(text("TIANQUE_PROTOCOL", "协议（paas=开放平台，legacy-md5=历史协议）",
                    "feige.v2.payment.tianque.protocol", 0));
            fields.add(text("TIANQUE_ORG_ID", "机构编号 orgId",
                    "feige.v2.payment.tianque.org-id", 4));
            fields.add(text("TIANQUE_GATEWAY_URL", "开放平台网关地址（https 公网）",
                    "feige.v2.payment.tianque.gateway-url", 0));
            fields.add(text("TIANQUE_APPID", "小程序 AppID（下单 subAppid）",
                    "feige.v2.payment.tianque.appid", 4));
            fields.add(text("TIANQUE_NOTIFY_URL", "支付结果通知地址",
                    "feige.v2.payment.tianque.notify-url", 0));
            fields.add(secret("TIANQUE_MERCHANT_PRIVATE_KEY_PEM", "商户 RSA 私钥（PKCS#8 内联 PEM）",
                    "feige.v2.payment.tianque.merchant-private-key"));
            fields.add(secret("TIANQUE_PLATFORM_PUBLIC_KEY_PEM", "天阙平台 RSA 公钥（X.509 内联 PEM）",
                    "feige.v2.payment.tianque.platform-public-key"));
            // PaaS 回调报文自带 mno：归属按天阙侧 merchant-tenants 反查；正向路由是
            // tenant-merchants（一个学校一个天阙商户号）。
            for (Map.Entry<Long, String> entry : bindMapLongString("feige.v2.payment.tianque.tenant-merchants")
                    .entrySet()) {
                routing.add(new RoutingView("tenant=" + entry.getKey(), maskTail(entry.getValue(), 4)));
            }
            for (Map.Entry<Long, com.feige.v2.money.domain.payment.PaymentChannel> entry
                    : Binder.get(env).bind("feige.v2.payment.tenant-channels",
                            Bindable.mapOf(Long.class, com.feige.v2.money.domain.payment.PaymentChannel.class))
                            .orElse(Map.of()).entrySet()) {
                routing.add(new RoutingView("tenant-channel=" + entry.getKey(), entry.getValue().name()));
            }
        } else {
            label = "随行付/天阙（历史聚合渠道，仅回调半区；出站请切 protocol=paas）";
            fields.add(text("TIANQUE_PROTOCOL", "协议（paas=开放平台，legacy-md5=历史协议）",
                    "feige.v2.payment.tianque.protocol", 0));
            fields.add(text("TIANQUE_MCH_ID", "天阙（随行付）商户号",
                    "feige.v2.payment.tianque.merchant-id", 4));
            fields.add(secret("TIANQUE_MCH_KEY", "天阙商户密钥（MD5 历史协议）",
                    "feige.v2.payment.tianque.merchant-key"));
            // 历史协议回调报文没有商户号字段：归属靠 wechat.merchant-tenants 反查。
            for (Map.Entry<String, Long> entry : bindMapStringLong("feige.v2.payment.wechat.merchant-tenants")
                    .entrySet()) {
                routing.add(new RoutingView("merchant=" + maskTail(entry.getKey(), 4), String.valueOf(entry.getValue())));
            }
        }
        return new ChannelView(
                AdminStateVocabulary.requireEmitted("PaymentChannelSettings.channel", "TIANQUE"),
                label, enabled, fields, routing,
                List.of(new CallbackView("支付结果通知", "/api/v2/callbacks/tianque/pay")));
    }

    // ------------------------------------------------------------------ 私有

    private FieldView text(String envKey, String label, String propertyKey, int tail) {
        String value = env.getProperty(propertyKey);
        return new FieldView(envKey, label, present(value), maskTail(value, tail));
    }

    private FieldView secret(String envKey, String label, String propertyKey) {
        String value = env.getProperty(propertyKey);
        return new FieldView(envKey, label, present(value), null);
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    /** 只露尾缀用于人工核对"配的是不是那个商户号"，本体永不出服务器；密钥类不露（tail=0/null）。 */
    private static String maskTail(String value, int tail) {
        if (!present(value) || tail <= 0) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() <= tail) {
            return "****";
        }
        return "****" + trimmed.substring(trimmed.length() - tail);
    }

    private static String orBlank(String value) {
        return value == null ? "" : value;
    }

    private Map<Long, String> bindMapLongString(String prefix) {
        return Binder.get(env).bind(prefix, Bindable.mapOf(Long.class, String.class))
                .orElse(Map.of());
    }

    private Map<String, Long> bindMapStringLong(String prefix) {
        return Binder.get(env).bind(prefix, Bindable.mapOf(String.class, Long.class))
                .orElse(Map.of());
    }

    // ------------------------------------------------------------------ 视图

    public record PaymentChannelsView(List<ChannelView> items) {
    }

    public record ChannelView(String channel, String label, boolean enabled, List<FieldView> fields,
                              List<RoutingView> merchantRouting, List<CallbackView> callbacks) {

        /** configured=false 的 envKey 列表：页面按它渲染"缺失清单"，不重算第二份口径。 */
        public List<String> missingFields() {
            List<String> missing = new ArrayList<>();
            for (FieldView field : fields) {
                if (!field.configured()) {
                    missing.add(field.envKey());
                }
            }
            return List.copyOf(missing);
        }
    }

    /** @param maskedValue 只露尾缀（如 ****1a2b）；密钥类恒为 null */
    public record FieldView(String envKey, String label, boolean configured, String maskedValue) {
    }

    public record RoutingView(String scope, String valueMasked) {
    }

    public record CallbackView(String label, String url) {
    }
}
