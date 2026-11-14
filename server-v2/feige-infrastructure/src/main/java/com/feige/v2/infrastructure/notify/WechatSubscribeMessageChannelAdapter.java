package com.feige.v2.infrastructure.notify;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.port.WechatBindingRepository;
import com.feige.v2.infrastructure.db.platform.JooqNotificationChannelConfigRepository;
import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.infrastructure.identity.WxOfficialWechatGateway;
import com.feige.v2.infrastructure.observability.AdapterMetrics;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.NotificationChannelConfigPort;
import com.feige.v2.platform.port.NotificationChannelGateway;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 微信小程序订阅消息渠道（{@code cgi-bin/message/subscribe/send}）。
 *
 * <p><b>这是渠道实现，不是"已接通微信"的宣告</b>：模板 ID 按 {@code delivery.kind()} 从
 * {@link NotificationChannelConfigPort}（V111 {@code notification_channel_config} 表）读取；
 * 未配置模板 ID 时，{@link #deliver} 对该 kind 抛非重试 {@link ChannelException}，
 * 由 {@code NotificationApplicationService} 降级为仅站内信——绝不伪装成功。
 *
 * <p>legacy 兜底：DB 无该行时，回落到 {@code feige.v2.notification.wechat.templates.*}
 * （application.yml）按 kind 小写查模板 ID。新部署以 DB 配置为准。
 *
 * <p>跳转 page：优先用 {@link NotificationDelivery#route()}（事件处理器按目标拼好的具体路径，
 * 如 {@code /v2/pages-trade/errand-order/index?id=xxx}，必须是 V2 注册页——NT-06）；route 为空时用配置表的
 * {@code route_template} 渲染（{@code {id}} 占位符）；再为空回落到装配的 {@code defaultPage}。
 *
 * <p>openid 从 {@link WechatBindingRepository} 查（V56 {@code wechat_binding} 表）：
 * 收件人若未走过微信小程序登录（H5 账密注册用户），查不到 openid，渠道抛非重试异常——
 * 这类用户本就收不到微信订阅消息，降级站内信是正确行为。
 *
 * <p>access_token 复用 {@link WxOfficialWechatGateway#getAccessToken()}（同进程同 appid/secret）。
 *
 * <p>errcode 分类（微信公众平台文档）：
 * <ul>
 *   <li>{@code 0}：成功；</li>
 *   <li>{@code 40001 / 42001}：access_token 失效/过期 → 可重试；</li>
 *   <li>{@code 43101}：用户已取消订阅 → 不可重试；</li>
 *   <li>{@code 40003 / 47003}：openid 无效 / 模板参数错误 → 不可重试；</li>
 *   <li>其余：可重试。</li>
 * </ul>
 */
public final class WechatSubscribeMessageChannelAdapter implements NotificationChannelGateway {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String SUBSCRIBE_SEND_URL =
            "https://api.weixin.qq.com/cgi-bin/message/subscribe/send?access_token=";

    private final HttpTransport transport;
    private final WxOfficialWechatGateway wechatGateway;
    private final WechatBindingRepository bindings;
    /** kind → 微信公众平台申请到的模板 ID（legacy yml 兜底；DB 配置优先）。 */
    private final Map<String, String> templates;
    /** 点击模板消息后跳转的小程序页面（最终兜底）。 */
    private final String defaultPage;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final AdapterMetrics metrics;
    /** V111 渠道配置端口；null = 未装配（测试用），此时只走 legacy yml 模板。 */
    private final NotificationChannelConfigPort channelConfig;

    public WechatSubscribeMessageChannelAdapter(HttpTransport transport,
                                                WxOfficialWechatGateway wechatGateway,
                                                WechatBindingRepository bindings,
                                                Map<String, String> templates,
                                                String defaultPage,
                                                Duration connectTimeout,
                                                Duration readTimeout,
                                                AdapterMetrics metrics) {
        this(transport, wechatGateway, bindings, templates, defaultPage, connectTimeout, readTimeout,
                metrics, null);
    }

    public WechatSubscribeMessageChannelAdapter(HttpTransport transport,
                                                WxOfficialWechatGateway wechatGateway,
                                                WechatBindingRepository bindings,
                                                Map<String, String> templates,
                                                String defaultPage,
                                                Duration connectTimeout,
                                                Duration readTimeout,
                                                AdapterMetrics metrics,
                                                NotificationChannelConfigPort channelConfig) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.wechatGateway = Objects.requireNonNull(wechatGateway, "wechatGateway");
        this.bindings = Objects.requireNonNull(bindings, "bindings");
        this.templates = templates == null ? Map.of() : Map.copyOf(templates);
        this.defaultPage = defaultPage == null || defaultPage.isBlank() ? "pages/index/index" : defaultPage.trim();
        this.connectTimeout = Objects.requireNonNull(connectTimeout, "connectTimeout");
        this.readTimeout = Objects.requireNonNull(readTimeout, "readTimeout");
        this.metrics = metrics == null ? AdapterMetrics.noop() : metrics;
        this.channelConfig = channelConfig;
    }

    @Override
    public NotificationDelivery.Channel channel() {
        return NotificationDelivery.Channel.WECHAT_SUBSCRIBE;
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
            metrics.onCall("wechat-subscribe", "deliver", "ok", elapsedMs(started));
        } catch (ChannelException ex) {
            metrics.onCall("wechat-subscribe", "deliver", ex.retryable() ? "retryable" : "dropped",
                    elapsedMs(started));
            throw ex;
        }
    }

    private void doDeliver(NotificationDelivery delivery) throws ChannelException {
        // 0) 渠道开关：管理端在 notification_channel_config 里把 subscribe 关掉 = 该 kind 不发订阅消息
        NotificationChannelConfigPort.ConfigView config = channelConfig == null
                ? null : channelConfig.findByKind(delivery.kind()).orElse(null);
        if (config != null && !config.flags().subscribe()) {
            throw new ChannelException("订阅消息渠道已被管理端关闭 kind=" + delivery.kind()
                    + "（notification_channel_config.channel_flags.subscribe=false），降级站内信", false);
        }

        // 1) 模板 ID：DB 配置优先，legacy yml 兜底；都没有 = 显式 fail-closed（非重试，降级站内信）
        String templateId = config == null ? null : config.subscribeTemplateId();
        if (templateId == null || templateId.isBlank()) {
            templateId = legacyTemplateId(delivery.kind());
        }
        if (templateId == null || templateId.isBlank()) {
            throw new ChannelException("微信订阅消息模板未配置 kind=" + delivery.kind()
                    + "，请在微信公众平台申请模板后填入 notification_channel_config.subscribe_template_id"
                    + "（或 feige.v2.notification.wechat.templates." + delivery.kind().toLowerCase() + "）",
                    false);
        }

        // 2) openid：从绑定表现取，用户未绑微信（H5 账密注册）= 非重试，降级站内信
        Optional<WechatBindingRepository.WechatBindingView> binding =
                bindings.findByAccount(delivery.tenantId(), delivery.recipientId());
        if (binding.isEmpty()) {
            throw new ChannelException("收件人 " + delivery.recipientId().value()
                    + " 未绑定微信 openid，无法下发订阅消息", false);
        }
        String openid = binding.get().openid();

        // 3) access_token：复用身份域网关（同 appid/secret）
        String accessToken;
        try {
            accessToken = wechatGateway.getAccessToken();
        } catch (RuntimeException ex) {
            throw new ChannelException("微信 access_token 获取失败", ex, true);
        }

        // 4) 组装订阅消息负载：touser/template_id/page/data
        String page = resolvePage(delivery, config);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("touser", openid);
        payload.put("template_id", templateId);
        payload.put("page", page);
        payload.put("lang", "zh_CN");
        payload.put("data", templateData(delivery, config));

        byte[] body;
        try {
            body = MAPPER.writeValueAsBytes(payload);
        } catch (tools.jackson.core.JacksonException encodingFailure) {
            throw new ChannelException("微信订阅消息负载序列化失败", encodingFailure, false);
        }

        // 5) POST 到微信 API
        JsonNode response;
        try {
            HttpTransport.Response http = transport.send(new HttpTransport.Request(
                    "POST", SUBSCRIBE_SEND_URL + urlEncode(accessToken),
                    Map.of("Content-Type", "application/json"), body, connectTimeout, readTimeout));
            response = MAPPER.readTree(http.body());
        } catch (IOException networkFailure) {
            throw new ChannelException("微信订阅消息网络失败 notificationId=" + delivery.notificationId(),
                    networkFailure, true);
        } catch (tools.jackson.core.JacksonException parseFailure) {
            throw new ChannelException("微信订阅消息响应解析失败", parseFailure, true);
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
            throw new ChannelException("用户已取消订阅（" + errcode + "），不再下发", false);
        }
        if (errcode == 40003 || errcode == 47003 || errcode == 40037) {
            throw new ChannelException("微信订阅消息配置错误（" + errcode + " " + errmsg + "），"
                    + "请检查模板 ID 与 data 字段名", false);
        }
        throw new ChannelException("微信订阅消息被拒 errcode=" + errcode + " " + errmsg, true);
    }

    /** legacy yml 模板查找：先按 kind 原样，再按 kind 小写（兼容历史 trade/social 键）。 */
    private String legacyTemplateId(String kind) {
        String direct = templates.get(kind);
        if (direct != null && !direct.isBlank()) {
            return direct;
        }
        return templates.get(kind == null ? null : kind.toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * 跳转 page 解析：事件自带 route（具体路径，含 id）> 配置 route_template 渲染 > 装配 defaultPage。
     *
     * <p>抽成包内静态方法是为了能直接单测"历史行带占位符时回落默认页"这条分支——它一旦错，
     * 用户点开通知看到的就是 {@code ?id=} 这种坏链接，而发送本身是成功的。
     */
    static String pageOf(String deliveryRoute, NotificationChannelConfigPort.ConfigView config,
                         String defaultPage) {
        if (deliveryRoute != null && !deliveryRoute.isBlank()) {
            return deliveryRoute;
        }
        if (config != null && config.routeTemplate() != null && !config.routeTemplate().isBlank()
                && config.routeTemplate().indexOf('{') < 0) {
            // delivery 不携 targetId；{id} 占位符渲染为空（事件未给 route 的兜底场景）。
            // 历史行可能已存了带占位符的模板（写入侧 2026-11-07 起已拒绝）：这种模板渲染出来是坏链接，
            // 直接跳过、退回装配默认页，而不是把用户导到一个 id 为空的页面。
            return JooqNotificationChannelConfigRepository.renderRouteTemplate(config.routeTemplate(), null);
        }
        return defaultPage;
    }

    private String resolvePage(NotificationDelivery delivery, NotificationChannelConfigPort.ConfigView config) {
        return pageOf(delivery.route(), config, defaultPage);
    }

    /**
     * 模板 data：字段名取配置表 field_mapping（默认 thing1=标题/thing2=正文）。
     * body 截断到 20 字符以内（微信 thing 字段长度限制）。
     */
    private static Map<String, Object> templateData(NotificationDelivery delivery,
                                                    NotificationChannelConfigPort.ConfigView config) {
        String titleField = config == null ? "thing1" : config.fieldMapping().titleField();
        String bodyField = config == null ? "thing2" : config.fieldMapping().bodyField();
        Map<String, Object> data = new LinkedHashMap<>();
        // P2：title 同受微信 thing 字段 20 字符上限约束（运营推送标题上限 120，直传必 47003
        // 且被归为"配置错误"误导排查）——与 body 同规则截断。
        String title = delivery.title() == null ? "" : delivery.title();
        data.put(titleField, Map.of("value", title.length() > 20 ? title.substring(0, 20) : title));
        String body = delivery.body() == null || delivery.body().isBlank()
                ? delivery.title()
                : delivery.body();
        data.put(bodyField, Map.of("value", body.length() > 20 ? body.substring(0, 20) : body));
        return data;
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private static String urlEncode(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
