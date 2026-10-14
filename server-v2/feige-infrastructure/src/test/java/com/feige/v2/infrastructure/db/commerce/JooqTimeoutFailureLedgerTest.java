package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.feige.v2.commerce.port.TimeoutFailureLedger;
import com.feige.v2.commerce.port.TimeoutFailureLedger.AggregateType;
import com.feige.v2.commerce.port.TimeoutFailureLedger.State;
import com.feige.v2.kernel.id.PublicId;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqTimeoutFailureLedger} 的形状与语义断言（P1-4 的适配器侧）。
 *
 * <p>这一层此前没有任何测试：写入是"读 attempts → 算新状态 → 条件写回"的三步循环，
 * 而**只有第三列断言（{@code where attempts = ?}）能证明 CAS 真的在库里发生**——
 * 先查后改的写法在单线程单测里跑起来一模一样，只有并发时才会丢更新。
 * 同理，"成功即清账"若写成 UPDATE 置位而不是 DELETE，僵尸退避记录会永久粘住。
 */
class JooqTimeoutFailureLedgerTest {

    private static final Instant T0 = Instant.parse("2026-10-14T10:00:00Z");
    private static final Duration RETRY_BACKOFF = Duration.ofMinutes(2);
    private static final Duration DEAD_LETTER_BACKOFF = Duration.ofHours(6);
    private static final TimeoutFailureLedger.Policy POLICY =
            new TimeoutFailureLedger.Policy(3, RETRY_BACKOFF, DEAD_LETTER_BACKOFF);

    private static final Field<Integer> ATTEMPTS =
            field(name("commerce_timeout_failure", "attempts"), Integer.class);
    private static final Field<byte[]> AGGREGATE_ID =
            field(name("commerce_timeout_failure", "aggregate_id"), byte[].class);

    private RecordingDatabase db;
    private JooqTimeoutFailureLedger ledger;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        ledger = new JooqTimeoutFailureLedger(db.dsl());
    }

    @Test
    @DisplayName("首次失败：INSERT 落 RETRY、attempts=1、next_retry_at 按普通退避（不是死信间隔）")
    void firstFailureInsertsRetryRow() {
        db.enqueueEmptySelect();
        db.enqueueUpdateCount(1);

        assertThat(ledger.recordFailure(failure("SETTLEMENT_SUBMIT", AggregateType.ERRAND_ORDER, T0), POLICY))
                .isEqualTo(1);

        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("insert into `commerce_timeout_failure`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings[0]).as("超时类").isEqualTo("SETTLEMENT_SUBMIT");
        assertThat(bindings[1]).as("聚合类型落库列值").isEqualTo("errand_order");
        assertThat(bindings[3]).as("首次失败不是死信").isEqualTo(State.RETRY.name());
        assertThat(bindings[4]).as("attempts 从 1 起").isEqualTo(1);
        assertThat(bindings[5]).as("退避按 retryBackoff").isEqualTo(utc(T0.plus(RETRY_BACKOFF)));
    }

    @Test
    @DisplayName("达到上限：转 DEAD_LETTER 且 next_retry_at 换成死信间隔；CAS 谓词带 attempts 原值")
    void reachingMaxAttemptsFlipsToDeadLetter() {
        db.enqueueRows(new Field<?>[] {ATTEMPTS}, new Object[] {2});
        db.enqueueUpdateCount(1);

        assertThat(ledger.recordFailure(failure("SETTLEMENT_SUBMIT", AggregateType.ERRAND_ORDER, T0), POLICY))
                .isEqualTo(3);

        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("update `commerce_timeout_failure`");
        assertThat(db.setPart()).contains("`state` =").contains("`attempts` =");
        // 条件写回：并发下只有一个副本能推进这一轮（缺了它，两个副本会互相覆盖 attempts）
        assertThat(db.wherePart()).contains("`attempts` =");
        assertThat(db.lastBindings())
                .contains(State.DEAD_LETTER.name(), 3, utc(T0.plus(DEAD_LETTER_BACKOFF)), 2);
        // first_failed_at 不在 SET 里：它回答"坏了多久"，与"第几次"必须分开
        assertThat(db.setPart()).doesNotContain("first_failed_at");
    }

    @Test
    @DisplayName("并发冲突：三轮 CAS 都落败时不抛异常、返回 0（计数侧信道不得中断调度器）")
    void casContentionDegradesToZeroWithoutThrowing() {
        for (int round = 0; round < 3; round++) {
            db.enqueueRows(new Field<?>[] {ATTEMPTS}, new Object[] {1});
            db.enqueueUpdateCount(0);
        }

        int[] attempts = new int[1];
        assertThatCode(() -> attempts[0] =
                ledger.recordFailure(failure("PAYMENT_TIMEOUT", AggregateType.SECONDHAND_ORDER, T0), POLICY))
                .doesNotThrowAnyException();

        assertThat(attempts[0]).isZero();
        assertThat(db.statementCount())
                .as("三轮「读 → 条件写回」，一轮都没成功")
                .isEqualTo(6);
    }

    @Test
    @DisplayName("成功即清账走 DELETE：置位式清账会把僵尸退避记录永久粘在已好的单据上")
    void clearDeletesTheRow() {
        PublicId orderId = PublicId.random();

        ledger.clear("SETTLEMENT_SUBMIT", AggregateType.ERRAND_ORDER, orderId);

        assertThat(db.lastSql().toLowerCase(java.util.Locale.ROOT))
                .startsWith("delete from `commerce_timeout_failure`");
        assertThat(db.wherePart()).contains("`timeout_kind` =").contains("`aggregate_type` =")
                .contains("`aggregate_id` =");
        assertThat(db.lastBindings())
                .containsExactly("SETTLEMENT_SUBMIT", "errand_order", bytes(orderId));
    }

    @Test
    @DisplayName("退避跳过：只回吐本批候选里 next_retry_at 未到的那些，二进制 ID 往返不失真")
    void notDueReturnsOnlyBackedOffCandidatesFromTheBatch() {
        PublicId blocked = PublicId.random();
        PublicId missing = PublicId.random();
        PublicId fresh = PublicId.random();
        db.enqueueRows(new Field<?>[] {AGGREGATE_ID}, new Object[] {bytes(blocked)});

        Set<PublicId> notDue = ledger.notDue("SETTLEMENT_SUBMIT", AggregateType.ERRAND_ORDER,
                List.of(blocked, missing, fresh), T0);

        assertThat(notDue).as("只有库里真命中退避的那条回来").containsExactly(blocked);
        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).contains("from `commerce_timeout_failure`");
        assertThat(sql).contains("`next_retry_at` >");
        assertThat(sql).contains("`aggregate_id` in");
        // 退避查询必须按 (超时类, 聚合类型) 收窄：三列合起来才是失败账的定位键
        assertThat(db.lastBindings()).startsWith("SETTLEMENT_SUBMIT", "errand_order");
    }

    @Test
    @DisplayName("空候选直接短路：不发语句（调度器每页都会调它，空页不该产生一次往返）")
    void notDueShortCircuitsOnEmptyCandidates() {
        assertThat(ledger.notDue("SETTLEMENT_SUBMIT", AggregateType.ERRAND_ORDER, List.of(), T0)).isEmpty();
        assertThat(db.statementCount()).isZero();
    }

    @Test
    @DisplayName("死信计数按端口枚举名取：读侧与写侧同一个词表")
    void deadLetterCountReadsThePortStateVocabulary() {
        db.enqueueRows(new Field<?>[] {field(name("cnt"), Integer.class)}, new Object[] {4});

        assertThat(ledger.deadLetterCount()).isEqualTo(4);

        assertThat(db.wherePart()).contains("`state` =");
        assertThat(db.lastBindings()).containsExactly(State.DEAD_LETTER.name());
        assertThat(db.lastSql().toLowerCase(java.util.Locale.ROOT)).contains("from `commerce_timeout_failure`");
    }

    private static TimeoutFailureLedger.Failure failure(String kind, AggregateType type, Instant at) {
        return new TimeoutFailureLedger.Failure(kind, type, PublicId.random(),
                "IllegalStateException", null, "注入的失败", at);
    }
}
