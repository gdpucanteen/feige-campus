package com.feige.v2.infrastructure.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 内存传输的线程安全与有界性：OutboxDispatcher 的调度线程与联调压测会并发打进来，
 * 环形缓冲必须既不丢计数也不撑爆堆。
 *
 * <p>事件 ID 一律现造 {@link PublicId}：信封在构造期就要求规范 UUID 形态
 * （outbox 的 BINARY(16) 主键由它派生），"evt-1" 这种测试用串已经进不来。
 */
class InMemoryEventTransportTest {

    private static DomainEventEnvelope<String> envelope(String eventId) {
        return DomainEventEnvelope.of(EventKind.NOTIFICATION_ISSUED, eventId, "agg-1", 7L,
                Instant.parse("2026-09-19T02:00:00Z"), null, "payload");
    }

    private static String newEventId() {
        return PublicId.random().value();
    }

    @Test
    @DisplayName("send 即视为投递：计数递增，诊断快照带队列名与事件类型")
    void sendCountsAndRecords() {
        InMemoryEventTransport transport = new InMemoryEventTransport(16);
        String firstId = newEventId();

        transport.send("feige.v2.notify.queue", envelope(firstId));
        transport.send("feige.v2.money.queue", DomainEventEnvelope.of(EventKind.PAYMENT_SUCCEEDED, newEventId(),
                "order-1", 7L, Instant.EPOCH, null, "payload"));

        assertThat(transport.deliveredCount()).isEqualTo(2);
        List<InMemoryEventTransport.Delivery> recent = transport.recentDeliveries();
        assertThat(recent).hasSize(2);
        assertThat(recent.get(0).eventId()).isEqualTo(firstId);
        assertThat(recent.get(0).queueName()).isEqualTo("feige.v2.notify.queue");
        assertThat(recent.get(1).eventType()).isEqualTo("payment.succeeded");
    }

    @Test
    @DisplayName("并发投递不丢不重：8 线程各 500 条，计数与去重后的 eventId 数量精确一致")
    void concurrentSendsAreAllCounted() throws Exception {
        InMemoryEventTransport transport = new InMemoryEventTransport(4096);
        int threads = 8;
        int perThread = 500;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                try {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        transport.send("feige.v2.notify.queue", envelope(newEventId()));
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        pool.shutdownNow();

        assertThat(transport.deliveredCount()).isEqualTo((long) threads * perThread);
        assertThat(transport.recentDeliveries()).hasSize(threads * perThread);
        assertThat(Set.copyOf(transport.recentDeliveries().stream()
                .map(InMemoryEventTransport.Delivery::eventId).toList())).hasSize(threads * perThread);
    }

    @Test
    @DisplayName("环形缓冲有界：容量 10 时投 100 条只留最新 10 条，计数仍是 100")
    void ringBufferBounded() {
        InMemoryEventTransport transport = new InMemoryEventTransport(10);
        List<String> sent = new ArrayList<>(100);

        for (int i = 0; i < 100; i++) {
            String eventId = newEventId();
            sent.add(eventId);
            transport.send("feige.v2.notify.queue", envelope(eventId));
        }

        assertThat(transport.deliveredCount()).isEqualTo(100);
        List<InMemoryEventTransport.Delivery> recent = transport.recentDeliveries();
        assertThat(recent).hasSize(10);
        assertThat(recent.get(0).eventId()).as("最旧的被淘汰，保留第 91..100 条").isEqualTo(sent.get(90));
        assertThat(recent.get(9).eventId()).isEqualTo(sent.get(99));
    }

    @Test
    @DisplayName("非法容量与空参数在入口拒绝")
    void rejectsBadArguments() {
        assertThat(java.util.stream.Stream.of(0, -1).map(capacity -> {
            try {
                new InMemoryEventTransport(capacity);
                return false;
            } catch (IllegalArgumentException ex) {
                return true;
            }
        }).allMatch(ok -> ok)).isTrue();

        InMemoryEventTransport transport = new InMemoryEventTransport();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> transport.send(null, envelope(newEventId())))
                .isInstanceOf(NullPointerException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> transport.send("q", null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("拼接式事件 ID 在构造期就被拒：不合规的事件根本进不了传输层")
    void rejectsBusinessKeyStyleEventId() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> envelope("dm:" + newEventId()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("禁止从业务字段拼接");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> envelope(newEventId() + ":reply"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
