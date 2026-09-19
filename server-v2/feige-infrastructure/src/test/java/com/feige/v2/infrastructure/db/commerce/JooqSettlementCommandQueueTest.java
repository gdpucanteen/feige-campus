package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.util.Arrays;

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

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final TimeProvider time = () -> T0;
    private final JooqSettlementCommandQueue queue = new JooqSettlementCommandQueue(db.dsl(), time);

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
        db.enqueueRows(new Field<?>[] {STATE}, new Object[] {"PENDING"});

        assertThat(queue.submit(command(SettlementCommand.SettlementKind.ESCROW_RELEASE))).isEqualTo(
                SettlementCommandPort.Outcome.DUPLICATE);
        assertThat(db.statementCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("冲突 + 既有行 APPLIED：DUPLICATE")
    void appliedDuplicateReturnsDuplicate() {
        db.enqueueDuplicateKey("PRIMARY");
        db.enqueueRows(new Field<?>[] {STATE}, new Object[] {"APPLIED"});

        assertThat(queue.submit(command(SettlementCommand.SettlementKind.RIDER_EARNING))).isEqualTo(
                SettlementCommandPort.Outcome.DUPLICATE);
    }

    @Test
    @DisplayName("冲突 + 既有行 REJECTED：条件复位 REJECTED→PENDING 成功即重新 ACCEPTED（同键重投）")
    void rejectedCommandIsRequeued() {
        db.enqueueDuplicateKey("PRIMARY");
        db.enqueueRows(new Field<?>[] {STATE}, new Object[] {"REJECTED"});
        db.enqueueUpdateCount(1);

        assertThat(queue.submit(command(SettlementCommand.SettlementKind.RIDER_EARNING))).isEqualTo(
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
        db.enqueueRows(new Field<?>[] {STATE}, new Object[] {"REJECTED"});
        db.enqueueUpdateCount(0);

        assertThat(queue.submit(command(SettlementCommand.SettlementKind.RIDER_EARNING))).isEqualTo(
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

    private static SettlementCommand command(SettlementCommand.SettlementKind kind) {
        return new SettlementCommand("order-1:" + kind.name(), kind, PublicId.random(), "secondhand_order", 1001L,
                kind == SettlementCommand.SettlementKind.RIDER_EARNING ? null : PublicId.random(),
                PublicId.random(), Money.ofCnyMinor(4700), T0, "trace-1");
    }
}
