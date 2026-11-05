package com.feige.v2.infrastructure.db.money;

import static com.feige.v2.infrastructure.db.money.MoneyValues.bytes;
import static com.feige.v2.infrastructure.db.money.MoneyValues.decodeCursor;
import static com.feige.v2.infrastructure.db.money.MoneyValues.encodeCursor;
import static com.feige.v2.infrastructure.db.money.MoneyValues.id;
import static com.feige.v2.infrastructure.db.money.MoneyValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.money.MoneyValues.pageOf;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireColumn;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireInstant;
import static com.feige.v2.infrastructure.db.money.MoneyValues.utc;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.port.SettlementRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code settlement_record} 的 jOOQ 仓储。两条唯一索引就是端口契约的两条硬约束：
 * <ul>
 *   <li>{@code uk_settlement_event (business_event_id)}：同一业务事实重复投递只落一条记录，
 *       冲突即 {@code SETTLEMENT_ALREADY_DONE}（无论既有记录处于什么状态——同一幂等键
 *       只认一个事实）；</li>
 *   <li>{@code uk_settlement_unique_key (tenant_id, aggregate_id, kind)}：同一订单同一结算类型
 *       只允许存在一条记录，读检查（{@code findByUniqueKey}）挡不住并发，这里兜底。</li>
 * </ul>
 * 状态迁移经 {@link #save} 的版本 CAS：并发放款/红冲只有一个赢家。
 */
public final class JooqSettlementRepository implements SettlementRepository {

    private static final Table<?> SETTLEMENT = table(name("settlement_record"));

    private static final Field<byte[]> ID = field(name("settlement_record", "id"), byte[].class);
    private static final Field<Long> TENANT = field(name("settlement_record", "tenant_id"), Long.class);
    private static final Field<String> BUSINESS_EVENT_ID =
            field(name("settlement_record", "business_event_id"), String.class);
    private static final Field<String> KIND = field(name("settlement_record", "kind"), String.class);
    private static final Field<String> UNIQUE_SUFFIX =
            field(name("settlement_record", "unique_suffix"), String.class);
    private static final Field<String> AGGREGATE_TYPE =
            field(name("settlement_record", "aggregate_type"), String.class);
    private static final Field<byte[]> AGGREGATE_ID =
            field(name("settlement_record", "aggregate_id"), byte[].class);
    private static final Field<byte[]> PAYER_ACCOUNT_ID =
            field(name("settlement_record", "payer_account_id"), byte[].class);
    private static final Field<byte[]> PAYEE_ACCOUNT_ID =
            field(name("settlement_record", "payee_account_id"), byte[].class);
    private static final Field<Long> AMOUNT_MINOR = field(name("settlement_record", "amount_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("settlement_record", "currency"), String.class);
    private static final Field<String> STATE = field(name("settlement_record", "state"), String.class);
    private static final Field<String> TRACE_ID = field(name("settlement_record", "trace_id"), String.class);
    private static final Field<java.time.LocalDateTime> REQUESTED_AT =
            field(name("settlement_record", "requested_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> APPLIED_AT =
            field(name("settlement_record", "applied_at"), java.time.LocalDateTime.class);
    private static final Field<byte[]> OPERATOR_ID = field(name("settlement_record", "operator_id"), byte[].class);
    private static final Field<String> FAILURE_REASON =
            field(name("settlement_record", "failure_reason"), String.class);
    private static final Field<String> CHANNEL_REF =
            field(name("settlement_record", "channel_ref"), String.class);
    private static final Field<java.time.LocalDateTime> CHANNEL_ACCEPTED_AT =
            field(name("settlement_record", "channel_accepted_at"), java.time.LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("settlement_record", "version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT, BUSINESS_EVENT_ID, KIND, UNIQUE_SUFFIX, AGGREGATE_TYPE,
            AGGREGATE_ID, PAYER_ACCOUNT_ID, PAYEE_ACCOUNT_ID, AMOUNT_MINOR, CURRENCY, STATE, OPERATOR_ID, TRACE_ID,
            REQUESTED_AT, APPLIED_AT, FAILURE_REASON, CHANNEL_REF, CHANNEL_ACCEPTED_AT, VERSION};

    private final DSLContext dsl;
    private final CursorCodec cursors;
    private final TimeProvider time;

    public JooqSettlementRepository(DSLContext dsl, CursorCodec cursors, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cursors = Objects.requireNonNull(cursors, "cursors");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public Optional<SettlementRecord> findByBusinessEvent(String businessEventId) {
        if (businessEventId == null || businessEventId.isBlank()) {
            return Optional.empty();
        }
        return fetchOne(BUSINESS_EVENT_ID.eq(businessEventId));
    }

    @Override
    public Optional<SettlementRecord> findByBusinessEventForUpdate(String businessEventId) {
        if (businessEventId == null || businessEventId.isBlank()) {
            return Optional.empty();
        }
        return dsl.select(COLUMNS).from(SETTLEMENT)
                .where(BUSINESS_EVENT_ID.eq(businessEventId))
                .limit(1)
                .forUpdate()
                .fetch(this::map).stream().findFirst();
    }

    @Override
    public Optional<SettlementRecord> findByUniqueKey(long tenantId, PublicId orderId,
                                                      SettlementCommand.SettlementKind kind,
                                                      String uniqueSuffix) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(kind, "kind");
        String suffix = uniqueSuffix == null || uniqueSuffix.isBlank()
                ? kind.idempotencySuffix()
                : uniqueSuffix;
        return fetchOne(TENANT.eq(tenantId).and(AGGREGATE_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(KIND.eq(kind.name()))
                .and(UNIQUE_SUFFIX.eq(suffix)));
    }

    @Override
    public List<SettlementRecord> findByOrder(PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return dsl.select(COLUMNS).from(SETTLEMENT)
                .where(AGGREGATE_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .orderBy(REQUESTED_AT, ID)
                .fetch(this::map);
    }

    @Override
    public CursorPage<SettlementRecord> findWithdrawalsByPayerAccount(long tenantId, PublicId payerAccountId,
                                                                     String cursor, int pageSize,
                                                                     Set<SettlementRecord.State> states) {
        Objects.requireNonNull(payerAccountId, "payerAccountId");
        Objects.requireNonNull(states, "states");
        if (pageSize < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须为正");
        }
        Condition condition = TENANT.eq(tenantId)
                .and(PAYER_ACCOUNT_ID.eq(bytes(payerAccountId)))
                .and(KIND.eq(SettlementCommand.SettlementKind.WITHDRAWAL.name()));
        if (!states.isEmpty()) {
            condition = condition.and(STATE.in(states.stream().map(Enum::name).toList()));
        }
        if (cursor != null && !cursor.isBlank()) {
            // 游标负载是上一页最后一条的结算单号：签名 + TTL 与支付订单列表同一套防线。
            PublicId cursorId = PublicId.parse(decodeCursor(cursors, cursor, time.now()));
            condition = condition.and(ID.lt(bytes(cursorId)));
        }
        List<SettlementRecord> fetched = dsl.select(COLUMNS).from(SETTLEMENT)
                .where(condition)
                .orderBy(ID.desc())
                .limit(pageSize + 1)
                .fetch(this::map);
        return pageOf(fetched, pageSize, record -> encodeCursor(cursors, record.settlementId().value(), time.now()));
    }

    @Override
    public CursorPage<SettlementRecord> findWithdrawalsByTenant(long tenantId, String cursor, int pageSize,
                                                                Set<SettlementRecord.State> states) {
        Objects.requireNonNull(states, "states");
        if (pageSize < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须为正");
        }
        Condition condition = TENANT.eq(tenantId)
                .and(KIND.eq(SettlementCommand.SettlementKind.WITHDRAWAL.name()));
        if (!states.isEmpty()) {
            condition = condition.and(STATE.in(states.stream().map(Enum::name).toList()));
        }
        if (cursor != null && !cursor.isBlank()) {
            PublicId cursorId = PublicId.parse(decodeCursor(cursors, cursor, time.now()));
            condition = condition.and(ID.lt(bytes(cursorId)));
        }
        List<SettlementRecord> fetched = dsl.select(COLUMNS).from(SETTLEMENT)
                .where(condition)
                .orderBy(ID.desc())
                .limit(pageSize + 1)
                .fetch(this::map);
        return pageOf(fetched, pageSize, record -> encodeCursor(cursors, record.settlementId().value(), time.now()));
    }

    @Override
    public Optional<SettlementRecord> findById(PublicId settlementId) {
        Objects.requireNonNull(settlementId, "settlementId");
        return fetchOne(ID.eq(UuidBytes.toBytes(settlementId.uuid())));
    }

    @Override
    public SettlementRecord insert(SettlementRecord record) {
        Objects.requireNonNull(record, "record");
        try {
            dsl.insertInto(SETTLEMENT)
                    .set(ID, UuidBytes.toBytes(record.settlementId().uuid()))
                    .set(TENANT, record.tenantId())
                    .set(BUSINESS_EVENT_ID, record.businessEventId())
                    .set(KIND, record.kind().name())
                    .set(UNIQUE_SUFFIX, record.uniqueSuffix())
                    .set(AGGREGATE_TYPE, record.aggregateType())
                    .set(AGGREGATE_ID, UuidBytes.toBytes(record.orderId().uuid()))
                    .set(PAYER_ACCOUNT_ID, bytes(record.payerAccountId()))
                    .set(PAYEE_ACCOUNT_ID, bytes(record.payeeAccountId()))
                    .set(AMOUNT_MINOR, record.amount().minor())
                    .set(CURRENCY, record.amount().currency())
                    .set(STATE, record.state().name())
                    .set(OPERATOR_ID, bytes(record.operatorId()))
                    .set(TRACE_ID, record.traceId())
                    .set(REQUESTED_AT, utc(record.requestedAt()))
                    .set(APPLIED_AT, utc(record.settledAt()))
                    .set(FAILURE_REASON, record.failureReason())
                    .set(CHANNEL_REF, record.channelRef())
                    .set(CHANNEL_ACCEPTED_AT, utc(record.channelAcceptedAt()))
                    .set(VERSION, record.version())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 两条唯一键都指向同一件事：这笔结算的事实已经存在。区分仅为了排障可读。
            throw ErrorCode.SETTLEMENT_ALREADY_DONE.of(byWhichKey(record));
        }
        return record;
    }

    @Override
    public SettlementRecord save(SettlementRecord record, long expectedVersion) {
        Objects.requireNonNull(record, "record");
        MoneyValues.requireNextVersion(record.version(), expectedVersion + 1, "结算记录", record.settlementId());
        int affected = dsl.update(SETTLEMENT)
                .set(STATE, record.state().name())
                .set(APPLIED_AT, utc(record.settledAt()))
                // 失败/驳回原因必须随状态一起落库：合同里的 reviewNote 与后台队列都读这一格。
                .set(FAILURE_REASON, record.failureReason())
                // 渠道受理事实（P0-04）：状态与受理证据同一条 UPDATE，避免"状态已变、受理丢失"。
                .set(CHANNEL_REF, record.channelRef())
                .set(CHANNEL_ACCEPTED_AT, utc(record.channelAcceptedAt()))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(record.settlementId().uuid())))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("结算记录 " + record.settlementId()
                    + " 乐观锁冲突：期望 version=" + expectedVersion);
        }
        return record;
    }

    private String byWhichKey(SettlementRecord record) {
        boolean sameEvent = findByBusinessEvent(record.businessEventId()).isPresent();
        return sameEvent
                ? "幂等键 " + record.businessEventId() + " 已登记结算（uk_settlement_event）"
                : "订单 " + record.orderId() + " 的 " + record.kind() + "（粒度 " + record.uniqueSuffix()
                        + "）已存在结算记录（uk_settlement_scope）";
    }

    private Optional<SettlementRecord> fetchOne(org.jooq.Condition condition) {
        return dsl.select(COLUMNS).from(SETTLEMENT)
                .where(condition)
                .limit(1)
                .fetch(this::map).stream().findFirst();
    }

    private SettlementRecord map(Record row) {
        PublicId settlementId = requireColumn(id(row.get(ID)), "id", "结算记录", null);
        String currency = requireColumn(row.get(CURRENCY), "currency", "结算记录", settlementId);
        return new SettlementRecord(settlementId,
                requireColumn(row.get(BUSINESS_EVENT_ID), "business_event_id", "结算记录", settlementId),
                SettlementCommand.SettlementKind.valueOf(
                        requireColumn(row.get(KIND), "kind", "结算记录", settlementId)),
                requireColumn(row.get(UNIQUE_SUFFIX), "unique_suffix", "结算记录", settlementId),
                requireColumn(row.get(TENANT), "tenant_id", "结算记录", settlementId),
                requireColumn(id(row.get(AGGREGATE_ID)), "aggregate_id", "结算记录", settlementId),
                requireColumn(row.get(AGGREGATE_TYPE), "aggregate_type", "结算记录", settlementId),
                id(row.get(PAYER_ACCOUNT_ID)),
                id(row.get(PAYEE_ACCOUNT_ID)),
                Money.ofMinor(requireColumn(row.get(AMOUNT_MINOR), "amount_minor", "结算记录", settlementId),
                        currency),
                SettlementRecord.State.valueOf(
                        requireColumn(row.get(STATE), "state", "结算记录", settlementId)),
                id(row.get(OPERATOR_ID)),
                row.get(TRACE_ID),
                requireInstant(row.get(REQUESTED_AT), "requested_at", "结算记录", settlementId),
                instant(row.get(APPLIED_AT)),
                row.get(FAILURE_REASON),
                row.get(CHANNEL_REF),
                instant(row.get(CHANNEL_ACCEPTED_AT)),
                requireColumn(row.get(VERSION), "version", "结算记录", settlementId));
    }

    private static Instant instant(java.time.LocalDateTime value) {
        return MoneyValues.instant(value);
    }
}
