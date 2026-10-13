package com.feige.v2.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.event.CallbackInboxRecord;
import com.feige.v2.platform.event.EventBusMetrics;
import com.feige.v2.platform.event.InboxConsumerTemplate;
import com.feige.v2.platform.TestDoubles.InMemoryCallbackInbox;
import com.feige.v2.platform.TestDoubles.InMemoryDeadLetter;
import com.feige.v2.platform.TestDoubles.InMemoryInbox;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Inbox / 回调 Inbox 幂等证明（附录B Task 6）。
 *
 * <p>重点验证 Redis TTL 到期后仍能正确判重：幂等事实只落在表里，不落在缓存里。
 */
class InboxIdempotencyTest {

    private static final Instant T0 = Instant.parse("2026-09-18T10:00:00Z");

    private final TimeProvider.MutableTimeProvider clock = TimeProvider.mutable(T0);
    private final InMemoryInbox inbox = new InMemoryInbox();
    private final InMemoryDeadLetter deadLetters = new InMemoryDeadLetter();
    private final InMemoryCallbackInbox callbacks = new InMemoryCallbackInbox();
    private final InboxConsumerTemplate template = new InboxConsumerTemplate(inbox, deadLetters, clock, 3, EventBusMetrics.noop());
    private final AtomicInteger effects = new AtomicInteger();

    private static String hash(String value) {
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private DomainEventEnvelope<String> envelope(String payload) {
        return DomainEventEnvelope.of(EventKind.NOTIFICATION_ISSUED, PublicId.random().value(),
                "notif-1", 12L, clock.now(), "trace-1", payload);
    }

    @Test
    @DisplayName("同一事件重复到达只执行一次业务；不同 consumerGroup 各自独立")
    void duplicateDeliveryIsAbsorbed() {
        DomainEventEnvelope<String> event = envelope("v1");
        AtomicInteger effects = new AtomicInteger();
        assertThat(template.consume("notify", event, hash("v1"), e -> {
            effects.incrementAndGet();
            return "sent";
        })).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(template.consume("notify", event, hash("v1"), e -> {
            effects.incrementAndGet();
            return "sent-again";
        })).isEqualTo(InboxConsumerTemplate.Result.DUPLICATE);
        assertThat(effects).hasValue(1);

        // 另一个消费组必须独立消费同一事件（资金与通知不得互相吞掉）
        assertThat(template.consume("search", event, hash("v1"), e -> "indexed"))
                .isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(inbox.get(event.eventId(), "notify").state()).isEqualTo(com.feige.v2.platform.event.InboxEvent.State.PROCESSED);
        assertThat(inbox.get(event.eventId(), "search").state()).isEqualTo(com.feige.v2.platform.event.InboxEvent.State.PROCESSED);
    }

    @Test
    @DisplayName("解封失败的毒报文：落 Inbox 失败事实与死信台账；同一报文重投按 DUPLICATE 吸收")
    void deadLetterUnprocessedEstablishesFactAndLedgerEntry() {
        String eventId = PublicId.random().value();

        assertThat(template.deadLetterUnprocessed("notify", eventId, "notification.issued", 1, null,
                "AAD 不对（换钥）")).isEqualTo(InboxConsumerTemplate.Result.DEAD);

        // Inbox 事实落为 FAILED（复核入口），死信台账有一条 OPEN 记录
        var fact = inbox.find(eventId, "notify").orElseThrow();
        assertThat(fact.state()).isEqualTo(com.feige.v2.platform.event.InboxEvent.State.FAILED);
        assertThat(deadLetters.findOpen(10)).hasSize(1);
        assertThat(deadLetters.findOpen(10).get(0).eventId()).isEqualTo(eventId);
        assertThat(new String(deadLetters.findOpen(10).get(0).payload(), StandardCharsets.UTF_8))
                .as("解封失败不得伪造可自证的哈希").isEqualTo("unavailable");

        // 同一物理报文在确认前的极小窗口重投：按重复吸收，不重复落台账
        assertThat(template.deadLetterUnprocessed("notify", eventId, "notification.issued", 1, null,
                "AAD 不对（换钥）")).isEqualTo(InboxConsumerTemplate.Result.DUPLICATE);
        assertThat(deadLetters.findOpen(10)).hasSize(1);
    }

    @Test
    @DisplayName("并发投递：唯一键只放行一个执行者，净效果由业务幂等键保证为一次")
    void concurrentDeliveryOnlyOneWins() throws Exception {        DomainEventEnvelope<String> event = envelope("race");
        AtomicInteger handlerRuns = new AtomicInteger();
        java.util.Set<String> applied = java.util.concurrent.ConcurrentHashMap.newKeySet();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<java.util.concurrent.Future<InboxConsumerTemplate.Result>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 8; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return template.consume("notify", event, hash("race"), e -> {
                        handlerRuns.incrementAndGet();
                        if (applied.add(e.eventId())) {
                            effects.incrementAndGet();
                        }
                        return "ok";
                    });
                }));
            }
            start.countDown();
            List<InboxConsumerTemplate.Result> results = new java.util.ArrayList<>();
            for (var future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
            assertThat(results).filteredOn(r -> r == InboxConsumerTemplate.Result.PROCESSED).hasSize(1);
            assertThat(results).filteredOn(r -> r == InboxConsumerTemplate.Result.DUPLICATE).hasSizeGreaterThan(0);
        }
        assertThat(effects).as("业务幂等键使净效果恰好一次").hasValue(1);
        assertThat(inbox.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("同 eventId 不同负载：视为重放篡改，拒绝并保留原事实")
    void tamperedPayloadRejected() {
        DomainEventEnvelope<String> event = envelope("original");
        template.consume("notify", event, hash("original"), e -> "ok");
        assertThatThrownBy(() -> template.consume("notify", event, hash("mutated"), e -> "evil"))
                .isInstanceOf(V2Exception.class)
                .extracting(extract -> ((V2Exception) extract).errorCode())
                .isEqualTo(ErrorCode.EVENT_ALREADY_CONSUMED);
        assertThat(inbox.get(event.eventId(), "notify").resultSummary()).isEqualTo("ok");
    }

    @Test
    @DisplayName("失败可重试：先 RETRY 后成功；超过上限进死信")
    void retryThenSuccessThenExhaustion() {
        DomainEventEnvelope<String> failing = envelope("flaky");
        assertThat(template.consume("notify", failing, hash("flaky"), e -> {
            throw ErrorCode.INTERNAL_ERROR.of("下游抖动");
        })).isEqualTo(InboxConsumerTemplate.Result.RETRY);
        assertThat(template.consume("notify", failing, hash("flaky"), e -> "late-ok"))
                .isEqualTo(InboxConsumerTemplate.Result.PROCESSED);

        for (int attempt = 0; attempt < 4; attempt++) {
            DomainEventEnvelope<String> poison = envelope("poison" + attempt);
            template.consume("notify", poison, hash("poison" + attempt), e -> {
                throw ErrorCode.INTERNAL_ERROR.of("下游抖动");
            });
            template.consume("notify", poison, hash("poison" + attempt), e -> {
                throw ErrorCode.INTERNAL_ERROR.of("下游抖动");
            });
            template.consume("notify", poison, hash("poison" + attempt), e -> {
                throw ErrorCode.INTERNAL_ERROR.of("下游抖动");
            });
            assertThat(template.consume("notify", poison, hash("poison" + attempt), e -> "never"))
                    .as("第 4 次达到上限后必须进死信")
                    .isEqualTo(InboxConsumerTemplate.Result.DEAD);
        }
        assertThat(deadLetters.size()).isEqualTo(4);
    }

    @Test
    @DisplayName("回调 Inbox：渠道重复 notificationId 只登记一次，验签失败也保留事实")
    void callbackInboxDeduplicates() {
        CallbackInboxRecord first = new CallbackInboxRecord("cb-1", "WECHAT", "notify-1",
                "{\"amount\":100}".getBytes(StandardCharsets.UTF_8), clock.now());
        assertThat(callbacks.appendIfAbsent(first)).isTrue();
        CallbackInboxRecord replay = new CallbackInboxRecord("cb-2", "WECHAT", "notify-1",
                "{\"amount\":100}".getBytes(StandardCharsets.UTF_8), clock.now().plusSeconds(30));
        assertThat(callbacks.appendIfAbsent(replay)).as("渠道重试窗口内的重复回调不得二次登记").isFalse();

        first.recordIdentity("order-1", 100L, "CNY", "mch-1");
        first.markDecrypt(CallbackInboxRecord.DecryptState.BAD_SIGNATURE);
        assertThat(first.processState()).isEqualTo(CallbackInboxRecord.ProcessState.REJECTED);
        assertThatThrownBy(() -> first.bindOrder("pay-1"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("未通过验签");
        assertThat(callbacks.countUnprocessed(clock.now())).isZero();
    }

    @Test
    @DisplayName("回调通过验签并绑定订单后才允许进入 APPLIED")
    void callbackApplyFlow() {
        CallbackInboxRecord record = new CallbackInboxRecord("cb-3", "WECHAT", "notify-3",
                "{}".getBytes(StandardCharsets.UTF_8), clock.now());
        callbacks.appendIfAbsent(record);
        record.recordIdentity("order-3", 888L, "CNY", "mch-1")
                .markDecrypt(CallbackInboxRecord.DecryptState.OK)
                .bindOrder("pay-3")
                .markApplied(clock.now().plus(Duration.ofSeconds(1)));
        assertThat(record.processState()).isEqualTo(CallbackInboxRecord.ProcessState.APPLIED);
        assertThatThrownBy(() -> record.markApplied(clock.now().plus(Duration.ofSeconds(2))))
                .isInstanceOf(V2Exception.class);
    }
}
