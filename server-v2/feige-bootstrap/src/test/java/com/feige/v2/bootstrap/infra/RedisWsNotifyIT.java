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
