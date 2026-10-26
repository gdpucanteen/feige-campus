package com.feige.v2.infrastructure.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.social.domain.RealtimeRouteToken;
import com.feige.v2.social.port.RealtimeDeliveryPort;

/**
 * WS 通知扇出的发布↔订阅<b>往返契约</b>（fullaudit-20261006 D-FA-002）：
 * 发布侧 {@link RedisWsNotificationChannelAdapter} 的 JSON 形状与订阅侧
 * {@link RedisWsNotifySubscriber} 的解析必须逐字段对齐——两侧各自改动而形状漂移时，
 * 扇出报文会在每个副本上静默解析失败。用例：真适配器发布（捕获 pub/sub 字节）→
 * 真订阅者消费 → 断言收件人/通知 ID/负载原文完整落进本地投递。
 */
class RedisWsNotifySubscriberTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final List<RealtimeDeliveryPort.Receipt> delivered = new CopyOnWriteArrayList<>();
    private final RealtimeDeliveryPort.Outcome[] nextOutcome = {
            RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL};

    private final RedisWsNotificationChannelAdapter adapter = new RedisWsNotificationChannelAdapter(redis);
    private final RedisWsNotifySubscriber subscriber = new RedisWsNotifySubscriber(new RealtimeDeliveryPort() {

        @Override
        public Result deliver(Receipt receipt) {
            delivered.add(receipt);
            return new Result(nextOutcome[0], null, null);
        }

        @Override
        public boolean replaceDelivered(Receipt receipt) {
            return false;
        }

        @Override
        public void registerRoute(RealtimeRouteToken token) {
            throw new UnsupportedOperationException("本用例不驱动路由注册");
        }

        @Override
        public void renewRoute(PublicId recipientId, long sessionGeneration, java.time.Instant now,
                               java.time.Duration ttl) {
            throw new UnsupportedOperationException("本用例不驱动路由续期");
        }

        @Override
        public RealtimeDeliveryPort.Outcome planFor(PublicId recipientId) {
            return RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED;
        }

        @Override
        public java.util.Optional<RealtimeRouteToken> routeOf(PublicId recipientId) {
            return java.util.Optional.empty();
        }
    });

    private String publish(NotificationDelivery delivery) throws Exception {
        List<String> captured = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            captured.add((String) invocation.getArgument(1));
            return null;
        }).when(redis).convertAndSend(anyString(), anyString());
        adapter.deliver(delivery);
        return captured.get(0);
    }

    private NotificationDelivery delivery(PublicId notificationId, PublicId recipientId) {
        return new NotificationDelivery(notificationId, 71L, recipientId,
                NotificationDelivery.Channel.WEBSOCKET, "direct_message", "新私信", "你有一条新私信",
                null, false, null, null, "trace-ws-notify", Instant.parse("2026-10-06T08:00:00Z"));
    }

    @Test
    @DisplayName("往返：适配器发布 → 订阅侧解析 → 本地投递收到收件人/通知 ID/负载原文")
    void roundTripPublishesAndDeliversLocally() throws Exception {
        PublicId notificationId = PublicId.random();
        PublicId recipientId = PublicId.random();
        String json = publish(delivery(notificationId, recipientId));

        subscriber.onMessage(new DefaultMessage(
                (RedisWsNotificationChannelAdapter.CHANNEL_PREFIX + "71").getBytes(), json.getBytes()), null);

        assertThat(delivered).hasSize(1);
        RealtimeDeliveryPort.Receipt receipt = delivered.get(0);
        assertThat(receipt.recipientId()).isEqualTo(recipientId);
        assertThat(receipt.messageId()).as("messageId 用通知 ID，客户端按它去重").isEqualTo(notificationId);
        assertThat(receipt.eventId()).isEqualTo(notificationId.value());
        assertThat(receipt.payloadText()).as("负载原文透传给客户端").contains("direct_message").contains("新私信");
    }

    @Test
    @DisplayName("收件人不在本副本（OFFLINE_QUEUED）：静默不投是正确语义，不抛错不重试")
    void offlineRecipientIsSilentlyDropped() throws Exception {
        PublicId notificationId = PublicId.random();
        String json = publish(delivery(notificationId, PublicId.random()));
        nextOutcome[0] = RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED;

        assertThatCode(() -> subscriber.onMessage(new DefaultMessage(
                RedisWsNotificationChannelAdapter.CHANNEL_PREFIX.getBytes(), json.getBytes()), null))
                .doesNotThrowAnyException();
        assertThat(delivered).hasSize(1);
    }

    @Test
    @DisplayName("坏报文（非 JSON/缺字段）：按坏报文丢弃并记日志，绝不向上抛")
    void malformedPayloadIsDroppedNotThrown() {
        assertThatCode(() -> subscriber.onMessage(new DefaultMessage(
                "channel".getBytes(), "not-json-at-all".getBytes()), null)).doesNotThrowAnyException();
        assertThatCode(() -> subscriber.onMessage(new DefaultMessage(
                "channel".getBytes(), "{\"tenantId\":71}".getBytes()), null)).doesNotThrowAnyException();

        assertThat(delivered).isEmpty();
    }
}
