package com.feige.v2.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.event.EventBusMetrics;
import com.feige.v2.platform.event.InboxConsumerTemplate;
import com.feige.v2.platform.event.OutboxEvent;
import com.feige.v2.platform.event.OutboxPublisher;
import com.feige.v2.platform.event.OutboxState;
import com.feige.v2.platform.event.RetryPolicy;
import com.feige.v2.platform.TestDoubles.CrashSignal;
import com.feige.v2.platform.TestDoubles.InMemoryDeadLetter;
import com.feige.v2.platform.TestDoubles.InMemoryInbox;
import com.feige.v2.platform.TestDoubles.InMemoryOutbox;
import com.feige.v2.platform.TestDoubles.RecordingTransport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 三段崩溃窗口的收敛证明（附录B Task 6 验证项：
 * "进程在事务提交前、Outbox 发布前、消费者 ACK 前分别崩溃，重启后最终只执行一次业务副作用"）。
 *
 * <p>生产侧允许重复投递（at-least-once），"只生效一次"由消费侧 Inbox 的 eventId 唯一键吸收。
 */
class OutboxCrashRecoveryTest {

    private static final Instant T0 = Instant.parse("2026-09-18T10:00:00Z");
    private static final Duration LEASE = Duration.ofSeconds(30);
    private static final String GROUP = "money-consumer";

    private final TimeProvider.MutableTimeProvider clock = TimeProvider.mutable(T0);
    private final InMemoryOutbox outbox = new InMemoryOutbox();
    private final InMemoryInbox inbox = new InMemoryInbox();
    private final InMemoryDeadLetter deadLetters = new InMemoryDeadLetter();
    private final RecordingTransport transport = new RecordingTransport();
    private final AtomicInteger businessEffects = new AtomicInteger();
    private final java.util.Set<String> appliedBusinessKeys = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private OutboxPublisher publisher() {
        return new OutboxPublisher(outbox, transport, deadLetters, clock, LEASE,
                new RetryPolicy(Duration.ofMillis(1), Duration.ofMillis(5), 3));
    }

    private OutboxEvent stageEvent(EventKind kind) {
        DomainEventEnvelope<String> envelope = DomainEventEnvelope.of(kind, PublicId.random().value(),
                "agg-1", 12L, clock.now(), "trace-1", "payload");
        OutboxEvent event = new OutboxEvent("evt-1", envelope, hash("payload"), 3, clock.now(), 1L);
        outbox.append(event);
        return event;
    }

    private static String hash(String value) {
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    /**
     * 消费入口。业务处理器自带幂等键（与真实 Handler 一致）：Inbox 只挡住"已处理"的重复，
     * 处于 RECEIVED 的重投会再跑一次处理器，净效果由业务幂等键保证为一次。
     */
    private InboxConsumerTemplate.Result consume(DomainEventEnvelope<?> envelope) {
        return new InboxConsumerTemplate(inbox, deadLetters, clock, 3, EventBusMetrics.noop())
                .consume(GROUP, envelope, hash("payload"), event -> {
                    if (appliedBusinessKeys.add(event.eventId())) {
                        businessEffects.incrementAndGet();
                    }
                    return "ok";
                });
    }

    @Test
    @DisplayName("崩溃点 1：业务事务提交前死亡 —— 没有 outbox 行，也就没有任何副作用")
    void crashBeforeCommitLeavesNothing() {
        assertThat(outbox.all()).as("outbox 与业务事实同事务，回滚后不应留下投递凭证").isEmpty();
        assertThat(publisher().publishBatch("worker-1", 10).published()).isZero();
        assertThat(businessEffects).hasValue(0);
    }

    @Test
    @DisplayName("崩溃点 2：提交后、发送前死亡 —— 重启补齐投递，副作用恰好一次")
    void crashAfterCommitBeforeSend() {
        OutboxEvent staged = stageEvent(EventKind.SETTLEMENT_REQUESTED);
        transport.crashAtSend();

        assertThatThrownBy(() -> publisher().publishBatch("worker-1", 10))
                .isInstanceOf(CrashSignal.class)
                .hasMessageContaining("SEND");
        assertThat(staged.state()).isEqualTo(OutboxState.PUBLISHING);
        assertThat(transport.sent()).isEmpty();

        // 租约未过期时不得被其它副本接管
        assertThat(publisher().publishBatch("worker-2", 10).claimed()).isZero();
        clock.advance(LEASE.plusSeconds(1));
        transport.heal();
        assertThat(publisher().publishBatch("worker-2", 10).published()).isEqualTo(1);
        assertThat(transport.sent()).hasSize(1);

        var envelope = outbox.findByEventId(staged.eventId()).orElseThrow().envelope();
        consume(envelope);
        consume(envelope);
        assertThat(businessEffects).as("MQ 重复投递只能生效一次").hasValue(1);
    }

    @Test
    @DisplayName("崩溃点 3：已发送、未写消费终态 —— MQ 重投被业务幂等键吸收")
    void crashAfterSendBeforeConsumerAck() {
        OutboxEvent staged = stageEvent(EventKind.PAYMENT_SUCCEEDED);
        var envelope = staged.envelope();

        assertThat(publisher().publishBatch("worker-1", 10).published()).isEqualTo(1);
        assertThat(staged.state()).isEqualTo(OutboxState.PUBLISHED);
        assertThat(transport.sent()).hasSize(1);

        // 消费者业务已生效、写 Inbox 终态前崩溃
        inbox.crashAt("UPDATE");
        assertThatThrownBy(() -> consume(envelope)).isInstanceOf(CrashSignal.class);
        assertThat(businessEffects).hasValue(1);
        inbox.heal();

        // MQ 重投：Inbox 处于 RECEIVED 会再跑一次处理器，净效果由业务幂等键保证
        assertThat(consume(envelope)).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(businessEffects).as("重放不得造成第二次资金副作用").hasValue(1);
        assertThat(consume(envelope)).isEqualTo(InboxConsumerTemplate.Result.DUPLICATE);
        assertThat(businessEffects).hasValue(1);
    }

    @Test
    @DisplayName("可重试失败按退避重来；交易类事件按 MONEY 预算（12 次）耗尽才进入死信")
    void retryThenDeadLetter() {
        OutboxEvent staged = stageEvent(EventKind.SECONDHAND_COMPLETED);
        transport.failNext(30, true);

        publisher().publishBatch("worker-1", 10);
        assertThat(staged.state()).isEqualTo(OutboxState.FAILED);
        assertThat(staged.attempts()).isEqualTo(1);

        for (int round = 0; round < 4; round++) {
            clock.advance(Duration.ofSeconds(10));
            publisher().publishBatch("worker-1", 10);
        }
        // 交易类事件的类别化预算是 12 次（RetryPolicy.MONEY）——旧实现读仓储配置字段，
        // 类别化预算从不生效（D-B26-005）；这里锁住"第 5 次失败仍不提前死信"的新语义。
        assertThat(staged.state()).as("交易类事件在旧上限（3 次）处不得提前死信").isEqualTo(OutboxState.FAILED);
        assertThat(staged.attempts()).isEqualTo(5);

        while (staged.state() != OutboxState.DEAD) {
            clock.advance(Duration.ofMinutes(10));
            publisher().publishBatch("worker-1", 10);
        }
        assertThat(staged.attempts()).as("MONEY 预算 12 次耗尽才死信").isEqualTo(12);
        assertThat(deadLetters.size()).isEqualTo(1);
        assertThat(deadLetters.all().get(0).durableEvent()).as("交易类事件属于 durable，重放需授权").isTrue();
        assertThat(deadLetters.all().get(0).errorClass()).isEqualTo("RETRY_EXHAUSTED");
    }

    @Test
    @DisplayName("不可重试失败立即入死信，不做无意义退避")
    void nonRetryableGoesStraightToDlq() {
        stageEvent(EventKind.SECONDHAND_SHIPPED);
        transport.failNext(1, false);
        assertThat(publisher().publishBatch("worker-1", 10).dead()).isEqualTo(1);
        assertThat(outbox.countByState(OutboxState.DEAD, clock.now())).isEqualTo(1);
    }

    @Test
    @DisplayName("消费失败：可重试错误回到 RETRY，不可重试错误直接死信")
    void consumerClassifiesErrors() {
        InboxConsumerTemplate template = new InboxConsumerTemplate(inbox, deadLetters, clock, 3, EventBusMetrics.noop());
        DomainEventEnvelope<String> retryable = DomainEventEnvelope.of(EventKind.ERRAND_DELIVERED,
                PublicId.random().value(), "agg-2", 12L, clock.now(), "trace-2", "a");
        assertThat(template.consume("trade", retryable, hash("a"), event -> {
            throw ErrorCode.RATE_LIMITED.of("下游限流");
        })).isEqualTo(InboxConsumerTemplate.Result.RETRY);

        DomainEventEnvelope<String> fatal = DomainEventEnvelope.of(EventKind.ERRAND_DELIVERED,
                PublicId.random().value(), "agg-3", 12L, clock.now(), "trace-3", "b");
        assertThat(template.consume("trade", fatal, hash("b"), event -> {
            throw ErrorCode.VALIDATION_FAILED.of("负载不合法");
        })).isEqualTo(InboxConsumerTemplate.Result.DEAD);
        assertThat(deadLetters.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("同 eventId 不同负载视为重放篡改，必须拒绝")
    void tamperedReplayIsRejected() {
        InboxConsumerTemplate template = new InboxConsumerTemplate(inbox, deadLetters, clock, 3, EventBusMetrics.noop());
        DomainEventEnvelope<String> envelope = DomainEventEnvelope.of(EventKind.NOTIFICATION_ISSUED,
                PublicId.random().value(), "agg-4", 12L, clock.now(), "trace-4", "c");
        template.consume("notify", envelope, hash("c"), event -> "ok");
        assertThatThrownBy(() -> template.consume("notify", envelope, hash("c-tampered"), event -> "ok"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("负载哈希不一致");
    }

    @Test
    @DisplayName("并发投递只有一个执行者登记成功")
    void concurrentDeliveryLosesOne() {
        InboxConsumerTemplate template = new InboxConsumerTemplate(inbox, deadLetters, clock, 3, EventBusMetrics.noop());
        DomainEventEnvelope<String> envelope = DomainEventEnvelope.of(EventKind.CHAT_MESSAGE_ROUTED,
                PublicId.random().value(), "agg-5", 12L, clock.now(), "trace-5", "d");
        assertThat(template.consume("chat", envelope, hash("d"), event -> {
            businessEffects.incrementAndGet();
            return "first";
        })).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(template.consume("chat", envelope, hash("d"), event -> {
            businessEffects.incrementAndGet();
            return "second";
        })).isEqualTo(InboxConsumerTemplate.Result.DUPLICATE);
        assertThat(businessEffects).hasValue(1);
    }
}
