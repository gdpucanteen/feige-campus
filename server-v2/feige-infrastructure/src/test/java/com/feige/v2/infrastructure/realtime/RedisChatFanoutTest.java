package com.feige.v2.infrastructure.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.RealtimeRouteToken;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;

/**
 * 聊天跨副本扇出（IM 打磨 2026-10-24 R-1）的发布器与订阅侧往返契约：
 * <ol>
 *   <li><b>本地会话</b>：直接本地投递（DELIVERED_LOCAL），不经 Redis；</li>
 *   <li><b>远程令牌</b>：广播 feige.v2.ws.chat 并如实回 ROUTED_REMOTE（routedTo = 目标副本）；</li>
 *   <li><b>无路由</b>：委托本地半区 OFFLINE_QUEUED，不发布；</li>
 *   <li><b>Redis 不可达</b>：降级 OFFLINE_QUEUED（离线补发兜底），绝不阻塞发送链；</li>
 *   <li><b>订阅侧</b>：报文重建 Receipt 本地投递，本地成功回调补记投递事实；replacement 走替换；</li>
 *   <li><b>全局连接上限</b>：计入/超限回退/释放/fail-open。</li>
 * </ol>
 */
@DisplayName("聊天跨副本扇出：发布器/订阅侧往返 + 全局连接上限")
class RedisChatFanoutTest {

    private static final Instant NOW = Instant.parse("2026-10-24T08:00:00Z");

    private TimeProvider time;
    private InMemoryRealtimeDelivery local;
    private StringRedisTemplate redis;
    private RedisChatFanoutPublisher publisher;

    private final PublicId selfInstance = PublicId.random();
    private final PublicId remoteInstance = PublicId.random();
    private final PublicId recipient = PublicId.random();

    @BeforeEach
    void setUp() {
        time = TimeProvider.fixed(NOW);
        local = new InMemoryRealtimeDelivery(selfInstance, time);
        redis = mock(StringRedisTemplate.class);
        publisher = new RedisChatFanoutPublisher(local, redis);
    }

    private RealtimeDeliveryPort.Receipt receipt() {
        return new RealtimeDeliveryPort.Receipt(recipient, PublicId.random(), PublicId.random(),
                "{\"type\":\"chat.message\"}", PublicId.random().value());
    }

    /** 在本地半区登记一条指向 remoteInstance 的路由（模拟用户连在另一副本）。 */
    private void routeToRemote() {
        local.registerRoute(new RealtimeRouteToken(recipient, remoteInstance, 1L, NOW,
                NOW.plus(Duration.ofHours(24))));
    }

    @Test
    @DisplayName("本地会话：直接本地投递，不经 Redis")
    void localSessionDeliversLocally() throws InterruptedException {
        AtomicReference<InMemoryRealtimeDelivery.Payload> pushed = new AtomicReference<>();
        local.registerSession(new RealtimeRouteToken(recipient, selfInstance, 2L, NOW,
                NOW.plus(Duration.ofHours(1))), payload -> {
            pushed.set(payload);
            return true;
        });

        var result = publisher.deliver(receipt());

        assertThat(result.outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);
        assertThat(local.awaitDrained(recipient, 2_000)).isTrue();
        assertThat(pushed.get()).isNotNull();
        verify(redis, never()).convertAndSend(anyString(), anyString());
    }

    @Test
    @DisplayName("远程令牌：本地未命中即广播，如实回 ROUTED_REMOTE")
    void remoteTokenPublishesAndReportsRoutedRemote() {
        routeToRemote();
        var receipt = receipt();

        var result = publisher.deliver(receipt);

        assertThat(result.outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.ROUTED_REMOTE);
        var published = new AtomicReference<String>();
        verify(redis).convertAndSend(eq(RedisChatFanoutPublisher.CHANNEL), publish(published));
        JsonNode payload = RedisChatFanoutTestHolder.readTree(published.get());
        // 发布/订阅形状契约：订阅侧按这些字段重建 Receipt
        assertThat(payload.path("recipientId").asText()).isEqualTo(recipient.value());
        assertThat(payload.path("conversationId").asText()).isEqualTo(receipt.conversationId().value());
        assertThat(payload.path("messageId").asText()).isEqualTo(receipt.messageId().value());
        assertThat(payload.path("payloadText").asText()).isEqualTo(receipt.payloadText());
        assertThat(payload.path("eventId").asText()).isEqualTo(receipt.eventId());
        assertThat(payload.path("replacement").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("本地无路由（收件人可能挂在别的副本）：广播 + 如实回 ROUTED_REMOTE")
    void noRouteStillFansOut() {
        // 路由表是各副本本地内存：发送方看不到其它副本的令牌——"本地未命中即广播"；
        // 广播成功 = 已尽力路由到连接所在副本（订阅侧推送并补记 delivered_at），如实回 ROUTED_REMOTE。
        var result = publisher.deliver(receipt());

        assertThat(result.outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.ROUTED_REMOTE);
        verify(redis).convertAndSend(eq(RedisChatFanoutPublisher.CHANNEL), anyString());
    }

    @Test
    @DisplayName("Redis 不可达：降级 OFFLINE_QUEUED（离线补发兜底），不阻塞发送链")
    void redisOutageDegradesToOffline() {
        routeToRemote();
        when(redis.convertAndSend(anyString(), anyString()))
                .thenThrow(new RedisConnectionFailureException("down"));

        var result = publisher.deliver(receipt());

        assertThat(result.outcome()).as("扇出是优化不是正确性依赖").isEqualTo(RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED);
    }

    @Test
    @DisplayName("投递计划：本地/远程/离线三态与路由事实一致")
    void planReflectsRouteOwnership() {
        assertThat(publisher.planFor(recipient)).isEqualTo(RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED);
        routeToRemote();
        assertThat(publisher.planFor(recipient)).isEqualTo(RealtimeDeliveryPort.Outcome.ROUTED_REMOTE);
        // 本实例令牌必须经 registerSession（需要投递出口），registerRoute 直呼会被拒
        local.registerSession(new RealtimeRouteToken(recipient, selfInstance, 3L, NOW,
                NOW.plus(Duration.ofHours(1))), payload -> true);
        assertThat(publisher.planFor(recipient)).isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);
    }

    @Test
    @DisplayName("订阅侧：报文本地投递，DELIVERED_LOCAL 回调补记投递事实；离线静默")
    void subscriberDeliversLocallyAndMarksFacts() throws InterruptedException {
        AtomicReference<InMemoryRealtimeDelivery.Payload> pushed = new AtomicReference<>();
        local.registerSession(new RealtimeRouteToken(recipient, selfInstance, 4L, NOW,
                NOW.plus(Duration.ofHours(1))), payload -> {
            pushed.set(payload);
            return true;
        });
        AtomicReference<RealtimeDeliveryPort.Receipt> marked = new AtomicReference<>();
        local.onDelivered(marked::set);
        var subscriber = new RedisChatFanoutSubscriber(local);

        subscriber.forward(RedisChatFanoutTestHolder.readTree(publisherJson(receipt(), false)));

        // sink 写发生在 drain 守护线程：awaitDrained 只保证队列被 poll 走，回调执行可能
        // 还差一步——直接轮询等两个回调引用落定（2s 上限），否则并发时序下必挂。
        assertThat(waitFor(pushed, 2_000)).as("报文本地投递到会话 sink").isTrue();
        assertThat(waitFor(marked, 2_000)).as("本地写成功必须补记投递事实").isTrue();
        assertThat(marked.get()).isNotNull();
        assertThat(marked.get().recipientId()).isEqualTo(recipient);

        // 收件人不在线：静默，不回调
        local.unregister(recipient, 4L);
        AtomicReference<RealtimeDeliveryPort.Receipt> notMarked = new AtomicReference<>();
        local.onDelivered(notMarked::set);
        var silent = new RedisChatFanoutSubscriber(local);
        silent.forward(RedisChatFanoutTestHolder.readTree(publisherJson(receipt(), false)));
        assertThat(notMarked.get()).isNull();
    }

    @Test
    void failedSocketNeverMarksDelivered() throws InterruptedException {
        local.registerSession(new RealtimeRouteToken(recipient, selfInstance, 8L, NOW,
                NOW.plus(Duration.ofHours(1))), payload -> false);
        AtomicReference<RealtimeDeliveryPort.Receipt> marked = new AtomicReference<>();
        local.onDelivered(marked::set);
        var subscriber = new RedisChatFanoutSubscriber(local);
        subscriber.forward(RedisChatFanoutTestHolder.readTree(publisherJson(receipt(), false)));
        assertThat(local.awaitDrained(recipient, 2_000)).isTrue();
        assertThat(marked.get()).isNull();
    }

    @Test
    @DisplayName("订阅侧：replacement 报文走撤回占位替换，不补投递事实")
    void subscriberHandlesReplacement() {
        local.registerSession(new RealtimeRouteToken(recipient, selfInstance, 5L, NOW,
                NOW.plus(Duration.ofHours(1))), payload -> true);
        AtomicReference<RealtimeDeliveryPort.Receipt> marked = new AtomicReference<>();
        local.onDelivered(marked::set);
        var subscriber = new RedisChatFanoutSubscriber(local);

        subscriber.forward(RedisChatFanoutTestHolder.readTree(publisherJson(receipt(), true)));

        assertThat(marked.get()).as("替换路径不落投递事实（撤回事实已在库）").isNull();
    }

    @Test
    @DisplayName("全局连接上限：计入→超限拒绝并回退→释放→Redis 故障 fail-open")
    void globalConnectionLimiter() {
        var limited = new RedisChatConnectionLimiter(redis, Duration.ofHours(24));
        @SuppressWarnings("unchecked")
        org.springframework.data.redis.core.ValueOperations<String, String> valueOps =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment("feige.v2.ws.conn." + recipient.value())).thenReturn(1L, 2L, 3L, 4L, 3L, 1L);
        when(redis.expire("feige.v2.ws.conn." + recipient.value(), Duration.ofHours(24))).thenReturn(true);

        assertThat(limited.tryAcquire(recipient)).isTrue();
        assertThat(limited.tryAcquire(recipient)).isTrue();
        assertThat(limited.tryAcquire(recipient)).isTrue();
        assertThat(limited.tryAcquire(recipient)).as("第 4 条超全局上限").isFalse();

        limited.release(recipient);
        assertThat(limited.tryAcquire(recipient)).as("释放后额度腾出").isTrue();

        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));
        assertThat(limited.tryAcquire(recipient)).as("fail-open：限流器故障不阻断接入").isTrue();
    }

    /** 与发布侧 toJson 同形状（订阅侧 forward 的输入契约）。 */
    private static String publisherJson(RealtimeDeliveryPort.Receipt receipt, boolean replacement) {
        java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("recipientId", receipt.recipientId().value());
        payload.put("conversationId", receipt.conversationId().value());
        payload.put("messageId", receipt.messageId().value());
        payload.put("payloadText", receipt.payloadText());
        payload.put("eventId", receipt.eventId());
        payload.put("replacement", replacement);
        return RedisChatFanoutTestHolder.write(payload);
    }

    private static String publish(AtomicReference<String> capture) {
        return org.mockito.ArgumentMatchers.argThat((String json) -> {
            capture.set(json);
            return true;
        });
    }

    /** 测试台持有者：集中 JSON 解析依赖（tools.jackson，与 notify 订阅者测试同款）。 */
    static final class RedisChatFanoutTestHolder {

        private static final tools.jackson.databind.json.JsonMapper MAPPER =
                tools.jackson.databind.json.JsonMapper.builder().build();

        static JsonNode readTree(String json) {
            return MAPPER.readTree(json);
        }

        static String write(java.util.Map<String, Object> payload) {
            return MAPPER.writeValueAsString(payload);
        }
    }

    /** 轮询等待引用落定（drain 守护线程与断言线程的时序缝）；超时返回 false 让断言给细节。 */
    private static boolean waitFor(AtomicReference<?> reference, long maxWaitMillis)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + maxWaitMillis;
        while (reference.get() == null) {
            if (System.currentTimeMillis() > deadline) {
                return false;
            }
            Thread.sleep(5);
        }
        return true;
    }
}
