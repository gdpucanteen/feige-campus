package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.truncate;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.commerce.port.TimeoutFailureLedger;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code commerce_timeout_failure} 的 jOOQ 实现（P1-4）。
 *
 * <p>写路径是"读当前 attempts → 算新状态 → 条件写回"，最多重试 {@value #MAX_CAS_ROUNDS} 轮；
 * 轮次用尽只记日志并返回本轮算出的次数，**不抛异常**——这是计数侧信道，不是资金事实，
 * 让"记一次失败"失败到中断调度器是本末倒置。多副本并发时允许少计，代价只是死信晚一次到达
 * （端口已声明该取舍）。
 */
public final class JooqTimeoutFailureLedger implements TimeoutFailureLedger {

    private static final Table<?> FAILURES = table(name("commerce_timeout_failure"));
    private static final int MAX_CAS_ROUNDS = 3;
    private static final int KIND_WIDTH = 32;
    private static final int AGGREGATE_TYPE_WIDTH = 32;
    private static final int STATE_WIDTH = 16;
    private static final int ERROR_CLASS_WIDTH = 128;
    private static final int ERROR_CODE_WIDTH = 64;
    private static final int ERROR_WIDTH = 512;

    /**
     * 状态列只认端口上的枚举名，本类不另存一份字面量：读数侧（{@code JooqCommerceAnomalyProbe}）
     * 按同一个枚举分组，两侧字面量一分叉，积压指标就会有数据却永远对不上写入侧。
     */
    private static String stateColumn(boolean dead) {
        return (dead ? TimeoutFailureLedger.State.DEAD_LETTER : TimeoutFailureLedger.State.RETRY).name();
    }

    private static final Field<String> TIMEOUT_KIND = field(name("commerce_timeout_failure", "timeout_kind"),
            String.class);
    private static final Field<String> AGGREGATE_TYPE =
            field(name("commerce_timeout_failure", "aggregate_type"), String.class);
    private static final Field<byte[]> AGGREGATE_ID =
            field(name("commerce_timeout_failure", "aggregate_id"), byte[].class);
    private static final Field<String> STATE = field(name("commerce_timeout_failure", "state"), String.class);
    private static final Field<Integer> ATTEMPTS =
            field(name("commerce_timeout_failure", "attempts"), Integer.class);
    private static final Field<java.time.LocalDateTime> NEXT_RETRY_AT =
            field(name("commerce_timeout_failure", "next_retry_at"), java.time.LocalDateTime.class);
    private static final Field<String> ERROR_CLASS =
            field(name("commerce_timeout_failure", "last_error_class"), String.class);
    private static final Field<String> ERROR_CODE =
            field(name("commerce_timeout_failure", "last_error_code"), String.class);
    private static final Field<String> ERROR =
            field(name("commerce_timeout_failure", "last_error"), String.class);
    private static final Field<java.time.LocalDateTime> FIRST_FAILED_AT =
            field(name("commerce_timeout_failure", "first_failed_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> LAST_FAILED_AT =
            field(name("commerce_timeout_failure", "last_failed_at"), java.time.LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("commerce_timeout_failure", "version"), Long.class);

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(JooqTimeoutFailureLedger.class);

    private final DSLContext dsl;

    public JooqTimeoutFailureLedger(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public int recordFailure(Failure failure, Policy policy) {
        Objects.requireNonNull(failure, "failure");
        Objects.requireNonNull(policy, "policy");
        for (int round = 0; round < MAX_CAS_ROUNDS; round++) {
            Integer current = dsl.select(ATTEMPTS).from(FAILURES).where(keyOf(failure)).fetchOne(ATTEMPTS);
            int attempts = (current == null ? 0 : current) + 1;
            boolean dead = attempts >= policy.maxAttempts();
            Instant nextRetryAt = failure.at().plus(dead ? policy.deadLetterBackoff() : policy.retryBackoff());
            int rows = current == null
                    ? insertNew(failure, attempts, dead, nextRetryAt)
                    : updateExisting(failure, attempts, dead, nextRetryAt, current);
            if (rows == 1) {
                return attempts;
            }
        }
        log.warn("超时失败账并发冲突，本轮不改写（另一次记入已生效，退避节奏不受影响）kind={} type={} id={}",
                failure.timeoutKind(), failure.aggregateType(), failure.aggregateId());
        return 0;
    }

    private int insertNew(Failure failure, int attempts, boolean dead, Instant nextRetryAt) {
        return dsl.insertInto(FAILURES)
                .set(TIMEOUT_KIND, truncate(failure.timeoutKind(), KIND_WIDTH))
                .set(AGGREGATE_TYPE, truncate(failure.aggregateType().column(), AGGREGATE_TYPE_WIDTH))
                .set(AGGREGATE_ID, bytes(failure.aggregateId()))
                .set(STATE, stateColumn(dead))
                .set(ATTEMPTS, attempts)
                .set(NEXT_RETRY_AT, utc(nextRetryAt))
                .set(ERROR_CLASS, truncate(failure.errorClass(), ERROR_CLASS_WIDTH))
                .set(ERROR_CODE, truncate(failure.errorCode(), ERROR_CODE_WIDTH))
                .set(ERROR, truncate(failure.message(), ERROR_WIDTH))
                .set(FIRST_FAILED_AT, utc(failure.at()))
                .set(LAST_FAILED_AT, utc(failure.at()))
                .set(VERSION, 1L)
                .execute();
    }

    /** 条件更新带 {@code attempts = ?} 原值：并发下只有一个副本能推进这一轮，另一方下轮重读重算。 */
    private int updateExisting(Failure failure, int attempts, boolean dead, Instant nextRetryAt, int expectAttempts) {
        return dsl.update(FAILURES)
                .set(STATE, stateColumn(dead))
                .set(ATTEMPTS, attempts)
                .set(NEXT_RETRY_AT, utc(nextRetryAt))
                .set(ERROR_CLASS, truncate(failure.errorClass(), ERROR_CLASS_WIDTH))
                .set(ERROR_CODE, truncate(failure.errorCode(), ERROR_CODE_WIDTH))
                .set(ERROR, truncate(failure.message(), ERROR_WIDTH))
                // first_failed_at 刻意不动：它回答"这个单据已经失败多久了"，与"第几次"不同
                .set(LAST_FAILED_AT, utc(failure.at()))
                .set(VERSION, VERSION.add(1))
                .where(keyOf(failure))
                .and(ATTEMPTS.eq(expectAttempts))
                .execute();
    }

    @Override
    public void clear(String timeoutKind, AggregateType aggregateType, PublicId aggregateId) {
        dsl.deleteFrom(FAILURES)
                .where(keyCondition(timeoutKind, aggregateType, aggregateId))
                .execute();
    }

    @Override
    public Set<PublicId> notDue(String timeoutKind, AggregateType aggregateType, Collection<PublicId> candidates,
                                Instant now) {
        Objects.requireNonNull(timeoutKind, "timeoutKind");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(now, "now");
        if (candidates == null || candidates.isEmpty()) {
            return Set.of();
        }
        // 入参可能含 null（调用方从页里挑 id 时不该有，但这里不因此整批失败）；按"字节十六进制"建回查表，
        // 免得为了比对再去解析 BINARY(16)——解析器多一条分支就多一处可能与写入侧不一致的地方。
        java.util.Map<String, PublicId> byHex = new java.util.HashMap<>();
        for (PublicId candidate : candidates) {
            if (candidate != null) {
                byHex.put(hex(bytes(candidate)), candidate);
            }
        }
        if (byHex.isEmpty()) {
            return Set.of();
        }
        List<byte[]> raw = byHex.keySet().stream()
                .map(hex -> java.util.HexFormat.of().parseHex(hex))
                .toList();
        List<byte[]> blocked = dsl.select(AGGREGATE_ID)
                .from(FAILURES)
                .where(TIMEOUT_KIND.eq(timeoutKind))
                .and(AGGREGATE_TYPE.eq(aggregateType.column()))
                // 退避中与死信待重放都走这一条：两者都只是"还没到下次允许尝试的时刻"
                .and(NEXT_RETRY_AT.gt(utc(now)))
                .and(AGGREGATE_ID.in(raw))
                .fetch(AGGREGATE_ID);
        Set<PublicId> notDue = new HashSet<>();
        for (byte[] id : blocked) {
            PublicId candidate = byHex.get(hex(id));
            if (candidate != null) {
                notDue.add(candidate);
            }
        }
        return notDue;
    }

    private static String hex(byte[] raw) {
        return java.util.HexFormat.of().formatHex(raw);
    }

    @Override
    public int deadLetterCount() {
        Integer counted = dsl.selectCount().from(FAILURES).where(STATE.eq(TimeoutFailureLedger.State.DEAD_LETTER.name())).fetchOne(0, Integer.class);
        if (counted == null) {
            throw ErrorCode.INTERNAL_ERROR.of("超时失败账死信计数未返回结果");
        }
        return counted;
    }

    private static Condition keyOf(Failure failure) {
        return keyCondition(failure.timeoutKind(), failure.aggregateType(), failure.aggregateId());
    }

    private static Condition keyCondition(String timeoutKind, AggregateType aggregateType, PublicId aggregateId) {
        Objects.requireNonNull(timeoutKind, "timeoutKind");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        return TIMEOUT_KIND.eq(timeoutKind)
                .and(AGGREGATE_TYPE.eq(aggregateType.column()))
                .and(AGGREGATE_ID.eq(bytes(aggregateId)));
    }
}
