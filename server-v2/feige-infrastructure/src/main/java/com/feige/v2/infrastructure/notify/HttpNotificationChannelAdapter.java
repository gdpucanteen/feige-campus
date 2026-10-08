package com.feige.v2.infrastructure.notify;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import tools.jackson.databind.json.JsonMapper;
import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.infrastructure.http.ResilientHttp;
import com.feige.v2.infrastructure.observability.AdapterMetrics;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.NotificationChannelGateway;

/**
 * HTTP 通知渠道（短信/推送）的共同骨架：一次 POST、2xx 即成功、4xx 不可重试、
 * 限流/5xx/网络故障可重试。
 *
 * <p><b>不在渠道内做长时间重试</b>：通知的重试语义归 {@code NotificationApplicationService}
 * 的 durable job（{@code notification.channelRetry}），渠道适配器只做单次投递 + 韧性执行器的
 * 短重试（同一请求的 429/5xx 抖动），然后把失败分类上抛——retryable 的进重试任务，
 * 不可重试的直接降级站内信。渠道内自旋重试会造成与任务平台的双重放大。
 *
 * <p>供应商中立：端点、鉴权头名与键值全部来自配置（deployment 注入），负载是本类拼的
 * JSON——不绑定任何一家短信/推送供应商的私有签名协议，接具体供应商时换的是配置与
 * 本类的 {@link #payloadOf}。
 */
public abstract class HttpNotificationChannelAdapter implements NotificationChannelGateway {

    private static final JsonMapper MAPPER = new JsonMapper();
    private static final Set<Integer> RETRY_STATUSES = Set.of(429, 500, 502, 503, 504);

    private final ResilientHttp http;
    private final String endpoint;
    private final Map<String, String> authHeaders;
    private final Duration connectTimeout;
    private final Duration readTimeout;

    private record Configuration(ResilientHttp http, String endpoint, Map<String, String> authHeaders,
                                 Duration connectTimeout, Duration readTimeout) {
    }

    protected HttpNotificationChannelAdapter(String componentName, HttpTransport transport, String endpoint,
                                             String authHeaderName,
                                             String authHeaderValue, Duration connectTimeout,
                                             Duration readTimeout, AdapterMetrics metrics) {
        ResilientHttp http = new ResilientHttp(Objects.requireNonNull(transport, "transport"), componentName,
                metrics == null ? AdapterMetrics.noop() : metrics);
        String trimmed = Objects.requireNonNull(endpoint, "endpoint").trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(component() + " 通知端点不能为空");
        }
        Map<String, String> authHeaders = authHeaderName == null || authHeaderName.isBlank() ? Map.of()
                : Map.of(authHeaderName.trim(), authHeaderValue == null ? "" : authHeaderValue.trim());
        Duration checkedConnectTimeout = Objects.requireNonNull(connectTimeout, "connectTimeout");
        Duration checkedReadTimeout = Objects.requireNonNull(readTimeout, "readTimeout");
        this.http = http;
        this.endpoint = trimmed;
        this.authHeaders = authHeaders;
        this.connectTimeout = checkedConnectTimeout;
        this.readTimeout = checkedReadTimeout;
    }

    /** 组件名：韧性执行器与指标维度（sms / push）。 */
    protected abstract String component();

    /** 渠道请求负载。实现必须从 delivery 取服务端派生的字段（手机号/设备令牌），不接受客户端值。 */
    protected abstract Map<String, Object> payloadOf(NotificationDelivery delivery);

    @Override
    public void deliver(NotificationDelivery delivery) throws ChannelException {
        Map<String, String> headers = new LinkedHashMap<>(authHeaders);
        headers.put("Content-Type", "application/json");
        byte[] body;
        try {
            body = MAPPER.writeValueAsBytes(payloadOf(delivery));
        } catch (tools.jackson.core.JacksonException encodingFailure) {
            // 负载形状是固定 Map：序列化失败说明形状被改，显式失败而不是静默丢通知
            throw new ChannelException(component() + " 负载序列化失败", encodingFailure, false);
        }
        try {
            HttpTransport.Response response = http.call(component() + "-deliver",
                    new HttpTransport.Request("POST", endpoint, headers, body, connectTimeout, readTimeout),
                    retryPolicy());
            if (response.status() >= 200 && response.status() < 300) {
                return;
            }
            // 走到这里的都是不可重试状态（可重试状态已由执行器消化）
            throw new ChannelException(component() + " 投递被拒绝 HTTP " + response.status()
                    + " notificationId=" + delivery.notificationId(), false);
        } catch (UncheckedIOException transportFailure) {
            throw new ChannelException(component() + " 投递网络失败 notificationId="
                    + delivery.notificationId(), transportFailure.getCause(), true);
        } catch (ResilientHttp.CircuitOpenException open) {
            throw new ChannelException(component() + " 熔断打开，投递快速失败", open, true);
        }
    }

    private static ResilientHttp.ErrorPolicy retryPolicy() {
        return new ResilientHttp.ErrorPolicy() {
            @Override public Set<Integer> retryStatuses() {
                return RETRY_STATUSES;
            }

            @Override public RuntimeException translate(HttpTransport.Response response) {
                return null;
            }
        };
    }

    /** 短信渠道：号码取 {@code phoneE164}（服务端从用户偏好端口解密取得）。 */
    public static final class Sms extends HttpNotificationChannelAdapter {

        public Sms(HttpTransport transport, String endpoint, String authHeaderName, String authHeaderValue,
                   Duration connectTimeout, Duration readTimeout, AdapterMetrics metrics) {
            super("sms", transport, endpoint, authHeaderName, authHeaderValue, connectTimeout, readTimeout, metrics);
        }

        @Override
        protected String component() {
            return "sms";
        }

        @Override
        public NotificationDelivery.Channel channel() {
            return NotificationDelivery.Channel.SMS;
        }

        @Override
        protected Map<String, Object> payloadOf(NotificationDelivery delivery) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("phone", delivery.phoneE164());
            payload.put("kind", delivery.kind());
            payload.put("title", delivery.title());
            payload.put("body", delivery.body());
            payload.put("masked", delivery.masked());
            payload.put("traceId", delivery.traceId());
            return payload;
        }
    }

    /** 推送渠道：设备令牌取 {@code payloadToken}（服务端签发的投递令牌）。 */
    public static final class Push extends HttpNotificationChannelAdapter {

        public Push(HttpTransport transport, String endpoint, String authHeaderName, String authHeaderValue,
                    Duration connectTimeout, Duration readTimeout, AdapterMetrics metrics) {
            super("push", transport, endpoint, authHeaderName, authHeaderValue, connectTimeout, readTimeout, metrics);
        }

        @Override
        protected String component() {
            return "push";
        }

        @Override
        public NotificationDelivery.Channel channel() {
            return NotificationDelivery.Channel.PUSH;
        }

        @Override
        protected Map<String, Object> payloadOf(NotificationDelivery delivery) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("deviceToken", delivery.payloadToken());
            payload.put("kind", delivery.kind());
            payload.put("title", delivery.title());
            payload.put("body", delivery.body());
            payload.put("masked", delivery.masked());
            payload.put("traceId", delivery.traceId());
            return payload;
        }
    }
}
