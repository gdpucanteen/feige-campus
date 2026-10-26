package com.feige.v2.infrastructure.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.NotificationChannelGateway;

/**
 * 通知渠道适配器单测：错误分类语义（2xx 成功 / 4xx 不可重试 / 限流与网络故障可重试）
 * 与 WS 渠道的 Redis 频道契约。短重试边界由 ResilientHttpTest 覆盖，此处不重复。
 */
class NotificationChannelAdapterTest {

    private static NotificationDelivery delivery(NotificationDelivery.Channel channel) {
        return new NotificationDelivery(PublicId.random(), 7L, PublicId.random(), channel, "assignment_due",
                "作业提醒", "高数作业今天截止", null, false, "device-token-1", "+8613800000000",
                "trace-1", Instant.parse("2026-09-21T00:00:00Z"));
    }

    /** 捕获请求并按脚本应答的假传输。 */
    private static final class CapturingTransport implements HttpTransport {

        HttpTransport.Request lastRequest;
        final AtomicInteger calls = new AtomicInteger();
        HttpTransport.Response next = new HttpTransport.Response(200, Map.of(), new byte[0]);

        @Override
        public Response send(Request request) throws IOException {
            calls.incrementAndGet();
            this.lastRequest = request;
            if (next.status() == 599) {
                throw new IOException("connection reset");
            }
            return next;
        }

        String bodyText() {
            return new String(lastRequest.body(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @DisplayName("SMS：2xx 成功；负载带服务端取到的手机号，绝不接受客户端值")
    void smsDeliversWithServerDerivedPhone() throws NotificationChannelGateway.ChannelException {
        CapturingTransport transport = new CapturingTransport();

        new HttpNotificationChannelAdapter.Sms(transport, "http://sms-provider/send",
                "X-Api-Key", "secret", Duration.ofSeconds(1), Duration.ofSeconds(2), null)
                .deliver(delivery(NotificationDelivery.Channel.SMS));

        assertThat(transport.lastRequest.headers().get("X-Api-Key")).isEqualTo("secret");
        assertThat(transport.bodyText())
                .contains("+8613800000000")
                .contains("作业提醒")
                .contains("trace-1");
    }

    @Test
    @DisplayName("SMS：400 类拒绝 → 不可重试（直接降级站内信，不进重试任务）")
    void smsRejectsAreNonRetryable() {
        CapturingTransport transport = new CapturingTransport();
        transport.next = new HttpTransport.Response(400, Map.of(), new byte[0]);
        NotificationChannelGateway.ChannelException failure = catchThrowableOfType(
                () -> new HttpNotificationChannelAdapter.Sms(transport, "http://sms-provider/send",
                        "X-Api-Key", "secret", Duration.ofSeconds(1), Duration.ofSeconds(2), null)
                        .deliver(delivery(NotificationDelivery.Channel.SMS)),
                NotificationChannelGateway.ChannelException.class);
        assertThat(failure.retryable()).isFalse();
        assertThat(transport.calls.get()).isEqualTo(1); // 4xx 不重试
    }

    @Test
    @DisplayName("SMS：5xx 重试耗尽 → 可重试（进 notification.channelRetry 任务）")
    void smsTransientFailuresAreRetryable() {
        CapturingTransport transport = new CapturingTransport();
        transport.next = new HttpTransport.Response(503, Map.of(), new byte[0]);
        NotificationChannelGateway.ChannelException failure = catchThrowableOfType(
                () -> new HttpNotificationChannelAdapter.Sms(transport, "http://sms-provider/send",
                        "X-Api-Key", "secret", Duration.ofMillis(1), Duration.ofMillis(1), null)
                        .deliver(delivery(NotificationDelivery.Channel.SMS)),
                NotificationChannelGateway.ChannelException.class);
        assertThat(failure.retryable()).isTrue();
        assertThat(transport.calls.get()).isGreaterThanOrEqualTo(2); // 有限重试发生过
    }

    @Test
    @DisplayName("网络故障（IOException）→ 可重试 ChannelException")
    void ioFailureBecomesRetryableChannelException() {
        CapturingTransport transport = new CapturingTransport();
        transport.next = new HttpTransport.Response(599, Map.of(), new byte[0]);
        NotificationChannelGateway.ChannelException failure = catchThrowableOfType(
                () -> new HttpNotificationChannelAdapter.Push(transport, "http://push-provider/send",
                        "Authorization", "Bearer tok", Duration.ofMillis(1), Duration.ofMillis(1), null)
                        .deliver(delivery(NotificationDelivery.Channel.PUSH)),
                NotificationChannelGateway.ChannelException.class);
        assertThat(failure.retryable()).isTrue();
    }

    @Test
    @DisplayName("PUSH：目标设备令牌取 payloadToken，渠道号 PUSH，鉴权头随配置")
    void pushDeliversToDeviceToken() throws NotificationChannelGateway.ChannelException {
        CapturingTransport transport = new CapturingTransport();

        HttpNotificationChannelAdapter.Push push = new HttpNotificationChannelAdapter.Push(transport,
                "http://push-provider/send", "Authorization", "Bearer tok",
                Duration.ofSeconds(1), Duration.ofSeconds(2), null);
        assertThat(push.channel()).isEqualTo(NotificationDelivery.Channel.PUSH);
        push.deliver(delivery(NotificationDelivery.Channel.PUSH));
        assertThat(transport.bodyText()).contains("device-token-1");
        assertThat(transport.lastRequest.headers().get("Authorization")).isEqualTo("Bearer tok");
    }

    @Test
    @DisplayName("WS 渠道：发布到 feige.v2.ws.notify.<tenantId>，负载可解析")
    void websocketPublishesToTenantChannel() throws NotificationChannelGateway.ChannelException {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);

        new RedisWsNotificationChannelAdapter(redis).deliver(delivery(NotificationDelivery.Channel.WEBSOCKET));

        verify(redis).convertAndSend(eq(RedisWsNotificationChannelAdapter.CHANNEL_PREFIX + "7"), payload.capture());
        assertThat(payload.getValue())
                .contains("\"kind\":\"assignment_due\"")
                .contains("\"masked\":false");
    }

    @Test
    @DisplayName("WS 渠道：Redis 不可达 → 可重试 ChannelException")
    void websocketFailureIsRetryable() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.convertAndSend(anyString(), anyString()))
                .thenThrow(new RedisConnectionFailureException("down"));
        NotificationChannelGateway.ChannelException failure = catchThrowableOfType(
                () -> new RedisWsNotificationChannelAdapter(redis)
                        .deliver(delivery(NotificationDelivery.Channel.WEBSOCKET)),
                NotificationChannelGateway.ChannelException.class);
        assertThat(failure.retryable()).isTrue();
    }
}
