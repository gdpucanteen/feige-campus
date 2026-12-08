package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.truncate;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@link SettlementCommandPort} 的落地：写 {@code commerce_settlement_command}（commerce 侧待结算命令表），
 * 由资金侧 worker 异步受理进 {@code settlement_record} 与账本——交易域依旧没有"改余额"的代码路径，
 * 与"不得 import money"的门禁互为表里。
 *
 * <p>三态语义：
 * <ul>
 *   <li>{@link Outcome#ACCEPTED}：INSERT 成功（状态 PENDING），资金侧将按 businessEventId 唯一索引
 *       只应用一次；</li>
 *   <li>{@link Outcome#DUPLICATE}：唯一键冲突且既有行为 PENDING/APPLIED——重放，不得再次产生资金事实；</li>
 *   <li>{@link Outcome#REJECTED}：唯一键冲突且既有行为 REJECTED——资金侧曾拒绝过。此时把该行条件复位
 *       {@code REJECTED → PENDING}（WHERE state='REJECTED'，影响行数裁决并发），复位成功返回 ACCEPTED
 *       重新排队：同一幂等键的"重试直到成功一次"由资金侧唯一索引兜底，这里只是重新投递。</li>
 * </ul>
 *
 * <p>kind 白名单限定为交易域的四种结算：这个端口是交易域通向资金域的唯一出口，
 * 不许顺着枚举顺手放行充值/提现之类的非交易命令。
 */
public final class JooqSettlementCommandQueue implements SettlementCommandPort {

    private static final Table<?> COMMANDS = table(name("commerce_settlement_command"));

    static final String STATE_PENDING = "PENDING";
    static final String STATE_APPLIED = "APPLIED";
    static final String STATE_REJECTED = "REJECTED";

    /** 交易域允许投递的结算类型；其余走 money 自己的用例，不走本端口。 */
    private static final Set<String> COMMERCE_KINDS = Set.of(
            SettlementCommand.SettlementKind.ESCROW_RELEASE.name(),
            SettlementCommand.SettlementKind.ESCROW_REFUND.name(),
            SettlementCommand.SettlementKind.SECONDHAND_PLATFORM_FEE.name(),
            SettlementCommand.SettlementKind.RIDER_EARNING.name(),
            SettlementCommand.SettlementKind.RIDER_DEBIT.name());

    private static final Field<String> BUSINESS_EVENT_ID =
            field(name("commerce_settlement_command", "business_event_id"), String.class);
    private static final Field<Long> TENANT_ID =
            field(name("commerce_settlement_command", "tenant_id"), Long.class);
    private static final Field<String> KIND = field(name("commerce_settlement_command", "kind"), String.class);
    private static final Field<String> AGGREGATE_TYPE =
            field(name("commerce_settlement_command", "aggregate_type"), String.class);
    private static final Field<byte[]> AGGREGATE_ID =
            field(name("commerce_settlement_command", "aggregate_id"), byte[].class);
    private static final Field<byte[]> PAYER_ACCOUNT =
            field(name("commerce_settlement_command", "payer_account_id"), byte[].class);
    private static final Field<byte[]> PAYEE_ACCOUNT =
            field(name("commerce_settlement_command", "payee_account_id"), byte[].class);
    private static final Field<Long> AMOUNT_MINOR =
            field(name("commerce_settlement_command", "amount_minor"), Long.class);
    private static final Field<String> CURRENCY =
            field(name("commerce_settlement_command", "currency"), String.class);
    private static final Field<String> STATE = field(name("commerce_settlement_command", "state"), String.class);
    private static final Field<String> REJECT_REASON =
            field(name("commerce_settlement_command", "reject_reason"), String.class);
    private static final Field<String> TRACE_ID =
            field(name("commerce_settlement_command", "trace_id"), String.class);
    private static final Field<java.time.LocalDateTime> REQUESTED_AT =
            field(name("commerce_settlement_command", "requested_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> APPLIED_AT =
            field(name("commerce_settlement_command", "applied_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("commerce_settlement_command", "updated_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> FIRST_REJECTED_AT =
            field(name("commerce_settlement_command", "first_rejected_at"), java.time.LocalDateTime.class);
    private static final Field<String> LEASE_OWNER =
            field(name("commerce_settlement_command", "lease_owner"), String.class);
    private static final Field<java.time.LocalDateTime> LEASE_UNTIL =
            field(name("commerce_settlement_command", "lease_until"), java.time.LocalDateTime.class);
    private static final Field<Integer> ATTEMPTS =
            field(name("commerce_settlement_command", "attempts"), Integer.class);

    private static final Field<?>[] DUPLICATE_COLUMNS = {BUSINESS_EVENT_ID, KIND, AGGREGATE_ID, AGGREGATE_TYPE,
            TENANT_ID, PAYER_ACCOUNT, PAYEE_ACCOUNT, AMOUNT_MINOR, CURRENCY, STATE};

    private static final Field<?>[] COMMAND_COLUMNS = {BUSINESS_EVENT_ID, TENANT_ID, KIND, AGGREGATE_TYPE,
            AGGREGATE_ID, PAYER_ACCOUNT, PAYEE_ACCOUNT, AMOUNT_MINOR, CURRENCY, STATE, TRACE_ID, REQUESTED_AT};

    private static final int EVENT_ID_WIDTH = 160;
    private static final int REASON_WIDTH = 256;
    private static final int TRACE_WIDTH = 64;

    private final DSLContext dsl;
    private final TimeProvider time;
    private final java.time.Duration claimLease;
    private final int maxAttempts;

    public JooqSettlementCommandQueue(DSLContext dsl, TimeProvider time,
                                      java.time.Duration claimLease, int maxAttempts) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
        Objects.requireNonNull(claimLease, "claimLease");
        if (claimLease.isZero() || claimLease.isNegative()) {
            throw new IllegalArgumentException("结算命令领取租约必须为正");
        }
        this.claimLease = claimLease;
        this.maxAttempts = Math.max(1, maxAttempts);
    }

    @Override
    public Outcome submit(SettlementCommand command) {
        Objects.requireNonNull(command, "command");
        if (!COMMERCE_KINDS.contains(command.kind().name())) {
            throw ErrorCode.VALIDATION_FAILED.of("结算命令类型不属于交易域出口: " + command.kind());
        }
        if (command.tenantId() == null || command.tenantId() <= 0) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("结算命令缺少租户归属: " + command.businessEventId());
        }
        if (command.businessEventId().length() > EVENT_ID_WIDTH) {
            throw ErrorCode.VALIDATION_FAILED.of("businessEventId 超过 " + EVENT_ID_WIDTH + " 字符列宽");
        }
        if (command.kind() == SettlementCommand.SettlementKind.ESCROW_REFUND
                && "errand_order".equalsIgnoreCase(command.aggregateType())) {
            return withRefundClockTransaction(tx -> {
                var result = submit(tx, command);
                recordRefundClock(tx, command.businessEventId());
                if (result == Outcome.ACCEPTED) {
                    tx.execute("""
                            update commerce_settlement_command c join errand_refund_clock f
                              on f.tenant_id=c.tenant_id and f.order_id=c.aggregate_id and f.business_event_id=c.business_event_id
                            set c.requested_at=coalesce(f.requested_at,c.requested_at),
                                c.first_rejected_at=coalesce(f.first_rejected_at,c.first_rejected_at)
                            where c.business_event_id=?
                            """, command.businessEventId());
                }
                return result;
            });
        }
        return submit(dsl, command);
    }

    private <T> T withRefundClockTransaction(java.util.function.Function<DSLContext, T> operation) {
        // Participate in the caller's bound JDBC transaction, or start one for a standalone worker.
        return dsl.connectionResult(connection -> {
            var bound = org.jooq.impl.DSL.using(connection, dsl.dialect(), dsl.settings());
            if (!connection.getAutoCommit()) return operation.apply(bound);
            return bound.transactionResult(configuration -> operation.apply(configuration.dsl()));
        });
    }

    private static void recordRefundClock(DSLContext tx, String event) {
        tx.execute("""
                insert into errand_refund_clock
                    (tenant_id,order_id,business_event_id,requested_at,first_rejected_at,observed_at)
                select c.tenant_id,c.aggregate_id,c.business_event_id,c.requested_at,c.first_rejected_at,c.updated_at
                from commerce_settlement_command c
                where c.business_event_id=? and c.aggregate_type='errand_order' and c.kind='ESCROW_REFUND'
                on duplicate key update first_rejected_at=coalesce(errand_refund_clock.first_rejected_at,c.first_rejected_at)
                """, event);
    }

    private Outcome submit(DSLContext dsl, SettlementCommand command) {
        Instant now = time.now();
        try {
            dsl.insertInto(COMMANDS)
                    .set(BUSINESS_EVENT_ID, command.businessEventId())
                    .set(TENANT_ID, command.tenantId())
                    .set(KIND, command.kind().name())
                    .set(AGGREGATE_TYPE, command.aggregateType())
                    .set(AGGREGATE_ID, UuidBytes.toBytes(command.aggregateId().uuid()))
                    .set(PAYER_ACCOUNT, bytes(command.payerAccountId()))
                    .set(PAYEE_ACCOUNT, bytes(command.payeeAccountId()))
                    .set(AMOUNT_MINOR, command.amount().minor())
                    .set(CURRENCY, command.amount().currency())
                    .set(STATE, STATE_PENDING)
                    .set(TRACE_ID, truncate(command.traceId(), TRACE_WIDTH))
                    .set(REQUESTED_AT, utc(command.requestedAt()))
                    .set(UPDATED_AT, utc(now))
                    .execute();
            return Outcome.ACCEPTED;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
        }
        org.jooq.Record existing = dsl.select(DUPLICATE_COLUMNS).from(COMMANDS)
                .where(BUSINESS_EVENT_ID.eq(command.businessEventId()))
                .fetchOne();
        if (existing == null) {
            // 冲突行已被并发复位/删除的窗口：按并发重放对待，让调用方按 DUPLICATE 语义收敛。
            return Outcome.DUPLICATE;
        }
        SettlementCommand stored = mapDuplicate(existing);
        if (!command.hasSameSettlementPayloadAs(stored)) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("结算幂等键被不同资金载荷复用: "
                    + command.businessEventId());
        }
        String state = existing.get(STATE);
        if (!STATE_REJECTED.equals(state)) {
            return Outcome.DUPLICATE;
        }
        int reset = dsl.update(COMMANDS)
                .set(STATE, STATE_PENDING)
                .set(REJECT_REASON, (String) null)
                // 重投给全新预算：不清零 attempts 会让重投后的第一次失败立即再被拒。
                // 重投者有两类：管理员以同一工单号 FORCE_REFUND，以及 P1-5 起
                // SETTLEMENT_SUBMIT 超时扫描对"完成单放款 / 中止单退款"的自动重投——后者让
                // "预算耗尽即永久 REJECTED"不再需要人工介入（账户解冻后下一轮自动重新入队）。
                .set(ATTEMPTS, 0)
                .set(LEASE_OWNER, (String) null)
                .set(LEASE_UNTIL, (java.time.LocalDateTime) null)
                .set(UPDATED_AT, utc(now))
                .where(BUSINESS_EVENT_ID.eq(command.businessEventId()))
                .and(STATE.eq(STATE_REJECTED))
                .execute();
        return reset == 1 ? Outcome.ACCEPTED : Outcome.DUPLICATE;
    }

    @Override
    public List<SettlementCommand> claimPending(String workerId, int batch) {
        if (batch < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("结算命令领取批量必须 >= 1: " + batch);
        }
        Objects.requireNonNull(workerId, "workerId");
        Instant now = time.now();
        java.time.LocalDateTime leaseUntil = utc(now.plus(claimLease));
        java.time.LocalDateTime nowUtc = utc(now);
        // 到期谓词与 CAS 更新各判一次：候选 SELECT 只是省去对不可领取行的逐行 UPDATE，
        // 真正的互斥在条件更新里——两个副本同抢一行时，只有一方的影响行数为 1。
        // 同聚合只竞争最早一条 PENDING：即使它已被其他 worker 持有，本批也不越过它执行
        // 后面的退款/放款兄弟命令。扫描上限只限制单批工作量，不改变串行语义。
        int candidateLimit = Math.max(256, Math.multiplyExact(batch, 32));
        List<org.jooq.Record> rows = dsl.select(COMMAND_COLUMNS)
                .from(COMMANDS)
                .where(STATE.eq(STATE_PENDING))
                .and(LEASE_UNTIL.isNull().or(LEASE_UNTIL.le(nowUtc)))
                .orderBy(REQUESTED_AT, BUSINESS_EVENT_ID)
                .limit(candidateLimit)
                .fetch();
        List<SettlementCommand> claimed = new java.util.ArrayList<>(rows.size());
        Set<AggregateKey> seenAggregates = new java.util.HashSet<>();
        for (org.jooq.Record row : rows) {
            if (claimed.size() >= batch) {
                break;
            }
            SettlementCommand candidate = map(row);
            if (!seenAggregates.add(new AggregateKey(candidate.tenantId(), candidate.aggregateId()))) {
                continue;
            }
            String businessEventId = candidate.businessEventId();
            int claimedRows = dsl.update(COMMANDS)
                    .set(LEASE_OWNER, workerId)
                    .set(LEASE_UNTIL, leaseUntil)
                    .set(ATTEMPTS, ATTEMPTS.add(1))
                    .set(UPDATED_AT, nowUtc)
                    .where(BUSINESS_EVENT_ID.eq(businessEventId))
                    .and(STATE.eq(STATE_PENDING))
                    .and(LEASE_UNTIL.isNull().or(LEASE_UNTIL.le(nowUtc)))
                    .execute();
            if (claimedRows == 1) {
                claimed.add(candidate);
            }
        }
        return List.copyOf(claimed);
    }

    @Override
    public boolean releaseClaim(String workerId, String businessEventId) {
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(businessEventId, "businessEventId");
        if (businessEventId.contains(":ESCROW_REFUND:")) {
            return withRefundClockTransaction(tx -> {
                boolean result = releaseClaim(tx, workerId, businessEventId);
                if (!result) recordRefundClock(tx, businessEventId);
                return result;
            });
        }
        return releaseClaim(dsl, workerId, businessEventId);
    }

    private boolean releaseClaim(DSLContext dsl, String workerId, String businessEventId) {
        Instant now = time.now();
        // 只归还自己名下且仍 PENDING 的行：租约已被别的副本接管的归还自动落空。
        Integer attempts = dsl.select(ATTEMPTS).from(COMMANDS)
                .where(BUSINESS_EVENT_ID.eq(businessEventId))
                .and(LEASE_OWNER.eq(workerId))
                .and(STATE.eq(STATE_PENDING))
                .fetchOne(ATTEMPTS);
        if (attempts == null) {
            return true;
        }
        if (attempts >= maxAttempts) {
            // 预算耗尽：转 REJECTED 终态，submit 对 REJECTED 行的条件复位是重投通道
            // （P1-5 起 SETTLEMENT_SUBMIT 扫描对完成单放款/中止单退款自动驱动之）。
            boolean rejected = dsl.update(COMMANDS)
                    .set(STATE, STATE_REJECTED)
                    .set(FIRST_REJECTED_AT, org.jooq.impl.DSL.coalesce(FIRST_REJECTED_AT, utc(now)))
                    .set(REJECT_REASON, truncate("settlement-attempts-exhausted-" + attempts, REASON_WIDTH))
                    .set(LEASE_OWNER, (String) null)
                    .set(LEASE_UNTIL, (java.time.LocalDateTime) null)
                    .set(UPDATED_AT, utc(now))
                    .where(BUSINESS_EVENT_ID.eq(businessEventId))
                    .and(LEASE_OWNER.eq(workerId))
                    .and(STATE.eq(STATE_PENDING))
                    .execute() == 1;
            // 抢占成功才判定"预算耗尽"（false）；行已被别的副本接管时按无事发生处理（true）。
            return !rejected;
        }
        dsl.update(COMMANDS)
                .set(LEASE_OWNER, (String) null)
                .set(LEASE_UNTIL, (java.time.LocalDateTime) null)
                .set(UPDATED_AT, utc(now))
                .where(BUSINESS_EVENT_ID.eq(businessEventId))
                .and(LEASE_OWNER.eq(workerId))
                .and(STATE.eq(STATE_PENDING))
                .execute();
        return true;
    }

    @Override
    public boolean markApplied(String businessEventId) {
        Objects.requireNonNull(businessEventId, "businessEventId");
        int affected = dsl.update(COMMANDS)
                .set(STATE, STATE_APPLIED)
                .set(APPLIED_AT, utc(time.now()))
                .set(UPDATED_AT, utc(time.now()))
                .set(LEASE_OWNER, (String) null)
                .set(LEASE_UNTIL, (java.time.LocalDateTime) null)
                .where(BUSINESS_EVENT_ID.eq(businessEventId))
                .and(STATE.eq(STATE_PENDING))
                .execute();
        return affected > 0;
    }

    @Override
    public boolean markRejected(String businessEventId, String reason) {
        Objects.requireNonNull(businessEventId, "businessEventId");
        if (businessEventId.contains(":ESCROW_REFUND:")) {
            return withRefundClockTransaction(tx -> {
                boolean result = markRejected(tx, businessEventId, reason);
                if (result) recordRefundClock(tx, businessEventId);
                return result;
            });
        }
        return markRejected(dsl, businessEventId, reason);
    }

    private boolean markRejected(DSLContext dsl, String businessEventId, String reason) {
        Instant now = time.now();
        int affected = dsl.update(COMMANDS)
                .set(STATE, STATE_REJECTED)
                .set(FIRST_REJECTED_AT, org.jooq.impl.DSL.coalesce(FIRST_REJECTED_AT, utc(now)))
                .set(REJECT_REASON, truncate(reason, REASON_WIDTH))
                .set(UPDATED_AT, utc(now))
                .set(LEASE_OWNER, (String) null)
                .set(LEASE_UNTIL, (java.time.LocalDateTime) null)
                .where(BUSINESS_EVENT_ID.eq(businessEventId))
                .and(STATE.eq(STATE_PENDING))
                .execute();
        return affected > 0;
    }

    // ------------------------------------------------------------------ 内部

    /** 行 → 命令重建：字段落库时已过宽度/形状校验，缺关键列按数据损坏显式拒绝。 */
    private static SettlementCommand map(org.jooq.Record row) {
        String businessEventId = requireColumn(row.get(BUSINESS_EVENT_ID), "business_event_id",
                "结算命令", null);
        SettlementCommand.SettlementKind kind = SettlementCommand.SettlementKind.valueOf(
                requireColumn(row.get(KIND), "kind", "结算命令", businessEventId));
        Long tenantId = requireColumn(row.get(TENANT_ID), "tenant_id", "结算命令", businessEventId);
        java.time.LocalDateTime requestedAt = requireColumn(row.get(REQUESTED_AT), "requested_at",
                "结算命令", businessEventId);
        String currency = requireColumn(row.get(CURRENCY), "currency", "结算命令", businessEventId);
        return new SettlementCommand(
                businessEventId,
                kind,
                id(requireColumn(row.get(AGGREGATE_ID), "aggregate_id", "结算命令", businessEventId)),
                requireColumn(row.get(AGGREGATE_TYPE), "aggregate_type", "结算命令", businessEventId),
                tenantId,
                nullableId(row.get(PAYER_ACCOUNT)),
                nullableId(row.get(PAYEE_ACCOUNT)),
                Money.ofMinor(requireColumn(row.get(AMOUNT_MINOR), "amount_minor", "结算命令", businessEventId),
                        currency),
                requireInstant(requestedAt, "requested_at", "结算命令", businessEventId),
                row.get(TRACE_ID));
    }

    /** 唯一键冲突重读只比较资金载荷；requestedAt/trace 不参与幂等一致性。 */
    private static SettlementCommand mapDuplicate(org.jooq.Record row) {
        String businessEventId = requireColumn(row.get(BUSINESS_EVENT_ID), "business_event_id",
                "结算命令", null);
        String currency = requireColumn(row.get(CURRENCY), "currency", "结算命令", businessEventId);
        return new SettlementCommand(
                businessEventId,
                SettlementCommand.SettlementKind.valueOf(requireColumn(row.get(KIND), "kind",
                        "结算命令", businessEventId)),
                id(requireColumn(row.get(AGGREGATE_ID), "aggregate_id", "结算命令", businessEventId)),
                requireColumn(row.get(AGGREGATE_TYPE), "aggregate_type", "结算命令", businessEventId),
                requireColumn(row.get(TENANT_ID), "tenant_id", "结算命令", businessEventId),
                nullableId(row.get(PAYER_ACCOUNT)),
                nullableId(row.get(PAYEE_ACCOUNT)),
                Money.ofMinor(requireColumn(row.get(AMOUNT_MINOR), "amount_minor", "结算命令", businessEventId),
                        currency),
                java.time.Instant.EPOCH,
                null);
    }

    private record AggregateKey(long tenantId, PublicId aggregateId) {
    }

    /** RIDER_EARNING 无付款方：payer_account_id 合法为 NULL，读回按 null 透传给命令构造校验。 */
    private static PublicId nullableId(byte[] value) {
        return value == null ? null : id(value);
    }
}
