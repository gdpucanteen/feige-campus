package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code secondhand_listing_reservation} + {@code secondhand_listing_stock} 的 jOOQ 仓储：防超卖。
 *
 * <p>V1 的并发下单能同时通过库存判断，是因为"查余量→扣减"两步之间没有谓词。这里扣减是单条
 * 条件更新 {@code UPDATE stock SET available = available - ? WHERE listing_id = ? AND available >= ?}：
 * 影响行数为 0 就是库存不足，不存在读到的旧值。
 *
 * <p>预约幂等靠 {@code uk_reservation_order (listing_id, order_id)}：同一 (商品, 订单) 的重复
 * {@link #hold} 走唯一键冲突 → 读回首次预约原样返回，绝不第二次扣库存。行仍是 ACTIVE/CONSUMED
 * 才算"首次预约"；RELEASED 后再 hold 属于状态机之外的非法重入，显式拒绝而不是复活已归还的额度。
 * 库存不足时补偿删除刚插入的预约行（条件限定 state='ACTIVE'），即使外层事务缺失也不会留下
 * "有预约、无扣减"的悬空行。
 *
 * <p>stock 行由商品发布流程写初值；缺行与"库存不足"同样返回空——预占宁可保守，也不虚构余量。
 */
public final class JooqReservationRepository implements ReservationRepository {

    private static final Table<?> RESERVATIONS = table(name("secondhand_listing_reservation"));
    private static final Table<?> STOCK = table(name("secondhand_listing_stock"));

    static final String STATE_ACTIVE = "ACTIVE";
    static final String STATE_CONSUMED = "CONSUMED";
    static final String STATE_RELEASED = "RELEASED";

    private static final Field<byte[]> RESERVATION_ID = field(name("secondhand_listing_reservation", "id"),
            byte[].class);
    private static final Field<Long> TENANT_ID = field(name("secondhand_listing_reservation", "tenant_id"),
            Long.class);
    private static final Field<byte[]> LISTING_ID = field(name("secondhand_listing_reservation", "listing_id"),
            byte[].class);
    private static final Field<byte[]> ORDER_ID = field(name("secondhand_listing_reservation", "order_id"),
            byte[].class);
    private static final Field<Integer> QUANTITY = field(name("secondhand_listing_reservation", "quantity"),
            Integer.class);
    private static final Field<String> IDEMPOTENCY_KEY =
            field(name("secondhand_listing_reservation", "idempotency_key"), String.class);
    private static final Field<String> STATE = field(name("secondhand_listing_reservation", "state"), String.class);
    private static final Field<java.time.LocalDateTime> EXPIRES_AT =
            field(name("secondhand_listing_reservation", "expires_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> RELEASED_AT =
            field(name("secondhand_listing_reservation", "released_at"), java.time.LocalDateTime.class);
    private static final Field<String> RELEASE_REASON =
            field(name("secondhand_listing_reservation", "release_reason"), String.class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("secondhand_listing_reservation", "created_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("secondhand_listing_reservation", "updated_at"), java.time.LocalDateTime.class);

    private static final Field<byte[]> STOCK_LISTING_ID = field(name("secondhand_listing_stock", "listing_id"),
            byte[].class);
    private static final Field<Long> STOCK_TENANT_ID = field(name("secondhand_listing_stock", "tenant_id"),
            Long.class);
    private static final Field<Integer> AVAILABLE = field(name("secondhand_listing_stock", "available"),
            Integer.class);
    private static final Field<Long> STOCK_VERSION = field(name("secondhand_listing_stock", "version"), Long.class);
    private static final Field<java.time.LocalDateTime> STOCK_UPDATED_AT =
            field(name("secondhand_listing_stock", "updated_at"), java.time.LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {RESERVATION_ID, LISTING_ID, ORDER_ID, QUANTITY, STATE, EXPIRES_AT};

    private static final int RELEASE_REASON_WIDTH = 128;

    private final DSLContext dsl;
    private final TimeProvider time;
    private final Duration reservationTtl;

    public JooqReservationRepository(DSLContext dsl, TimeProvider time, Duration reservationTtl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
        this.reservationTtl = Objects.requireNonNull(reservationTtl, "reservationTtl");
        if (reservationTtl.isNegative() || reservationTtl.isZero()) {
            throw ErrorCode.VALIDATION_FAILED.of("预约 TTL 必须为正: " + reservationTtl);
        }
    }

    @Override
    public void ensureStock(PublicId listingId, long tenantId, int available) {
        Objects.requireNonNull(listingId, "listingId");
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("库存行租户非法: " + tenantId);
        }
        if (available < 1 || available > 1_000) {
            throw ErrorCode.VALIDATION_FAILED.of("库存初值必须在 1~1000 件之间: " + available);
        }
        // ON DUPLICATE KEY IGNORE：发布重放与崩溃自愈补种都安全——绝不改写已被并发扣减的余量。
        dsl.insertInto(STOCK)
                .set(STOCK_LISTING_ID, UuidBytes.toBytes(listingId.uuid()))
                .set(STOCK_TENANT_ID, tenantId)
                .set(AVAILABLE, available)
                .set(STOCK_VERSION, 0L)
                .set(STOCK_UPDATED_AT, utc(time.now()))
                .onDuplicateKeyIgnore()
                .execute();
    }

    @Override
    public int availableStock(PublicId listingId, long tenantId) {
        Integer available = dsl.select(AVAILABLE).from(STOCK)
                .where(STOCK_LISTING_ID.eq(UuidBytes.toBytes(Objects.requireNonNull(listingId, "listingId").uuid())))
                .and(STOCK_TENANT_ID.eq(tenantId)).fetchOne(AVAILABLE);
        return available == null ? 0 : available;
    }

    @Override
    public boolean compareAndSetAvailable(PublicId listingId, long tenantId, int expectedAvailable, int available) {
        return dsl.update(STOCK)
                .set(AVAILABLE, available)
                .set(STOCK_VERSION, STOCK_VERSION.add(1L))
                .set(STOCK_UPDATED_AT, utc(time.now()))
                .where(STOCK_LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(STOCK_TENANT_ID.eq(tenantId))
                .and(AVAILABLE.eq(expectedAvailable))
                .execute() == 1;
    }

    @Override
    public Map<PublicId, Integer> availableStock(long tenantId, List<PublicId> listingIds) {
        Objects.requireNonNull(listingIds, "listingIds");
        if (listingIds.isEmpty()) return Map.of();
        Map<PublicId, Integer> result = new LinkedHashMap<>();
        dsl.select(STOCK_LISTING_ID, AVAILABLE).from(STOCK)
                .where(STOCK_TENANT_ID.eq(tenantId))
                .and(STOCK_LISTING_ID.in(listingIds.stream()
                        .map(id -> UuidBytes.toBytes(Objects.requireNonNull(id, "listingId").uuid())).toList()))
                .fetch(row -> result.put(id(row.get(STOCK_LISTING_ID)), row.get(AVAILABLE)));
        return Map.copyOf(result);
    }

    @Override
    public int activeReservations(PublicId listingId, long tenantId) {
        Integer count = dsl.selectCount().from(RESERVATIONS)
                .where(LISTING_ID.eq(UuidBytes.toBytes(Objects.requireNonNull(listingId, "listingId").uuid())))
                .and(TENANT_ID.eq(tenantId)).and(STATE.eq(STATE_ACTIVE)).fetchOne(0, Integer.class);
        return count == null ? 0 : count;
    }

    @Override
    public Optional<Reservation> hold(Ticket ticket) {
        Objects.requireNonNull(ticket, "ticket");
        Instant now = time.now();
        Instant expiresAt = now.plus(reservationTtl);
        PublicId reservationId = PublicId.random();
        try {
            dsl.insertInto(RESERVATIONS)
                    .set(RESERVATION_ID, UuidBytes.toBytes(reservationId.uuid()))
                    .set(TENANT_ID, ticket.tenantId())
                    .set(LISTING_ID, UuidBytes.toBytes(ticket.listingId().uuid()))
                    .set(ORDER_ID, UuidBytes.toBytes(ticket.orderId().uuid()))
                    .set(QUANTITY, ticket.quantity())
                    .set(IDEMPOTENCY_KEY, ticket.idempotencyKey())
                    .set(STATE, STATE_ACTIVE)
                    .set(EXPIRES_AT, utc(expiresAt))
                    .set(CREATED_AT, utc(now))
                    .set(UPDATED_AT, utc(now))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return existingOrReject(ticket);
        }
        if (decrementStock(ticket, now)) {
            return Optional.of(new Reservation(reservationId, ticket.listingId(), ticket.orderId(),
                    ticket.quantity(), expiresAt, false));
        }
        compensateInactive(ticket, now);
        return Optional.empty();
    }

    @Override
    public boolean release(PublicId listingId, PublicId orderId, String reason) {
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(orderId, "orderId");
        Instant now = time.now();
        // 条件更新即 CAS：只有仍处于 ACTIVE 的行会被本调用归还，并发双重释放只有一个胜出。
        int affected = dsl.update(RESERVATIONS)
                .set(STATE, STATE_RELEASED)
                .set(RELEASED_AT, utc(now))
                .set(RELEASE_REASON, CommerceValues.truncate(reason, RELEASE_REASON_WIDTH))
                .set(UPDATED_AT, utc(now))
                .where(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(STATE.eq(STATE_ACTIVE))
                .execute();
        if (affected == 0) {
            return false;
        }
        Integer quantity = dsl.select(QUANTITY)
                .from(RESERVATIONS)
                .where(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .fetchOne(QUANTITY);
        if (quantity != null) {
            // 走到这里说明本调用刚刚赢得 ACTIVE→RELEASED 的 CAS，归还额度不会与其他释放并发竞争。
            dsl.update(STOCK)
                    .set(AVAILABLE, AVAILABLE.add(quantity))
                    .set(STOCK_VERSION, STOCK_VERSION.add(1L))
                    .set(STOCK_UPDATED_AT, utc(now))
                    .where(STOCK_LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                    .execute();
        }
        return true;
    }

    @Override
    public boolean restoreConsumed(PublicId listingId, PublicId orderId, String reason) {
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(orderId, "orderId");
        Instant now = time.now();
        // 与 release 同一 CAS 语义，只是起点换成 CONSUMED：付款后预约不会因取消/超时被误归还，
        // 只有退款终态显式调用本方法才会把库存加回去。
        int affected = dsl.update(RESERVATIONS)
                .set(STATE, STATE_RELEASED)
                .set(RELEASED_AT, utc(now))
                .set(RELEASE_REASON, CommerceValues.truncate(reason, RELEASE_REASON_WIDTH))
                .set(UPDATED_AT, utc(now))
                .where(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(STATE.eq(STATE_CONSUMED))
                .execute();
        if (affected == 0) {
            return false;
        }
        Integer quantity = dsl.select(QUANTITY)
                .from(RESERVATIONS)
                .where(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .fetchOne(QUANTITY);
        if (quantity != null) {
            dsl.update(STOCK)
                    .set(AVAILABLE, AVAILABLE.add(quantity))
                    .set(STOCK_VERSION, STOCK_VERSION.add(1L))
                    .set(STOCK_UPDATED_AT, utc(now))
                    .where(STOCK_LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                    .execute();
        }
        return true;
    }

    @Override
    public boolean consume(PublicId listingId, PublicId orderId) {
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(orderId, "orderId");
        int affected = dsl.update(RESERVATIONS)
                .set(STATE, STATE_CONSUMED)
                .set(UPDATED_AT, utc(time.now()))
                .where(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(STATE.eq(STATE_ACTIVE))
                .execute();
        return affected > 0;
    }

    @Override
    public Optional<Reservation> find(PublicId listingId, PublicId orderId) {
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(orderId, "orderId");
        Record row = dsl.select(COLUMNS)
                .from(RESERVATIONS)
                .where(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .fetchOne();
        if (row == null || STATE_RELEASED.equals(row.get(STATE))) {
            // 已归还的预约对调用方不可见：与"释放后库存即时可用"的语义一致。
            return Optional.empty();
        }
        return Optional.of(map(row));
    }

    // ------------------------------------------------------------------ 内部

    private Optional<Reservation> existingOrReject(Ticket ticket) {
        Record row = dsl.select(COLUMNS)
                .from(RESERVATIONS)
                .where(LISTING_ID.eq(UuidBytes.toBytes(ticket.listingId().uuid())))
                .and(ORDER_ID.eq(UuidBytes.toBytes(ticket.orderId().uuid())))
                .fetchOne();
        if (row == null) {
            // 冲突行随后被删除/不可见属于竞态窗口：让调用方重试，而不是当成"库存不足"。
            throw ErrorCode.CONFLICT.of("预约唯一键冲突但读不到行（可能被并发释放）: "
                    + ticket.listingId() + "/" + ticket.orderId());
        }
        if (STATE_RELEASED.equals(row.get(STATE))) {
            throw ErrorCode.CONFLICT.of("预约 " + id(row.get(RESERVATION_ID))
                    + " 已归还，同一订单不得重新预占（请走新订单）");
        }
        return Optional.of(map(row));
    }

    private boolean decrementStock(Ticket ticket, Instant now) {
        int affected = dsl.update(STOCK)
                .set(AVAILABLE, AVAILABLE.subtract(ticket.quantity()))
                .set(STOCK_VERSION, STOCK_VERSION.add(1L))
                .set(STOCK_UPDATED_AT, utc(now))
                .where(STOCK_LISTING_ID.eq(UuidBytes.toBytes(ticket.listingId().uuid())))
                .and(AVAILABLE.ge(ticket.quantity()))
                .execute();
        return affected > 0;
    }

    private void compensateInactive(Ticket ticket, Instant now) {
        dsl.deleteFrom(RESERVATIONS)
                .where(LISTING_ID.eq(UuidBytes.toBytes(ticket.listingId().uuid())))
                .and(ORDER_ID.eq(UuidBytes.toBytes(ticket.orderId().uuid())))
                .and(STATE.eq(STATE_ACTIVE))
                .execute();
    }

    private static Reservation map(Record row) {
        PublicId reservationId = requireColumn(id(row.get(RESERVATION_ID)), "id", "库存预约", null);
        boolean consumed = STATE_CONSUMED.equals(requireColumn(row.get(STATE), "state", "库存预约", reservationId));
        return new Reservation(
                reservationId,
                requireColumn(id(row.get(LISTING_ID)), "listing_id", "库存预约", reservationId),
                requireColumn(id(row.get(ORDER_ID)), "order_id", "库存预约", reservationId),
                requireColumn(row.get(QUANTITY), "quantity", "库存预约", reservationId),
                requireInstant(row.get(EXPIRES_AT), "expires_at", "库存预约", reservationId),
                consumed);
    }
}
