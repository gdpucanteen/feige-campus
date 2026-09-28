package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireWidth;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_order} 的 jOOQ 仓储：跑腿状态机唯一的落库通道。
 *
 * <p><b>CAS 是并发抢单的唯一裁决</b>：{@link #compareAndSet} 把
 * {@code expectedState + expectVersion} 原样拼进
 * {@code WHERE id = ? AND order_state = ? AND version = ?}，影响行数为 0 返回 false——
 * 两个骑手同时接单时只有一个 UPDATE 能命中，输家由应用层翻译成 {@code OPTIMISTIC_LOCK_CONFLICT}。
 * 聚合构造器还会复核"接单态必须有骑手"，所以任何绕开谓词的写入都造不出双骑手订单。
 *
 * <p>列映射的既定事实：{@code service_type} 在 V2 聚合里没有对应字段（V1 的配送类型分类未进入
 * 状态机），插入写常量 {@code OTHER}；{@code pickup_code}/{@code accept_deadline_at}/{@code due_at}/
 * {@code platform_fee_minor} 聚合同样不建模，写路径不碰（NULL/默认值）。
 */
public final class JooqErrandOrderRepository implements ErrandOrderRepository {

    private static final Table<?> ORDERS = table(name("errand_order"));
    private static final int ORDER_NO_WIDTH = 64;
    private static final int POINT_WIDTH = 255;

    /** V1 的 service_type 分类未进入 V2 聚合，开单按"其他"落库（见类注释）。 */
    static final String SERVICE_TYPE_OTHER = "OTHER";

    private static final Field<byte[]> ID = field(name("errand_order", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_order", "tenant_id"), Long.class);
    private static final Field<String> ORDER_NO = field(name("errand_order", "order_no"), String.class);
    private static final Field<byte[]> PUBLISHER_ID =
            field(name("errand_order", "requester_id"), byte[].class);
    private static final Field<byte[]> RIDER_ID = field(name("errand_order", "rider_id"), byte[].class);
    private static final Field<byte[]> CAMPUS_ID = field(name("errand_order", "campus_id"), byte[].class);
    private static final Field<Integer> REQUIRED_TIER =
            field(name("errand_order", "required_rider_tier"), Integer.class);
    private static final Field<Integer> DISTANCE_METERS =
            field(name("errand_order", "distance_meters"), Integer.class);
    private static final Field<java.time.LocalDateTime> WINDOW_START =
            field(name("errand_order", "service_window_start"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> WINDOW_END =
            field(name("errand_order", "service_window_end"), java.time.LocalDateTime.class);
    private static final Field<String> PICKUP_POINT =
            field(name("errand_order", "pickup_point"), String.class);
    private static final Field<String> DELIVER_TO_POINT =
            field(name("errand_order", "deliver_to_point"), String.class);
    private static final Field<Long> FEE_MINOR = field(name("errand_order", "fee_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("errand_order", "currency"), String.class);
    private static final Field<Long> PAID_MINOR = field(name("errand_order", "paid_minor"), Long.class);
    private static final Field<Long> REFUNDED_MINOR = field(name("errand_order", "refunded_minor"), Long.class);
    private static final Field<byte[]> PAYER_ACCOUNT =
            field(name("errand_order", "payer_account_id"), byte[].class);
    private static final Field<byte[]> HOLDING_ACCOUNT =
            field(name("errand_order", "holding_account_id"), byte[].class);
    private static final Field<Long> RIDER_INCOME_MINOR =
            field(name("errand_order", "rider_income_minor"), Long.class);
    private static final Field<Long> RIDER_DEBIT_MINOR =
            field(name("errand_order", "rider_debit_minor"), Long.class);
    private static final Field<String> ORDER_STATE = field(name("errand_order", "order_state"), String.class);
    private static final Field<String> PAYMENT_STATE =
            field(name("errand_order", "payment_state"), String.class);
    private static final Field<String> SETTLEMENT_STATE =
            field(name("errand_order", "settlement_state"), String.class);
    private static final Field<java.time.LocalDateTime> PAID_AT =
            field(name("errand_order", "paid_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> ACCEPTED_AT =
            field(name("errand_order", "accepted_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> PICKED_UP_AT =
            field(name("errand_order", "picked_up_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> DELIVERED_AT =
            field(name("errand_order", "delivered_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> COMPLETED_AT =
            field(name("errand_order", "completed_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> CANCELLED_AT =
            field(name("errand_order", "cancelled_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("errand_order", "created_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("errand_order", "updated_at"), java.time.LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("errand_order", "version"), Long.class);
    private static final Field<byte[]> PENDING_REFUND_TICKET =
            field(name("errand_order", "pending_refund_ticket"), byte[].class);

    /** 显式类型化投影，列顺序即 map() 的读取顺序。 */
    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ORDER_NO, PUBLISHER_ID, RIDER_ID, CAMPUS_ID,
            REQUIRED_TIER, DISTANCE_METERS, WINDOW_START, WINDOW_END, PICKUP_POINT, DELIVER_TO_POINT,
            FEE_MINOR, CURRENCY, PAID_MINOR, REFUNDED_MINOR, PAYER_ACCOUNT, HOLDING_ACCOUNT,
            RIDER_INCOME_MINOR, RIDER_DEBIT_MINOR,
            ORDER_STATE, PAYMENT_STATE, SETTLEMENT_STATE,
            PAID_AT, ACCEPTED_AT, PICKED_UP_AT, DELIVERED_AT, COMPLETED_AT, CANCELLED_AT,
            CREATED_AT, UPDATED_AT, VERSION, PENDING_REFUND_TICKET};

    private final DSLContext dsl;

    public JooqErrandOrderRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<ErrandOrder> findById(PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return fetchOne(ID.eq(UuidBytes.toBytes(orderId.uuid())));
    }

    @Override
    public boolean insert(ErrandOrder order) {
        Objects.requireNonNull(order, "order");
        requireFreshVersion(order.version(), "跑腿订单", order.orderId());
        requireWidth(order.orderNo(), ORDER_NO_WIDTH, "order_no", "跑腿订单");
        requireWidth(order.pickUpPoint(), POINT_WIDTH, "pickup_point", "跑腿订单");
        requireWidth(order.deliverToPoint(), POINT_WIDTH, "deliver_to_point", "跑腿订单");
        try {
            dsl.insertInto(ORDERS)
                    .set(ID, UuidBytes.toBytes(order.orderId().uuid()))
                    .set(TENANT_ID, order.tenantId())
                    .set(ORDER_NO, order.orderNo())
                    .set(PUBLISHER_ID, UuidBytes.toBytes(order.publisherId().uuid()))
                    .set(RIDER_ID, bytes(order.riderId()))
                    .set(CAMPUS_ID, UuidBytes.toBytes(order.campusId().uuid()))
                    .set(REQUIRED_TIER, order.requiredRiderTier())
                    .set(DISTANCE_METERS, order.distanceMeters())
                    .set(WINDOW_START, utc(order.serviceWindowStart()))
                    .set(WINDOW_END, utc(order.serviceWindowEnd()))
                    .set(PICKUP_POINT, order.pickUpPoint())
                    .set(DELIVER_TO_POINT, order.deliverToPoint())
                    .set(field(name("service_type"), String.class), SERVICE_TYPE_OTHER)
                    .set(FEE_MINOR, order.fee().minor())
                    .set(CURRENCY, order.fee().currency())
                    .set(PAID_MINOR, order.paidAmount().minor())
                    .set(REFUNDED_MINOR, order.refundedAmount().minor())
                    .set(PAYER_ACCOUNT, bytes(order.funds().payerAccountId()))
                    .set(HOLDING_ACCOUNT, bytes(order.funds().holdingAccountId()))
                    .set(RIDER_INCOME_MINOR, order.riderEarning() == null ? null : order.riderEarning().minor())
                    .set(RIDER_DEBIT_MINOR, order.riderDebitAmount() == null ? null : order.riderDebitAmount().minor())
                    .set(ORDER_STATE, order.orderState().name())
                    .set(PAYMENT_STATE, order.paymentState().name())
                    .set(SETTLEMENT_STATE, order.settlementState().name())
                    .set(PAID_AT, utc(order.paidAt()))
                    .set(ACCEPTED_AT, utc(order.acceptedAt()))
                    .set(PICKED_UP_AT, utc(order.pickedUpAt()))
                    .set(DELIVERED_AT, utc(order.deliveredAt()))
                    .set(COMPLETED_AT, utc(order.completedAt()))
                    .set(CANCELLED_AT, utc(order.cancelledAt()))
                    .set(CREATED_AT, utc(order.createdAt()))
                    .set(UPDATED_AT, utc(order.createdAt()))
                    .set(PENDING_REFUND_TICKET, bytes(order.pendingRefundTicket()))
                    .set(VERSION, order.version())
                    .execute();
        } catch (RuntimeException ex) {
            // 正常 INSERT + 只按数据库判定的唯一键冲突分类；其余错误原样上抛（铁律：禁 INSERT IGNORE）。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public boolean compareAndSet(ErrandOrder next, ErrandOrderState expectedState, long expectVersion) {
        Objects.requireNonNull(next, "next");
        requireNextVersion(next.version(), expectVersion + 1, "跑腿订单", next.orderId());
        int affected = dsl.update(ORDERS)
                .set(RIDER_ID, bytes(next.riderId()))
                .set(PAID_MINOR, next.paidAmount().minor())
                .set(REFUNDED_MINOR, next.refundedAmount().minor())
                .set(PAYER_ACCOUNT, bytes(next.funds().payerAccountId()))
                .set(HOLDING_ACCOUNT, bytes(next.funds().holdingAccountId()))
                .set(RIDER_INCOME_MINOR, next.riderEarning() == null ? null : next.riderEarning().minor())
                .set(RIDER_DEBIT_MINOR, next.riderDebitAmount() == null ? null : next.riderDebitAmount().minor())
                .set(ORDER_STATE, next.orderState().name())
                .set(PAYMENT_STATE, next.paymentState().name())
                .set(SETTLEMENT_STATE, next.settlementState().name())
                .set(PAID_AT, utc(next.paidAt()))
                .set(ACCEPTED_AT, utc(next.acceptedAt()))
                .set(PICKED_UP_AT, utc(next.pickedUpAt()))
                .set(DELIVERED_AT, utc(next.deliveredAt()))
                .set(COMPLETED_AT, utc(next.completedAt()))
                .set(CANCELLED_AT, utc(next.cancelledAt()))
                .set(PENDING_REFUND_TICKET, bytes(next.pendingRefundTicket()))
                .set(UPDATED_AT, utc(latestFact(next)))
                .set(VERSION, expectVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.orderId().uuid())))
                .and(ORDER_STATE.eq(expectedState.name()))
                .and(VERSION.eq(expectVersion))
                .execute();
        return affected > 0;
    }

    @Override
    public Optional<ErrandOrder> findByOrderNo(long tenantId, String orderNo) {
        Objects.requireNonNull(orderNo, "orderNo");
        return fetchOne(TENANT_ID.eq(tenantId).and(ORDER_NO.eq(orderNo)));
    }

    /**
     * 当日接单量的唯一来源（{@code [from, to)} 半开区间，避免跨日边界重复计入）。
     *
     * <p>按 {@code accepted_at} 事实计而不是按状态计：接单后被取消的单依然占用过骑手的运力，
     * 用状态过滤会让"接单—取消—再接单"把配额刷穿。
     */
    @Override
    public int countAcceptedBetween(long tenantId, PublicId riderId, Instant from, Instant to) {
        Objects.requireNonNull(riderId, "riderId");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Integer counted = dsl.selectCount()
                .from(ORDERS)
                .where(TENANT_ID.eq(tenantId)
                        .and(RIDER_ID.eq(UuidBytes.toBytes(riderId.uuid())))
                        .and(ACCEPTED_AT.ge(utc(from)))
                        .and(ACCEPTED_AT.lt(utc(to))))
                .fetchOne(0, Integer.class);
        // count(*) 不返回 null，但显式处理比让拆箱 NPE 成为"不可能路径"更诚实：
        // 一旦有人把这行改成带 outer join 的写法，null 就是真 bug。
        if (counted == null) {
            throw ErrorCode.INTERNAL_ERROR.of("骑手当日接单量统计未返回结果");
        }
        return counted;
    }

    /**
     * 我发布的 / 我接的：租户与当事人两把锁同时进 {@code WHERE}，游标按 ID 升序推进（UUIDv7 即创建序）。
     *
     * <p>角色决定谓词列而不是"两列 OR"：{@code PUBLISHER} 走 {@code requester_id}、{@code RIDER} 走
     * {@code rider_id}，与 {@code JooqSecondhandOrderRepository.findPageByParty} 同一条口径，
     * 也让 {@code idx_errand_rider} 这类单列索引能被真正命中。
     */
    @Override
    public CursorPage<ErrandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId, String cursor,
                                                   int pageSize) {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(partyId, "partyId");
        Field<byte[]> party = role == PartyRole.PUBLISHER ? PUBLISHER_ID : RIDER_ID;
        return scan(TENANT_ID.eq(tenantId).and(party.eq(UuidBytes.toBytes(partyId.uuid()))), cursor, pageSize);
    }

    /** 接单广场谓词：本校 + 已支付（PAID）+ 尚无骑手。租户必须在谓词里，跨校订单绝不下发。 */
    @Override
    public CursorPage<ErrandOrder> findOpenPool(long tenantId, String cursor, int pageSize) {
        return scan(TENANT_ID.eq(tenantId)
                .and(ORDER_STATE.eq(ErrandOrderState.PAID.name()))
                .and(RIDER_ID.isNull()), cursor, pageSize);
    }

    @Override
    public CursorPage<ErrandOrder> findPaidUnacceptedBefore(Instant paidBefore, String cursor, int limit) {
        return scan(ORDER_STATE.eq(ErrandOrderState.PAID.name())
                .and(RIDER_ID.isNull())
                .and(PAID_AT.isNotNull())
                .and(PAID_AT.le(utc(paidBefore))), cursor, limit);
    }

    @Override
    public CursorPage<ErrandOrder> findAwaitingPaymentBefore(Instant createdBefore, String cursor, int limit) {
        return scan(ORDER_STATE.eq(ErrandOrderState.CREATED.name())
                .and(CREATED_AT.le(utc(createdBefore))), cursor, limit);
    }

    @Override
    public CursorPage<ErrandOrder> findDeliveredBefore(Instant deliveredBefore, String cursor, int limit) {
        return scan(ORDER_STATE.eq(ErrandOrderState.DELIVERED.name())
                .and(DELIVERED_AT.isNotNull())
                .and(DELIVERED_AT.le(utc(deliveredBefore))), cursor, limit);
    }

    @Override
    public CursorPage<ErrandOrder> findAwaitingSettlementBefore(Instant requestedBefore, String cursor, int limit) {
        return scan(ORDER_STATE.eq(ErrandOrderState.COMPLETED.name())
                .and(SETTLEMENT_STATE.ne(SettlementState.SETTLED.name()))
                .and(COMPLETED_AT.isNotNull())
                .and(COMPLETED_AT.le(utc(requestedBefore))), cursor, limit);
    }

    // ------------------------------------------------------------------ 内部

    private CursorPage<ErrandOrder> scan(Condition predicate, String cursor, int limit) {
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<ErrandOrder> fetched = dsl.select(COLUMNS)
                .from(ORDERS)
                .where(condition)
                .orderBy(ID)
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, order -> order.orderId().value());
    }

    private Optional<ErrandOrder> fetchOne(Condition condition) {
        return dsl.select(COLUMNS)
                .from(ORDERS)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private ErrandOrder map(Record row) {
        PublicId orderId = requireColumn(id(row.get(ID)), "id", "跑腿订单", null);
        return new ErrandOrder(
                orderId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "跑腿订单", orderId),
                requireColumn(row.get(ORDER_NO), "order_no", "跑腿订单", orderId),
                requireColumn(id(row.get(PUBLISHER_ID)), "requester_id", "跑腿订单", orderId),
                id(row.get(RIDER_ID)),
                requireColumn(id(row.get(CAMPUS_ID)), "campus_id", "跑腿订单", orderId),
                requireColumn(row.get(REQUIRED_TIER), "required_rider_tier", "跑腿订单", orderId),
                requireColumn(row.get(DISTANCE_METERS), "distance_meters", "跑腿订单", orderId),
                requireInstant(row.get(WINDOW_START), "service_window_start", "跑腿订单", orderId),
                requireInstant(row.get(WINDOW_END), "service_window_end", "跑腿订单", orderId),
                requireColumn(row.get(PICKUP_POINT), "pickup_point", "跑腿订单", orderId),
                requireColumn(row.get(DELIVER_TO_POINT), "deliver_to_point", "跑腿订单", orderId),
                new ErrandOrder.Funds(
                        money(row, FEE_MINOR, CURRENCY, orderId),
                        money(row, PAID_MINOR, CURRENCY, orderId),
                        money(row, REFUNDED_MINOR, CURRENCY, orderId),
                        minor(row, RIDER_INCOME_MINOR, CURRENCY, orderId),
                        minor(row, RIDER_DEBIT_MINOR, CURRENCY, orderId),
                        id(row.get(PAYER_ACCOUNT)),
                        id(row.get(HOLDING_ACCOUNT))),
                new ErrandOrder.Status(
                        ErrandOrderState.valueOf(requireColumn(row.get(ORDER_STATE), "order_state", "跑腿订单",
                                orderId)),
                        PaymentState.valueOf(requireColumn(row.get(PAYMENT_STATE), "payment_state", "跑腿订单",
                                orderId)),
                        SettlementState.valueOf(requireColumn(row.get(SETTLEMENT_STATE), "settlement_state",
                                "跑腿订单", orderId))),
                new ErrandOrder.Timeline(
                        requireInstant(row.get(CREATED_AT), "created_at", "跑腿订单", orderId),
                        instant(row.get(PAID_AT)),
                        instant(row.get(ACCEPTED_AT)),
                        instant(row.get(PICKED_UP_AT)),
                        instant(row.get(DELIVERED_AT)),
                        instant(row.get(COMPLETED_AT)),
                        instant(row.get(CANCELLED_AT))),
                requireColumn(row.get(VERSION), "version", "跑腿订单", orderId),
                id(row.get(PENDING_REFUND_TICKET)));
    }

    private static Money money(Record row, Field<Long> minor, Field<String> currency, PublicId orderId) {
        return Money.ofMinor(requireColumn(row.get(minor), minor.getName(), "跑腿订单", orderId),
                requireColumn(row.get(currency), currency.getName(), "跑腿订单", orderId));
    }

    /** 可空金额列：NULL 是"未固化"（未完成/未违约），不得折算成 0 元事实。 */
    private static Money minor(Record row, Field<Long> minorColumn, Field<String> currency, PublicId orderId) {
        Long value = row.get(minorColumn);
        return value == null ? null
                : Money.ofMinor(value, requireColumn(row.get(currency), currency.getName(), "跑腿订单", orderId));
    }

    /** 写入侧的 updated_at：取时间线上最新的事实时刻。 */
    static Instant latestFact(ErrandOrder order) {
        Instant latest = order.createdAt();
        for (Instant candidate : new Instant[] {order.paidAt(), order.acceptedAt(), order.pickedUpAt(),
                order.deliveredAt(), order.completedAt(), order.cancelledAt()}) {
            if (candidate != null && candidate.isAfter(latest)) {
                latest = candidate;
            }
        }
        return latest;
    }
}
