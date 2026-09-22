package com.feige.v2.bootstrap.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.realtime.InMemoryRealtimeDelivery;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import com.feige.v2.web.ws.ChatSessionGateway;

/**
 * WS 会话网关桥（ChatSessionGateway → InMemoryRealtimeDelivery 的一行适配，审计遗留项 A-3）：
 * 注册返回代次并把投递出口接进投递适配器——此后 {@code deliver} 能本地命中该收件人；
 * 断开按代次配对注销（陈旧代次被忽略）；令牌越过 TTL 后投递诚实退回离线路径。
 * 这条桥就是"WS 连接 1013 拒绝"与"私信实时推送"之间的全部差额。
 */
@DisplayName("WsChatSessionBridge：WS 会话注册桥到实时投递适配器")
class WsChatSessionBridgeTest {

    private static final Instant T0 = Instant.parse("2026-09-23T02:00:00Z");

    private final TimeProvider.MutableTimeProvider clock = TimeProvider.mutable(T0);
    private final PublicId recipient = PublicId.random();
    private final InMemoryRealtimeDelivery delivery =
            new InMemoryRealtimeDelivery(PublicId.random(), clock);
    private final WsChatSessionBridge bridge = new WsChatSessionBridge(delivery, clock, Duration.ofHours(8));

    @Test
    @DisplayName("注册后 deliver 本地命中：信封原文（payloadText + eventId）推到该收件人的出口")
    void registeredSessionReceivesLocalDelivery() throws InterruptedException {
        List<String> pushedTexts = new CopyOnWriteArrayList<>();
        List<String> pushedEventIds = new CopyOnWriteArrayList<>();
        long generation = bridge.registerSession(recipient,
                (payloadText, eventId) -> {
                    pushedTexts.add(payloadText);
                    pushedEventIds.add(eventId);
                    return true;
                });

        assertThat(generation).isGreaterThanOrEqualTo(1);
        RealtimeDeliveryPort.Result result = delivery.deliver(new RealtimeDeliveryPort.Receipt(
                recipient, PublicId.random(), PublicId.random(), "你好", "evt-1"));

        assertThat(result.outcome()).isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);
        // 投递是"入队即返回"，消费线程异步推给出口：断言前等出口收齐（消费线程异步）
        awaitSink(pushedTexts, 1);
        assertThat(pushedTexts).containsExactly("你好");
        assertThat(pushedEventIds).containsExactly("evt-1");
    }

    @Test
    @DisplayName("按代次配对注销：本代次注销后投递退回离线；陈旧代次的注销被忽略")
    void unregisterIsGenerationPaired() throws InterruptedException {
        List<String> pushed = new CopyOnWriteArrayList<>();
        long generation = bridge.registerSession(recipient, (text, eventId) -> pushed.add(text));
        bridge.unregisterSession(recipient, generation + 100);

        assertThat(delivery.deliver(receipt("仍在线")).outcome())
                .isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);

        bridge.unregisterSession(recipient, generation);
        assertThat(delivery.deliver(receipt("已离线")).outcome())
                .isEqualTo(RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED);
    }

    @Test
    @DisplayName("令牌越过 TTL：投递诚实退回离线补发路径，不谎报在线")
    void expiredTokenDegradesToOffline() throws InterruptedException {
        bridge.registerSession(recipient, (text, eventId) -> true);
        clock.advance(Duration.ofHours(9));

        assertThat(delivery.deliver(receipt("令牌已过期")).outcome())
                .isEqualTo(RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED);
    }

    @Test
    @DisplayName("重连以最新代次为准：旧连接的出口不再收到投递")
    void reRegisterSupersedesOldSession() throws InterruptedException {
        List<String> oldSink = new CopyOnWriteArrayList<>();
        List<String> newSink = new CopyOnWriteArrayList<>();
        bridge.registerSession(recipient, (text, eventId) -> oldSink.add(text));
        bridge.registerSession(recipient, (text, eventId) -> newSink.add(text));

        assertThat(delivery.deliver(receipt("第二跳")).outcome())
                .isEqualTo(RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL);
        awaitSink(newSink, 1);

        assertThat(newSink).containsExactly("第二跳");
        assertThat(oldSink).isEmpty();
    }

    @Test
    @DisplayName("非法 TTL 拒绝构造；TTL 必须为正时长")
    void nonPositiveTtlIsRejected() {
        assertThatThrownBy(() -> new WsChatSessionBridge(delivery, clock, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WsChatSessionBridge(delivery, clock, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** 轮询等消费线程把预期条数推进出口（awaitDrained 是 infrastructure 包私有，这里自己等）。 */
    private static void awaitSink(List<String> sink, int expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 2_000;
        while (sink.size() < expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(5);
        }
    }

    private RealtimeDeliveryPort.Receipt receipt(String text) {
        return new RealtimeDeliveryPort.Receipt(recipient, PublicId.random(), PublicId.random(), text, "evt-" + text);
    }
}
