package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqSettlementCommandQueue} 的三态语义断言：INSERT 成功 = ACCEPTED，
 * 唯一键冲突 + PENDING/APPLIED = DUPLICATE，冲突 + REJECTED 复位成功才重新 ACCEPTED。
 */
class JooqSettlementCommandQueueTest {

    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<Integer> ATTEMPTS = field(name("attempts"), Integer.class);

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final TimeProvider time = () -> T0;
    private final JooqSettlementCommandQueue queue =
            new JooqSettlementCommandQueue(db.dsl(), time, java.time.Duration.ofSeconds(60), 12);

    @Test
    @DisplayName("首次提交：INSERT PENDING，绑定幂等键/类型/金额/账户，返回 ACCEPTED")
    void firstSubmitIsAccepted() {
        assertThat(queue.submit(command(SettlementCommand.SettlementKind.ESCROW_RELEASE))).isEqualTo(
                SettlementCommandPort.Outcome.ACCEPTED);

        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("insert into `commerce_settlement_command`");
        Object[] bindings = db.lastBindings();
        assertThat((String) bindings[0]).isEqualTo("order-1:ESCROW_RELEASE");
        assertThat(bindings[2]).isEqualTo("ESCROW_RELEASE");
        assertThat(bindings[7]).isEqualTo(4700L);
        assertThat(bindings[8]).isEqualTo("CNY");
        assertThat(bindings[9]).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("冲突 + 既有行 PENDING：DUPLICATE，不得再次产生资金事实")
    void pendingDuplicateReturnsDuplicate() {
        db.enqueueDuplicateKey("PRIMARY");
        SettlementCommand command = command(SettlementCommand.SettlementKind.ESCROW_RELEASE);
        db.enqueueRows(DUPLICATE_PROJECTION, existingRow(command, "PENDING"));

        assertThat(queue.submit(command)).isEqualTo(
                SettlementCommandPort.Outcome.DUPLICATE);
        assertThat(db.statementCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("冲突 + 既有行 APPLIED：DUPLICATE")
    void appliedDuplicateReturnsDuplicate() {
        db.enqueueDuplicateKey("PRIMARY");
        SettlementCommand command = command(SettlementCommand.SettlementKind.RIDER_EARNING);
        db.enqueueRows(DUPLICATE_PROJECTION, existingRow(command, "APPLIED"));

        assertThat(queue.submit(command)).isEqualTo(
                SettlementCommandPort.Outcome.DUPLICATE);
    }

    @Test
    @DisplayName("同幂等键换金额必须显式冲突，不得按旧行静默 DUPLICATE 或复位")
    void duplicateWithDifferentAmountConflicts() {
        db.enqueueDuplicateKey("PRIMARY");
        SettlementCommand command = command(SettlementCommand.SettlementKind.ESCROW_RELEASE);
        db.enqueueRows(DUPLICATE_PROJECTION, existingRow(command, "PENDING"));
        SettlementCommand changed = new SettlementCommand(command.businessEventId(), command.kind(),
                command.aggregateId(), command.aggregateType(), command.tenantId(), command.payerAccountId(),
                command.payeeAccountId(), Money.ofCnyMinor(4_701), command.requestedAt(), command.traceId());

        assertThatExceptionOfType(com.feige.v2.kernel.error.V2Exception.class)
                .isThrownBy(() -> queue.submit(changed))
                .satisfies(error -> assertThat(error.errorCode())
                        .isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED));
        assertThat(db.statementCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("冲突 + 既有行 REJECTED：条件复位 REJECTED→PENDING 成功即重新 ACCEPTED（同键重投）")
    void rejectedCommandIsRequeued() {
        db.enqueueDuplicateKey("PRIMARY");
        SettlementCommand command = command(SettlementCommand.SettlementKind.RIDER_EARNING);
        db.enqueueRows(DUPLICATE_PROJECTION, existingRow(command, "REJECTED"));
        db.enqueueUpdateCount(1);

        assertThat(queue.submit(command)).isEqualTo(
                SettlementCommandPort.Outcome.ACCEPTED);

        String reset = db.executed().get(2).normalised();
        assertThat(reset).startsWith("update `commerce_settlement_command`");
        assertThat(db.executed().get(2).wherePart()).contains("`business_event_id` = ?").contains("`state` = ?");
        assertThat(Arrays.asList(db.executed().get(2).bindings())).contains("PENDING", "REJECTED");
    }

    @Test
    @DisplayName("复位被并发抢先（0 行）：按 DUPLICATE 收敛")
    void lostResetRaceReturnsDuplicate() {
        db.enqueueDuplicateKey("PRIMARY");
        SettlementCommand command = command(SettlementCommand.SettlementKind.RIDER_EARNING);
        db.enqueueRows(DUPLICATE_PROJECTION, existingRow(command, "REJECTED"));
        db.enqueueUpdateCount(0);

        assertThat(queue.submit(command)).isEqualTo(
                SettlementCommandPort.Outcome.DUPLICATE);
    }

    @Test
    @DisplayName("非交易域类型与缺租户的命令在提交前拒绝；非唯一键冲突原样上抛")
    void invalidCommandsAreRejectedBeforeWrite() {
        assertRejected(ErrorCode.VALIDATION_FAILED, "不属于交易域",
                () -> queue.submit(command(SettlementCommand.SettlementKind.TOP_UP)));
        assertRejected(ErrorCode.TENANT_CONTEXT_MISSING, "租户归属",
                () -> queue.submit(new SettlementCommand("order-1:ESCROW_RELEASE",
                        SettlementCommand.SettlementKind.ESCROW_RELEASE, PublicId.random(), "secondhand_order",
                        null, PublicId.random(), PublicId.random(), Money.ofCnyMinor(4700), T0, "trace")));

        db.enqueueFailure(new IllegalStateException("storage failure"));
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> queue.submit(command(SettlementCommand.SettlementKind.RIDER_DEBIT)));
    }

    @Test
    @DisplayName("同一聚合有两条 PENDING：只领取最早一条，退款/放款不得越过前序命令并行出账")
    void claimSerializesCommandsByAggregate() {
        PublicId orderId = PublicId.random();
        Object[] payout = candidateRow(orderId, T0, "order-1:ESCROW_RELEASE");
        Object[] refund = candidateRow(orderId, T0.plusSeconds(1), "order-1:ESCROW_REFUND:ticket-1");
        db.enqueueRows(COMMAND_PROJECTION, payout, refund);
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(0);

        List<SettlementCommand> claimed = queue.claimPending("w-1", 10);

        assertThat(claimed).hasSize(1);
        assertThat(claimed.get(0).businessEventId()).isEqualTo("order-1:ESCROW_RELEASE");
        assertThat(db.statementCount()).as("第二条同聚合候选不得再抢租约").isEqualTo(2);
    }

    private static SettlementCommand command(SettlementCommand.SettlementKind kind) {
        return new SettlementCommand("order-1:" + kind.name(), kind, PublicId.random(), "secondhand_order", 1001L,
                kind == SettlementCommand.SettlementKind.RIDER_EARNING ? null : PublicId.random(),
                PublicId.random(), Money.ofCnyMinor(4700), T0, "trace-1");
    }

    @Test
    @DisplayName("领取写租约（fullaudit-20261006 D-FA-033）：候选 SELECT 带到期谓词，条件 UPDATE 绑定署名/租约到期/attempts+1")
    void claimWritesLeaseAndCountsAttempt() {
        db.enqueueRows(COMMAND_PROJECTION, candidateRow());
        db.enqueueUpdateCount(1);

        List<SettlementCommand> claimed = queue.claimPending("w-1", 10);

        assertThat(claimed).hasSize(1);
        String candidate = db.executed().get(0).normalised();
        assertThat(candidate).startsWith("select ")
                .contains("from `commerce_settlement_command`")
                .contains("`state` = ?")
                .contains("`lease_until` is null")
                .contains("`lease_until` <= ?");
        RecordingDatabase.Executed lease = db.executed().get(1);
        assertThat(lease.normalised()).startsWith("update `commerce_settlement_command`");
        Object[] bindings = lease.bindings();
        assertThat(bindings[0]).as("租约署名").isEqualTo("w-1");
        assertThat(bindings[1]).as("租约到期 = now + 60s（UTC）")
                .isEqualTo(java.time.LocalDateTime.ofInstant(T0.plusSeconds(60), java.time.ZoneOffset.UTC));
        assertThat(lease.wherePart()).contains("`business_event_id` = ?")
                .contains("`state` = ?")
                .contains("`lease_until` is null")
                .contains("`lease_until` <= ?");
    }

    @Test
    @DisplayName("领取被并发副本抢先（条件更新 0 行）：该行不进入本批")
    void claimSkipsRowLostToConcurrentClaimer() {
        db.enqueueRows(COMMAND_PROJECTION, candidateRow());
        db.enqueueUpdateCount(0);

        assertThat(queue.claimPending("w-1", 10)).isEmpty();
    }

    @Test
    @DisplayName("释放：预算未耗尽只清租约（按 workerId 名下 + PENDING 谓词），返回 true")
    void releaseClearsLeaseWithinBudget() {
        db.enqueueRows(new Field<?>[] {ATTEMPTS}, new Object[] {3});

        assertThat(queue.releaseClaim("w-1", "order-1:ESCROW_RELEASE")).isTrue();

        RecordingDatabase.Executed release = db.last();
        String sql = release.normalised();
        String setPart = sql.substring(sql.indexOf(" set "), sql.indexOf(" where "));
        assertThat(sql).startsWith("update `commerce_settlement_command`");
        assertThat(setPart).as("预算内归还只清租约，不改状态").doesNotContain("`state`");
        assertThat(release.bindings()[0]).as("lease_owner 清空").isNull();
        assertThat(release.bindings()[1]).as("lease_until 清空").isNull();
        assertThat(release.wherePart()).contains("`lease_owner` = ?").contains("`state` = ?");
    }

    @Test
    @DisplayName("释放：attempts 达预算转 REJECTED（人工重投通道），返回 false")
    void releaseRejectsWhenBudgetExhausted() {
        db.enqueueRows(new Field<?>[] {ATTEMPTS}, new Object[] {12});
        db.enqueueUpdateCount(1);

        assertThat(queue.releaseClaim("w-1", "order-1:ESCROW_RELEASE")).isFalse();

        RecordingDatabase.Executed reject = db.last();
        assertThat(reject.normalised()).contains("`state` = ?");
        assertThat(Arrays.asList(reject.bindings())).contains("REJECTED");
        assertThat(Arrays.asList(reject.bindings()).stream()
                .filter(b -> b instanceof String s && s.startsWith("settlement-attempts-exhausted"))
                .count()).isEqualTo(1);
    }

    /** submit 唯一键冲突后重读的完整资金载荷投影。 */
    private static final Field<?>[] DUPLICATE_PROJECTION = {
            field(name("commerce_settlement_command", "business_event_id"), String.class),
            field(name("commerce_settlement_command", "kind"), String.class),
            field(name("commerce_settlement_command", "aggregate_id"), byte[].class),
            field(name("commerce_settlement_command", "aggregate_type"), String.class),
            field(name("commerce_settlement_command", "tenant_id"), Long.class),
            field(name("commerce_settlement_command", "payer_account_id"), byte[].class),
            field(name("commerce_settlement_command", "payee_account_id"), byte[].class),
            field(name("commerce_settlement_command", "amount_minor"), Long.class),
            field(name("commerce_settlement_command", "currency"), String.class),
            field(name("commerce_settlement_command", "state"), String.class),
    };

    private static Object[] existingRow(SettlementCommand command, String state) {
        return new Object[] {
                command.businessEventId(),
                command.kind().name(),
                UuidBytes.toBytes(command.aggregateId().uuid()),
                command.aggregateType(),
                command.tenantId(),
                command.payerAccountId() == null ? null : UuidBytes.toBytes(command.payerAccountId().uuid()),
                command.payeeAccountId() == null ? null : UuidBytes.toBytes(command.payeeAccountId().uuid()),
                command.amount().minor(),
                command.amount().currency(),
                state,
        };
    }

    /** claimPending 的候选投影（与仓储 COMMAND_COLUMNS 同名同序）。 */
    private static final Field<?>[] COMMAND_PROJECTION = {
            field(name("commerce_settlement_command", "business_event_id"), String.class),
            field(name("commerce_settlement_command", "tenant_id"), Long.class),
            field(name("commerce_settlement_command", "kind"), String.class),
            field(name("commerce_settlement_command", "aggregate_type"), String.class),
            field(name("commerce_settlement_command", "aggregate_id"), byte[].class),
            field(name("commerce_settlement_command", "payer_account_id"), byte[].class),
            field(name("commerce_settlement_command", "payee_account_id"), byte[].class),
            field(name("commerce_settlement_command", "amount_minor"), Long.class),
            field(name("commerce_settlement_command", "currency"), String.class),
            field(name("commerce_settlement_command", "state"), String.class),
            field(name("commerce_settlement_command", "trace_id"), String.class),
            field(name("commerce_settlement_command", "requested_at"), java.time.LocalDateTime.class),
    };

    private static Object[] candidateRow() {
        return candidateRow(PublicId.random(), T0, "order-1:ESCROW_RELEASE");
    }

    private static Object[] candidateRow(PublicId aggregateId, Instant requestedAt, String eventId) {
        return new Object[] {
                eventId,
                1001L,
                eventId.substring(eventId.indexOf(':') + 1).split(":")[0],
                "secondhand_order",
                UuidBytes.toBytes(aggregateId.uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()),
                4700L,
                "CNY",
                "PENDING",
                "trace-1",
                java.time.LocalDateTime.ofInstant(requestedAt, java.time.ZoneOffset.UTC),
        };
    }
}
