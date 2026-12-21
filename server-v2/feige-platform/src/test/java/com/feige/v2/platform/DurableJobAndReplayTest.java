package com.feige.v2.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.event.DeadLetterEntry;
import com.feige.v2.platform.event.EventReplayService;
import com.feige.v2.platform.event.OutboxEvent;
import com.feige.v2.platform.jobs.DurableJob;
import com.feige.v2.platform.jobs.DurableJobRunner;
import com.feige.v2.platform.TestDoubles.InMemoryJobs;
import com.feige.v2.platform.TestDoubles.InMemoryOutbox;
import com.feige.v2.platform.TestDoubles.RecordingTransport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 任务平台与事件重放语义（附录B Task 6："游标、批次、租约、超时、重试、手动重放和告警"）。
 */
class DurableJobAndReplayTest {

    private static final Instant T0 = Instant.parse("2026-09-18T10:00:00Z");
    private static final Duration LEASE = Duration.ofSeconds(30);

    private final TimeProvider.MutableTimeProvider clock = TimeProvider.mutable(T0);
    private final InMemoryJobs jobs = new InMemoryJobs();
    private final InMemoryOutbox outbox = new InMemoryOutbox();
    private final RecordingTransport transport = new RecordingTransport();

    private DurableJobRunner runner() {
        return new DurableJobRunner(jobs, clock, LEASE, Duration.ofSeconds(5));
    }

    @Test
    @DisplayName("businessKey 唯一：同一业务动作不会被排成两个任务")
    void businessKeyDeduplicates() {
        assertThat(jobs.appendIfAbsent(DurableJob.schedule("j1", "SETTLEMENT_APPLY", "order-1:ESCROW_RELEASE", clock.now()))).isTrue();
        assertThat(jobs.appendIfAbsent(DurableJob.schedule("j2", "SETTLEMENT_APPLY", "order-1:ESCROW_RELEASE", clock.now())))
                .as("重复提交同一结算动作必须被唯一键拒绝")
                .isFalse();
    }

    @Test
    @DisplayName("游标由处理器推进，执行器只负责结单与再调度")
    void cursorProgressionAndCompletion() {
        jobs.appendIfAbsent(DurableJob.schedule("j1", "ES_REBUILD", "content-index", clock.now()));
        List<String> seenCursors = new ArrayList<>();

        DurableJobRunner.BatchResult first = runner().runBatch("ES_REBUILD", "worker-1", 10, job -> {
            seenCursors.add(String.valueOf(job.cursor()));
            return DurableJobRunner.Progress.more(100, "100");
        });
        assertThat(first.progressing()).isEqualTo(1);
        assertThat(seenCursors).containsExactly("null");
        assertThat(jobs.findByBusinessKey("ES_REBUILD", "content-index").orElseThrow().cursor()).isEqualTo("100");

        DurableJobRunner.BatchResult second = runner().runBatch("ES_REBUILD", "worker-1", 10, job -> {
            assertThat(job.cursor()).isEqualTo("100");
            return DurableJobRunner.Progress.done(0);
        });
        assertThat(second.succeeded()).isEqualTo(1);
        assertThat(jobs.findByBusinessKey("ES_REBUILD", "content-index").orElseThrow().state())
                .isEqualTo(DurableJob.State.SUCCEEDED);
        assertThat(runner().runBatch("ES_REBUILD", "worker-1", 10, job -> DurableJobRunner.Progress.done())
                .claimed()).isZero();
    }

    @Test
    @DisplayName("失败退避；达到上限后停在 FAILED，只能人工 resume 且必须留操作者")
    void failureBackoffThenFailed() {
        jobs.appendIfAbsent(new DurableJob("j9", "GATEWAY_CHARGE", "pay-1", DurableJob.State.READY, clock.now(),
                0, 3, null, 30, 1L));
        for (int round = 0; round < 5; round++) {
            clock.advance(Duration.ofSeconds(30));
            runner().runBatch("GATEWAY_CHARGE", "worker-1", 10, job -> {
                throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("渠道 502");
            });
        }
        DurableJob job = jobs.findByBusinessKey("GATEWAY_CHARGE", "pay-1").orElseThrow();
        assertThat(job.state()).isEqualTo(DurableJob.State.FAILED);
        assertThat(job.attempts()).isEqualTo(3);
        assertThat(jobs.countStalled(clock.now())).isEqualTo(1);
        assertThatThrownBy(() -> job.resume(null))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("操作者");
        job.resume("operator-1");
        assertThat(job.state()).isEqualTo(DurableJob.State.READY);
    }

    @Test
    @DisplayName("退避未到不得接管；租约过期后可被其它 worker 接管")
    void leaseExpiryAllowsTakeover() {
        jobs.appendIfAbsent(DurableJob.schedule("j2", "AUTO_RECEIVE", "order-2", clock.now()));
        runner().runBatch("AUTO_RECEIVE", "worker-1", 10, job -> {
            throw new IllegalStateException("模拟 worker 处理中死亡");
        });
        clock.advance(Duration.ofSeconds(1));
        assertThat(runner().runBatch("AUTO_RECEIVE", "worker-2", 10, job -> DurableJobRunner.Progress.done())
                .claimed()).as("退避未到不得接管").isZero();
        clock.advance(Duration.ofSeconds(10));
        assertThat(runner().runBatch("AUTO_RECEIVE", "worker-2", 10, job -> DurableJobRunner.Progress.done())
                .claimed()).isEqualTo(1);
    }

    @Test
    @DisplayName("运行中的任务在租约内不得被第二个 worker 抢占")
    void runningJobIsLeaseProtected() {
        jobs.appendIfAbsent(DurableJob.schedule("j5", "TIMEOUT_CLOSE", "order-5", clock.now()));
        assertThat(runner().runBatch("TIMEOUT_CLOSE", "worker-1", 10, job -> DurableJobRunner.Progress.more(1, "c1"))
                .progressing()).isEqualTo(1);
        // progressed 会把状态放回 READY 且 runAfter=now，因此下一批可继续；而 RUNNING 状态必须被租约保护
        DurableJob job = jobs.findByBusinessKey("TIMEOUT_CLOSE", "order-5").orElseThrow();
        job.claim("worker-3", clock.now(), LEASE);
        assertThatThrownBy(() -> job.claim("worker-4", clock.now(), LEASE))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("不可抢占");
    }

    @Test
    @DisplayName("无法自动收敛的任务停在 BLOCKED，绝不进入下一次重试")
    void blockedRequiresHuman() {
        jobs.appendIfAbsent(DurableJob.schedule("j3", "LEDGER_VERIFY", "day-2026-09-18", clock.now()));
        DurableJobRunner.BatchResult result = runner().runBatch("LEDGER_VERIFY", "worker-1", 10, job -> {
            throw new DurableJobRunner.NeedsHumanIntervention("账本与渠道账单差 3 分");
        });
        assertThat(result.blocked()).isEqualTo(1);
        assertThat(result.healthy()).isFalse();
        DurableJob job = jobs.findByBusinessKey("LEDGER_VERIFY", "day-2026-09-18").orElseThrow();
        assertThat(job.state()).isEqualTo(DurableJob.State.BLOCKED);
        clock.advance(Duration.ofDays(1));
        assertThat(runner().runBatch("LEDGER_VERIFY", "worker-1", 10, other -> DurableJobRunner.Progress.done())
                .claimed()).as("BLOCKED 任务不得被自动重跑").isZero();
    }

    @Test
    @DisplayName("重放默认 dry-run；命中资金事件必须双人授权")
    void replayNeedsApprovalForMoney() {
        DomainEventEnvelope<String> envelope = DomainEventEnvelope.of(EventKind.SETTLEMENT_REQUESTED,
                PublicId.random().value(), "order-7", 12L, clock.now(), "trace-7", "p");
        outbox.append(new OutboxEvent("evt-7", envelope, "hash", 3, clock.now(), 1L));
        EventReplayService service = new EventReplayService(outbox);
        Instant from = clock.now().minus(Duration.ofHours(1));
        Instant to = clock.now().plus(Duration.ofHours(1));

        EventReplayService.Plan dryRun = service.plan(new EventReplayService.Request(
                EventReplayService.Scope.AGGREGATE, "settlement", "order-7", from, to, true, null, null));
        assertThat(dryRun.matched()).isEqualTo(1);
        assertThat(dryRun.durable()).isTrue();
        assertThat(dryRun.executable()).isFalse();
        assertThat(transport.sent()).isEmpty();

        EventReplayService.Request selfApproved = new EventReplayService.Request(
                EventReplayService.Scope.AGGREGATE, "settlement", "order-7", from, to, false, "me", "me");
        assertThat(service.plan(selfApproved).executable()).as("审批人不得等于申请人").isFalse();
        assertThatThrownBy(() -> service.execute(selfApproved, transport))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("双人授权");

        EventReplayService.Request approved = new EventReplayService.Request(
                EventReplayService.Scope.AGGREGATE, "settlement", "order-7", from, to, false, "me", "boss");
        assertThat(service.plan(approved).executable()).isTrue();
        assertThat(service.execute(approved, transport).republished()).isEqualTo(1);
        assertThat(transport.sent()).containsExactly(envelope.eventId());
    }

    @Test
    @DisplayName("重放窗口不得超过 7 天，避免误操作放大")
    void replayWindowIsBounded() {
        assertThatThrownBy(() -> new EventReplayService.Request(EventReplayService.Scope.TIME_RANGE, null, null,
                T0, T0.plus(Duration.ofDays(30)), true, null, null))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("7 天");
        assertThatThrownBy(() -> new EventReplayService.Request(EventReplayService.Scope.TIME_RANGE, null, null,
                T0.plusSeconds(60), T0, true, null, null))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("倒置");
    }

    @Test
    @DisplayName("死信：资金/交易事件不得放弃，重放必须留授权人")
    void deadLetterGuards() {
        DeadLetterEntry entry = new DeadLetterEntry("dlq-1", "OUTBOX", PublicId.random().value(),
                EventKind.PAYMENT_SUCCEEDED.eventType(), "money", new byte[0], "RETRY_EXHAUSTED", "boom",
                3, clock.now(), true, DeadLetterEntry.State.OPEN, 1L);
        assertThatThrownBy(() -> entry.requestReplay(clock.now(), null))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("人工授权");
        assertThatThrownBy(() -> entry.abandon("先不管", clock.now()))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("只能补偿");
        entry.requestReplay(clock.now(), "approver-1");
        assertThat(entry.state()).isEqualTo(DeadLetterEntry.State.REPLAYING);
        entry.resolve(clock.now());
        assertThat(entry.state()).isEqualTo(DeadLetterEntry.State.RESOLVED);

        DeadLetterEntry ignorable = new DeadLetterEntry("dlq-2", "OUTBOX", PublicId.random().value(),
                EventKind.SEARCH_INDEX_UPSERT.eventType(), "search", new byte[0], "RETRY_EXHAUSTED", "boom",
                3, clock.now(), false, DeadLetterEntry.State.OPEN, 1L);
        assertThatThrownBy(() -> ignorable.abandon(" ", clock.now())).isInstanceOf(V2Exception.class);
        ignorable.abandon("索引可重建", clock.now());
        assertThat(ignorable.state()).isEqualTo(DeadLetterEntry.State.ABANDONED);
        assertThat(ignorable.replayedAt()).as("abandon 的 now 参数必须落到审计时刻").isEqualTo(clock.now());
        assertThat(ignorable.replayedBy()).isNull();
        assertThatThrownBy(() -> ignorable.abandon("二次放弃", clock.now()))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("OPEN");
    }
}
