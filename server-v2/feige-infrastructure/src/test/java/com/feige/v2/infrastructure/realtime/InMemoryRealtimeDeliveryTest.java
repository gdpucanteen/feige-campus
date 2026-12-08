package com.feige.v2.infrastructure.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.RealtimeRouteToken;
import com.feige.v2.social.port.RealtimeDeliveryPort;

/**
 * {@link InMemoryRealtimeDelivery}：本地投递的有界队列、慢消费者回退、
 * 跨实例令牌的诚实降级、注册代次更替与断开清理。
 */
class InMemoryRealtimeDeliveryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final TimeProvider time = TimeProvider.fixed(T0);
    private final PublicId self = PublicId.random();
    private final PublicId other = PublicId.random();
    private final PublicId recipient = PublicId.random();

    private RealtimeRouteToken token(PublicId instance, long generation) {
        return new RealtimeRouteToken(recipient, instance, generation, T0, T0.plus(Duration.ofHours(1)));
    }

    private RealtimeDeliveryPort.Receipt receipt(String text) {
        return new RealtimeDeliveryPort.Receipt(recipient, PublicId.random(), PublicId.random(), text, "evt-1");
    }

    @Test
    void oneRejectedProjectionLeavesNextChatAndNotificationWritable() throws InterruptedException {
        try (var delivery = new InMemoryRealtimeDelivery(self, time)) {
            var written = new CopyOnWriteArrayList<String>();
            delivery.onDelivered(receipt -> written.add(receipt.payloadText()));
            delivery.registerSession(token(self, 1), payload -> {
                if ("denied".equals(payload.payloadText())) throw new RealtimeDeliveryPort.ProjectionRejected();
                return true;
            });
            delivery.deliver(receipt("denied"));
            delivery.deliver(receipt("other permitted conversation"));
            delivery.deliver(new RealtimeDeliveryPort.Receipt(recipient, null, PublicId.random(), "notification", "n1"));
            assertThat(delivery.awaitDrained(recipient, 2000)).isTrue();
            assertThat(written).containsExactly("other permitted conversation", "notification");
            assertThat(delivery.routeOf(recipient)).isPresent();
        }
    }

    @Test
    @DisplayName("本地会话投递：入队即 DELIVERED_LOCAL，消费线程把信封推给 sink")
    void localDeliveryReachesSink() throws InterruptedException {
        InMemoryRealtimeDelivery delivery = new InMemoryRealtimeDelivery(self, time);
        List<InMemoryRealtimeDelivery.Payload> pushed = new CopyOnWriteArrayList<>();
        delivery.registerSession(token(self, 1), pushed::add);

        RealtimeDeliveryPort.Result result = delivery.deliver(receipt("正文"));

        assertThat(result.outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);
        assertThat(delivery.awaitDrained(recipient, 2000)).isTrue();
        assertThat(pushed).hasSize(1);
        assertThat(pushed.get(0).payloadText()).isEqualTo("正文");
        assertThat(pushed.get(0).replacement()).isFalse();
        delivery.close();
    }

    @Test
    @DisplayName("无令牌 / 过期令牌：OFFLINE_QUEUED，过期令牌被摘除")
    void missingOrExpiredRouteGoesOffline() {
        InMemoryRealtimeDelivery delivery = new InMemoryRealtimeDelivery(self, time);
        assertThat(delivery.deliver(receipt("x")).outcome())
                .isEqualTo(RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED);

        // 会话注册后时钟越过 expiresAt：投递退回离线，路由表同步摘除死令牌。
        TimeProvider.MutableTimeProvider clock = TimeProvider.mutable(T0);
        InMemoryRealtimeDelivery aging = new InMemoryRealtimeDelivery(self, clock);
        aging.registerSession(token(self, 1), payload -> true);
        assertThat(aging.deliver(receipt("x")).outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);
        clock.advance(Duration.ofHours(2));
        assertThat(aging.deliver(receipt("x")).outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED);
        assertThat(aging.routeOf(recipient)).as("过期令牌已摘除").isEmpty();
        delivery.close();
        aging.close();
    }

    @Test
    @DisplayName("跨实例令牌：诚实降级为 OFFLINE_QUEUED 并写明原因（转发待 rabbit 传输轮）")
    void remoteRouteDegradesToOfflineWithReason() {
        InMemoryRealtimeDelivery delivery = new InMemoryRealtimeDelivery(self, time);
        delivery.registerRoute(token(other, 1));

        RealtimeDeliveryPort.Result result = delivery.deliver(receipt("x"));

        assertThat(result.outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED);
        assertThat(result.routedTo()).isEqualTo(other);
        assertThat(result.reason()).contains("rabbit");
        assertThat(delivery.localSessionCount()).as("本实例不得残留会话").isZero();
        delivery.close();
    }

    @Test
    @DisplayName("有界队列：慢消费者塞满后，后续投递回退离线而不是阻塞调用方")
    void boundedQueueFallsBackWhenConsumerIsSlow() throws InterruptedException {
        InMemoryRealtimeDelivery delivery = new InMemoryRealtimeDelivery(self, time, 2);
        List<InMemoryRealtimeDelivery.Payload> pushed = new CopyOnWriteArrayList<>();
        // sink 侧用闩锁制造确定性慢消费：第一条被取走后消费线程停在 sink 里，队列只余 2 个空位。
        java.util.concurrent.CountDownLatch sinkEntered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        delivery.registerSession(token(self, 1), payload -> {
            sinkEntered.countDown();
            try {
                release.await();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return pushed.add(payload);
        });

        assertThat(delivery.deliver(receipt("1")).outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);
        assertThat(sinkEntered.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(delivery.pendingFor(recipient)).as("第 1 条已被消费线程取走").isZero();

        assertThat(delivery.deliver(receipt("2")).outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);
        assertThat(delivery.deliver(receipt("3")).outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);

        RealtimeDeliveryPort.Result fourth = delivery.deliver(receipt("4"));
        assertThat(fourth.outcome()).as("队列满时应延后同一游标重试").extracting(Enum::name)
                .isEqualTo("BACKPRESSURE");
        assertThat(fourth.reason()).contains("队列已满");

        release.countDown();
        assertThat(delivery.awaitDrained(recipient, 2000)).isTrue();
        assertThat(pushed).as("第 4 条从未入队，消费的只有前 3 条").hasSize(3);
        delivery.close();
    }

    @Test
    @DisplayName("replaceDelivered：本地会话推送替换信封；离线返回 false")
    void replaceDeliveredTargetsLocalSessionOnly() throws InterruptedException {
        InMemoryRealtimeDelivery delivery = new InMemoryRealtimeDelivery(self, time);
        List<InMemoryRealtimeDelivery.Payload> pushed = new CopyOnWriteArrayList<>();
        delivery.registerSession(token(self, 1), pushed::add);

        assertThat(delivery.replaceDelivered(receipt("[消息已撤回]"))).isTrue();
        assertThat(delivery.awaitDrained(recipient, 2000)).isTrue();
        assertThat(pushed).anySatisfy(payload -> {
            assertThat(payload.replacement()).isTrue();
            assertThat(payload.payloadText()).isEqualTo("[消息已撤回]");
        });

        InMemoryRealtimeDelivery offline = new InMemoryRealtimeDelivery(self, time);
        assertThat(offline.replaceDelivered(receipt("x"))).isFalse();
        delivery.close();
        offline.close();
    }

    @Test
    @DisplayName("重复注册以最新代次为准：旧会话被顶替；旧代次注销不误伤新会话")
    void reRegistrationSupersedesOldGeneration() {
        InMemoryRealtimeDelivery delivery = new InMemoryRealtimeDelivery(self, time);
        List<InMemoryRealtimeDelivery.Payload> old = new CopyOnWriteArrayList<>();
        List<InMemoryRealtimeDelivery.Payload> fresh = new CopyOnWriteArrayList<>();
        delivery.registerSession(token(self, 1), old::add);
        delivery.registerSession(token(self, 2), fresh::add);

        assertThat(delivery.localSessionCount()).as("旧会话已被顶替").isEqualTo(1);
        delivery.unregister(recipient, 1);
        assertThat(delivery.localSessionCount()).as("旧代次注销不得影响新会话").isEqualTo(1);

        assertThat(delivery.deliver(receipt("x")).outcome())
                .isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);
        delivery.unregister(recipient, 2);
        assertThat(delivery.localSessionCount()).isZero();
        assertThat(delivery.routeOf(recipient)).isEmpty();
        delivery.close();
    }

    @Test
    @DisplayName("本实例令牌必须经 registerSession 注册（需要投递出口），裸 registerRoute 拒绝")
    void localRouteRequiresRegisteredSession() {
        InMemoryRealtimeDelivery delivery = new InMemoryRealtimeDelivery(self, time);
        try {
            delivery.registerRoute(token(self, 1));
            org.assertj.core.api.Assertions.fail("裸注册本实例令牌应当失败");
        } catch (IllegalStateException expected) {
            assertThat(expected.getMessage()).contains("registerSession");
        }

        delivery.registerSession(token(self, 1), payload -> true);
        // 同会话续期：只刷新令牌，不清会话。
        delivery.registerRoute(new RealtimeRouteToken(recipient, self, 1, T0, T0.plus(Duration.ofHours(2))));
        assertThat(delivery.routeOf(recipient)).isPresent();
        delivery.close();
    }

    @Test
    @DisplayName("写失败（D-B26-004）：本条转未送达登记、死会话拆除、后续投递改走离线")
    void writeFailureMarksUndeliveredAndTearsDownSession() throws InterruptedException {
        InMemoryRealtimeDelivery delivery = new InMemoryRealtimeDelivery(self, time);
        List<RealtimeDeliveryPort.Receipt> undelivered = new CopyOnWriteArrayList<>();
        delivery.onUndelivered(undelivered::add);
        // 第 1 条成功（验证 sink 正常时无回调），第 2 条起连接死亡。
        java.util.concurrent.atomic.AtomicBoolean dead = new java.util.concurrent.atomic.AtomicBoolean(false);
        delivery.registerSession(token(self, 1), payload -> !dead.get());

        assertThat(delivery.deliver(receipt("成功条")).outcome())
                .isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);
        assertThat(delivery.awaitDrained(recipient, 2000)).isTrue();
        assertThat(undelivered).as("推送成功不触发登记").isEmpty();

        dead.set(true);
        RealtimeDeliveryPort.Receipt failed = receipt("写失败条");
        assertThat(delivery.deliver(failed).outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);
        // 不能用 awaitDrained：消息被 take 走的瞬间 pendingFor 就是 0，早于 markUndelivered。
        // 等 teardown（mark 之后的最后一步）：路由摘除 ⇒ 登记必已完成。
        long deadline = System.currentTimeMillis() + 2000;
        while (delivery.routeOf(recipient).isPresent() && System.currentTimeMillis() < deadline) {
            Thread.sleep(5);
        }

        assertThat(undelivered).as("写失败的本条必须转未送达登记").hasSize(1);
        assertThat(undelivered.get(0).recipientId()).isEqualTo(recipient);
        assertThat(undelivered.get(0).payloadText()).isEqualTo("写失败条");
        // 死会话已拆：后续投递诚实降级为离线（收件人上线后由补发兜底）。
        assertThat(delivery.routeOf(recipient)).as("死会话路由已摘除").isEmpty();
        assertThat(delivery.deliver(receipt("后续条")).outcome())
                .isEqualTo(RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED);
        assertThat(delivery.localSessionCount()).isZero();
        delivery.close();
    }

    @Test
    @DisplayName("停机残留（D-B26-004）：close 时队列里未推出的消息逐条转未送达登记")
    void closeFlushesQueuedRemainderToUndelivered() throws InterruptedException {
        InMemoryRealtimeDelivery delivery = new InMemoryRealtimeDelivery(self, time);
        List<RealtimeDeliveryPort.Receipt> undelivered = new CopyOnWriteArrayList<>();
        delivery.onUndelivered(undelivered::add);
        // sink 永久阻塞：第 1 条占住消费线程，第 2/3 条滞留队列。
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch sinkEntered = new java.util.concurrent.CountDownLatch(1);
        delivery.registerSession(token(self, 1), payload -> {
            sinkEntered.countDown();
            try {
                release.await();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return true;
        });
        delivery.deliver(receipt("占住线程"));
        // 等"第 1 条已被消费线程取走"——用 sink 进入倒数，不能看 pendingFor（取走前是 1、取走后才是 0，
        // 但若消费线程尚未调度，这里会读到 1 而跳过等待，三条全部滞留队列）。
        assertThat(sinkEntered.await(2, java.util.concurrent.TimeUnit.SECONDS))
                .as("消费线程必须已取走第 1 条并进入 sink").isTrue();
        delivery.deliver(receipt("滞留一"));
        delivery.deliver(receipt("滞留二"));

        delivery.close();

        assertThat(undelivered).as("队列残留逐条登记，绝不静默丢弃").hasSize(2);
        assertThat(undelivered).extracting(RealtimeDeliveryPort.Receipt::payloadText)
                .containsExactlyInAnyOrder("滞留一", "滞留二");
        release.countDown();
    }

    @Test
    @DisplayName("断线重连风暴：同一收件人多线程并发注册，终态恰一个活跃会话（D-FA-074）")
    void concurrentRegistrationsLeaveExactlyOneSession() throws InterruptedException {
        InMemoryRealtimeDelivery delivery = new InMemoryRealtimeDelivery(self, time);
        int threads = 8;
        int roundsPerThread = 25;
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(threads);
        List<Throwable> failures = new CopyOnWriteArrayList<>();

        for (int thread = 0; thread < threads; thread++) {
            final long baseGeneration = thread * 1000L + 1;
            new Thread(() -> {
                try {
                    start.await();
                    for (int round = 0; round < roundsPerThread; round++) {
                        delivery.registerSession(token(self, baseGeneration + round), payload -> true);
                    }
                } catch (Throwable failure) {
                    failures.add(failure);
                } finally {
                    done.countDown();
                }
            }).start();
        }
        start.countDown();
        assertThat(done.await(30, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        assertThat(failures).as("并发注册全程无异常").isEmpty();
        assertThat(delivery.localSessionCount())
                .as("顶替原子化后，同一收件人只留一个活跃会话，泄漏线程在结构上不可能")
                .isEqualTo(1);
        assertThat(delivery.routeOf(recipient)).isPresent();
        delivery.close();
    }

    @Test
    @DisplayName("路由续期（E2）：同代次顺延过期点；异代次幂等空操作；过期令牌不复活")
    void renewRouteExtendsSameGenerationOnly() {
        PublicId self = PublicId.random();
        PublicId recipient = PublicId.random();
        Instant issued = T0;
        TimeProvider clock = TimeProvider.fixed(issued);
        InMemoryRealtimeDelivery delivery = new InMemoryRealtimeDelivery(self, clock);
        delivery.registerSession(new RealtimeRouteToken(recipient, self, 1L, issued,
                issued.plus(Duration.ofHours(1))), payload -> true);
        Instant mid = issued.plus(Duration.ofMinutes(30));

        delivery.renewRoute(recipient, 1L, mid, Duration.ofHours(1));
        RealtimeRouteToken renewed = delivery.routeOf(recipient).orElseThrow();
        assertThat(renewed.expiresAt()).as("同代次续期到 now+ttl").isEqualTo(mid.plus(Duration.ofHours(1)));
        assertThat(renewed.sessionGeneration()).isEqualTo(1L);

        // 异代次：不续
        delivery.renewRoute(recipient, 99L, mid, Duration.ofHours(1));
        assertThat(delivery.routeOf(recipient).orElseThrow().expiresAt()).isEqualTo(mid.plus(Duration.ofHours(1)));

        // 过期令牌不复活：registerSession 落一条已过期令牌，续期空操作、投递走离线
        InMemoryRealtimeDelivery lateDelivery = new InMemoryRealtimeDelivery(self,
                TimeProvider.fixed(issued.plus(Duration.ofHours(2))));
        lateDelivery.registerSession(new RealtimeRouteToken(recipient, self, 1L, issued,
                issued.plus(Duration.ofHours(1))), payload -> true);
        lateDelivery.renewRoute(recipient, 1L, clock.now().plus(Duration.ofHours(2)), Duration.ofHours(1));
        assertThat(lateDelivery.routeOf(recipient).orElseThrow().expiresAt())
                .as("过期令牌不被续期复活").isEqualTo(issued.plus(Duration.ofHours(1)));
        var result = lateDelivery.deliver(new RealtimeDeliveryPort.Receipt(recipient, PublicId.random(),
                PublicId.random(), "x", "e"));
        assertThat(result.outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED);
    }
}
