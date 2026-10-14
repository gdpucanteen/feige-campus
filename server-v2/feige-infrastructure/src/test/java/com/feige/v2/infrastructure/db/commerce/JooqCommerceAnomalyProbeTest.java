package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.port.CommerceAnomalyProbe;
import com.feige.v2.commerce.port.TimeoutFailureLedger;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqCommerceAnomalyProbe} 的语句形状与取值断言（P2-13 的读数面）。
 *
 * <p>这四条读数此前**完全不存在**：跑腿的退款/结算失败、异议阻断、收货码锁定在生产里
 * 只落日志。所以这里断的不只是"数字对不对"，更是"谓词里到底带了哪些值"——
 * 指标有数据但谓词写歪时，值班看到的是一个永远正常的心跳。
 */
class JooqCommerceAnomalyProbeTest {

    private static final Instant T0 = Instant.parse("2026-10-14T10:00:00Z");

    private static final Field<String> TIMEOUT_KIND =
            field(name("commerce_timeout_failure", "timeout_kind"), String.class);
    private static final Field<String> AGGREGATE_TYPE =
            field(name("commerce_timeout_failure", "aggregate_type"), String.class);
    private static final Field<String> STATE = field(name("commerce_timeout_failure", "state"), String.class);

    private RecordingDatabase db;
    private JooqCommerceAnomalyProbe probe;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        probe = new JooqCommerceAnomalyProbe(db.dsl(), () -> T0);
    }

    @Test
    @DisplayName("积压按 (超时类, 聚合类型, 状态) 三列分组，取回原样的落库值")
    void backlogGroupsByTheThreePersistedColumns() {
        db.enqueueRows(new Field<?>[] {TIMEOUT_KIND, AGGREGATE_TYPE, STATE, count()},
                new Object[] {"SETTLEMENT_SUBMIT", "errand_order", "RETRY", 2},
                new Object[] {"SETTLEMENT_SUBMIT", "errand_order", "DEAD_LETTER", 1});

        Map<CommerceAnomalyProbe.BacklogKey, Long> backlog = probe.timeoutFailureBacklog();

        assertThat(backlog).containsOnlyKeys(
                new CommerceAnomalyProbe.BacklogKey("SETTLEMENT_SUBMIT", "errand_order", "RETRY"),
                new CommerceAnomalyProbe.BacklogKey("SETTLEMENT_SUBMIT", "errand_order", "DEAD_LETTER"));
        assertThat(backlog.get(new CommerceAnomalyProbe.BacklogKey(
                "SETTLEMENT_SUBMIT", "errand_order", "RETRY"))).isEqualTo(2L);
        assertThat(backlog.get(new CommerceAnomalyProbe.BacklogKey(
                "SETTLEMENT_SUBMIT", "errand_order", "DEAD_LETTER"))).isEqualTo(1L);

        String sql = db.lastSql().toLowerCase();
        assertThat(sql).contains("from `commerce_timeout_failure`");
        // 分组必须在库里做：15s 一次的读数不该把高水位表整表拉进堆
        assertThat(sql).contains("group by");
        assertThat(db.lastSql()).contains("timeout_kind").contains("aggregate_type").contains("state");
    }

    @Test
    @DisplayName("失败账为空时返回空映射，不是 null、也不是抛异常")
    void emptyLedgerYieldsEmptyBacklog() {
        db.enqueueRows(new Field<?>[] {TIMEOUT_KIND, AGGREGATE_TYPE, STATE, count()});

        assertThat(probe.timeoutFailureBacklog()).isEmpty();
    }

    @Test
    @DisplayName("最老失败年龄按 first_failed_at 的 UTC 值算（不是最近一次失败）")
    void oldestFailureIsMeasuredFromFirstFailureInUtc() {
        Instant oldest = T0.minus(90, ChronoUnit.MINUTES);
        db.enqueueRows(new Field<?>[] {field(name("min"), java.time.LocalDateTime.class)},
                new Object[] {utc(oldest)});

        assertThat(probe.oldestTimeoutFailureSeconds()).isEqualTo(5_400L);

        String sql = db.lastSql().toLowerCase();
        // 断言带上表限定名：这一列确实取自失败账那张表，而不是同名别列
        assertThat(sql).contains("min(`commerce_timeout_failure`.`first_failed_at`)");
        assertThat(sql).contains("from `commerce_timeout_failure`");
        // 整表口径：租户维度走 SQL 对账，不进 label（第 3 节命名规则）
        assertThat(sql).doesNotContain("tenant_id");
    }

    @Test
    @DisplayName("失败账为空时报 0；时钟回拨算出负数时夹到 0")
    void oldestFailureDegradesToZeroInsteadOfNull() {
        db.enqueueRows(new Field<?>[] {field(name("min"), java.time.LocalDateTime.class)},
                new Object[] {null});
        assertThat(probe.oldestTimeoutFailureSeconds()).isZero();

        db.enqueueRows(new Field<?>[] {field(name("min"), java.time.LocalDateTime.class)},
                new Object[] {utc(T0.plusSeconds(60))});
        assertThat(probe.oldestTimeoutFailureSeconds())
                .as("'最老失败 -60 秒'是一个没人知道该怎么读的读数")
                .isZero();
    }

    @Test
    @DisplayName("异议订单读数的值向领域枚举要：DISPUTED + POST_COMPLETION_DISPUTE 两个状态都在谓词里")
    void disputedOrdersUseTheDomainVocabulary() {
        db.enqueueRows(new Field<?>[] {field(name("cnt"), Integer.class)}, new Object[] {5});

        assertThat(probe.disputedErrandOrderCount()).isEqualTo(5L);

        assertThat(db.wherePart()).contains("`order_state` in");
        // 绑定期就必须是枚举名：把状态改名后这里要跟着红，而不是继续拼一个死字符串
        assertThat(db.lastBindings()).containsExactly(
                ErrandOrderState.DISPUTED.name(), ErrandOrderState.POST_COMPLETION_DISPUTE.name());
    }

    @Test
    @DisplayName("收货码锁定只数'仍锁着'的：locked_until 非空且晚于当前时刻")
    void receiptLockedCountsOnlyStillLockedRows() {
        db.enqueueRows(new Field<?>[] {field(name("cnt"), Integer.class)}, new Object[] {2});

        assertThat(probe.receiptLockedOrderCount()).isEqualTo(2L);

        assertThat(db.lastSql().toLowerCase()).contains("from `errand_receipt_code`");
        String where = db.wherePart();
        assertThat(where).contains("`locked_until` is not null");
        assertThat(where).contains("`locked_until` >");
        assertThat(db.lastBindings()).containsExactly(utc(T0));
    }

    @Test
    @DisplayName("锁定读数用端口上的状态词表而不是本类自己拼的字面量（改名不致静默脱钩）")
    void stateVocabularyComesFromThePort() {
        db.enqueueRows(new Field<?>[] {TIMEOUT_KIND, AGGREGATE_TYPE, STATE, count()},
                new Object[] {"PAYMENT_TIMEOUT", "secondhand_order",
                        TimeoutFailureLedger.State.DEAD_LETTER.name(), 3});

        assertThat(probe.timeoutFailureBacklog())
                .containsExactly(Map.entry(new CommerceAnomalyProbe.BacklogKey(
                        "PAYMENT_TIMEOUT", "secondhand_order", "DEAD_LETTER"), 3L));
    }
}
