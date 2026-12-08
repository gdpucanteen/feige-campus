package com.feige.v2.bootstrap.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import com.feige.v2.bootstrap.e2e.V2E2EContainers;
import com.feige.v2.infrastructure.notify.RedisWsNotificationChannelAdapter;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationDelivery;

/**
 * WS 通知渠道在<b>真 Redis</b> 上的跨副本扇出验证：deliver 发布到
 * {@code feige.v2.ws.notify.<tenantId>}，订阅侧（等价于各副本的 WS 网关）收到可解析负载。
 * Redis 不可达时失败分类为可重试（进渠道重试任务）由单测覆盖，此处只证真扇出。
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("真 Redis：WS 通知渠道跨副本扇出")
class RedisWsNotifyIT {

    private LettuceConnectionFactory connectionFactory;
    private RedisMessageListenerContainer listenerContainer;
    private StringRedisTemplate redis;
    private final BlockingQueue<byte[]> received = new LinkedBlockingQueue<>();

    @BeforeAll
    void start() throws Exception {
        V2E2EContainers.REDIS.start();
        connectionFactory = new LettuceConnectionFactory(
                V2E2EContainers.REDIS.getHost(), V2E2EContainers.REDIS.getMappedPort(6379));
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
        redis.afterPropertiesSet();
        listenerContainer = new RedisMessageListenerContainer();
        listenerContainer.setConnectionFactory(connectionFactory);
        listenerContainer.afterPropertiesSet();
        listenerContainer.start();
        listenerContainer.addMessageListener((message, pattern) -> received.add(message.getBody()),
                new ChannelTopic(RedisWsNotificationChannelAdapter.CHANNEL_PREFIX + "7"));
    }

    @AfterAll
    void stop() throws Exception {
        listenerContainer.stop();
        listenerContainer.destroy();
        connectionFactory.stop();
    }

    @Test
    void chatFanoutRecordsOnlyTheReceivingReplicaSuccessfulWrites() throws Exception {
        var time = com.feige.v2.kernel.time.TimeProvider.system();
        var senderId = PublicId.random();
        var receiverId = PublicId.random();
        var peer = PublicId.random();
        var conversation = PublicId.random();
        try (var sending = new com.feige.v2.infrastructure.realtime.InMemoryRealtimeDelivery(senderId, time);
             var receiving = new com.feige.v2.infrastructure.realtime.InMemoryRealtimeDelivery(receiverId, time)) {
            var written = new LinkedBlockingQueue<PublicId>();
            var marked = new LinkedBlockingQueue<PublicId>();
            receiving.onDelivered(receipt -> marked.add(receipt.messageId()));
            var subscriber = new com.feige.v2.infrastructure.realtime.RedisChatFanoutSubscriber(receiving);
            var publisher = new com.feige.v2.infrastructure.realtime.RedisChatFanoutPublisher(sending, redis);
            var channel = new ChannelTopic(com.feige.v2.infrastructure.realtime.RedisChatFanoutPublisher.CHANNEL);
            listenerContainer.addMessageListener(subscriber, channel);
            try {
                var first = PublicId.random();
                var second = PublicId.random();
                var now = Instant.now();
                receiving.registerSession(new com.feige.v2.social.domain.RealtimeRouteToken(peer, receiverId, 1,
                        now, now.plusSeconds(300)), payload -> {
                            written.add(payload.messageId());
                            return payload.messageId().equals(first);
                        });
                for (var id : java.util.List.of(first, second)) {
                    var receipt = new com.feige.v2.social.port.RealtimeDeliveryPort.Receipt(peer, conversation,
                            id, "{\"kind\":\"TEXT\"}", id.value());
                    assertThat(publisher.deliver(receipt).outcome())
                            .isEqualTo(com.feige.v2.social.port.RealtimeDeliveryPort.Outcome.ROUTED_REMOTE);
                    assertThat(written.poll(5, TimeUnit.SECONDS)).isEqualTo(id);
                }
                assertThat(marked.poll(5, TimeUnit.SECONDS)).isEqualTo(first);
                assertThat(marked.poll(100, TimeUnit.MILLISECONDS)).isNull();
                receiving.registerSession(new com.feige.v2.social.domain.RealtimeRouteToken(peer, receiverId, 2,
                        now, now.plusSeconds(300)), payload -> true);
                publisher.deliver(new com.feige.v2.social.port.RealtimeDeliveryPort.Receipt(peer, conversation,
                        second, "{\"kind\":\"TEXT\"}", second.value()));
                assertThat(marked.poll(5, TimeUnit.SECONDS)).isEqualTo(second);
            } finally {
                listenerContainer.removeMessageListener(subscriber);
            }
        }
    }

    @Test
    @DisplayName("deliver → 订阅侧收到同租户频道上的完整通知负载")
    void deliverFansOutToSubscriber() throws Exception {
        NotificationDelivery delivery = new NotificationDelivery(PublicId.random(), 7L, PublicId.random(),
                NotificationDelivery.Channel.WEBSOCKET, "assignment_due", "作业提醒", "高数作业今天截止",
                null, false, null, null, "trace-ws-it", Instant.now());
        new RedisWsNotificationChannelAdapter(redis).deliver(delivery);

        byte[] payload = received.poll(10, TimeUnit.SECONDS);
        assertThat(payload).isNotNull();
        String text = new String(payload, java.nio.charset.StandardCharsets.UTF_8);
        assertThat(text)
                .contains(delivery.notificationId().value())
                .contains("\"kind\":\"assignment_due\"")
                .contains("\"body\":\"高数作业今天截止\"")
                .contains("\"traceId\":\"trace-ws-it\"");
    }

    @Test
    @DisplayName("渠道号契约：WS 渠道（失败分类语义由 NotificationChannelAdapterTest 对照）")
    void channelContractHolds() {
        assertThat(new RedisWsNotificationChannelAdapter(redis).channel())
                .isEqualTo(NotificationDelivery.Channel.WEBSOCKET);
    }
}
