package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqReservationRepository} 的 SQL 与映射断言：防超卖的条件扣减、
 * (listing, order) 幂等预占、以及"库存不足必须补偿删除刚插的预约行"。
 */
class JooqReservationRepositoryTest {

    private static final Field<?>[] ROW = {
            field(name("id"), byte[].class),
            field(name("listing_id"), byte[].class),
            field(name("order_id"), byte[].class),
            field(name("quantity"), Integer.class),
            field(name("state"), String.class),
            field(name("expires_at"), LocalDateTime.class)};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_EXPIRES =
            LocalDateTime.ofInstant(T0.plus(Duration.ofMinutes(30)), ZoneOffset.UTC);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final TimeProvider time = () -> T0;
    private final JooqReservationRepository repository =
            new JooqReservationRepository(db.dsl(), time, Duration.ofMinutes(30));

    @Test
    @DisplayName("hold 成功：先插 ACTIVE 预约行，再条件扣库存 available >= ?，返回首次预约")
    void holdInsertsThenConditionallyDecrementsStock() {
        ReservationRepository.Reservation held = repository.hold(ticket()).orElseThrow();

        assertThat(held.consumed()).isFalse();
        assertThat(held.quantity()).isEqualTo(2);
        assertThat(held.expiresAt()).isEqualTo(T0.plus(Duration.ofMinutes(30)));
        assertThat(db.executed()).hasSize(2);
        assertThat(db.executed().get(0).normalised()).startsWith("insert into `secondhand_listing_reservation`");
        assertThat(db.executed().get(0).wherePart().isEmpty()).isTrue();
        assertThat(db.executed().get(1).normalised()).startsWith("update `secondhand_listing_stock`");
        String stockWhere = db.executed().get(1).wherePart();
        assertThat(stockWhere).contains("`listing_id` = ?").contains("`available` >= ?");
        assertThat(Arrays.asList(db.executed().get(1).bindings())).contains(2, 1L);
    }

    @Test
    @DisplayName("库存不足：条件扣减 0 行 → 补偿删除刚插的预约行（限 ACTIVE）→ 返回空")
    void holdCompensatesWhenStockInsufficient() {
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(0);

        assertThat(repository.hold(ticket())).isEmpty();

        assertThat(db.executed()).hasSize(3);
        String deleteSql = db.executed().get(2).normalised();
        assertThat(deleteSql).startsWith("delete from `secondhand_listing_reservation`");
        assertThat(db.executed().get(2).wherePart()).contains("`state` = ?").contains("`order_id` = ?");
        assertThat(Arrays.asList(db.executed().get(2).bindings())).contains("ACTIVE");
    }

    @Test
    @DisplayName("同一 (商品,订单) 重复 hold：唯一键冲突后读回首次预约，不再碰库存")
    void holdIsIdempotentPerListingAndOrder() {
        PublicId reservationId = PublicId.random();
        db.enqueueDuplicateKey("uk_reservation_order");
        db.enqueueRows(ROW, row(reservationId, "ACTIVE"));

        ReservationRepository.Reservation held = repository.hold(ticket()).orElseThrow();

        assertThat(db.statementCount()).isEqualTo(2);
        assertThat(held.reservationId()).isEqualTo(reservationId);
        assertThat(held.quantity()).isEqualTo(2);
        assertThat(db.executed().get(1).wherePart()).contains("`listing_id` = ?").contains("`order_id` = ?");
    }

    @Test
    @DisplayName("已归还的预约不得重新预占：显式 CONFLICT 而不是复活已释放的额度")
    void holdAfterReleaseIsRejected() {
        db.enqueueDuplicateKey("uk_reservation_order");
        db.enqueueRows(ROW, row(PublicId.random(), "RELEASED"));

        assertRejected(ErrorCode.CONFLICT, "已归还", () -> repository.hold(ticket()));
    }

    @Test
    @DisplayName("release：ACTIVE→RELEASED 条件更新即 CAS，0 行返回 false 且不退库存；1 行退回数量")
    void releaseIsCasGuarded() {
        PublicId listingId = PublicId.random();
        PublicId orderId = PublicId.random();
        db.enqueueUpdateCount(0);
        assertThat(repository.release(listingId, orderId, "取消订单")).isFalse();
        assertThat(db.statementCount()).as("没抢到 CAS 就绝不动库存").isEqualTo(1);

        db.enqueueUpdateCount(1);
        db.enqueueRows(new Field<?>[] {field(name("quantity"), Integer.class)}, new Object[] {2});
        assertThat(repository.release(listingId, orderId, "取消订单")).isTrue();

        assertThat(db.executed().get(1).sql()).contains("`released_at`").contains("`release_reason`");
        assertThat(db.executed().get(1).wherePart()).contains("`listing_id` = ?").contains("`order_id` = ?")
                .contains("`state` = ?");
        assertThat(Arrays.asList(db.executed().get(1).bindings())).contains("ACTIVE", "RELEASED");
        assertThat(db.executed().get(3).normalised()).startsWith("update `secondhand_listing_stock`");
        assertThat(db.executed().get(3).wherePart()).contains("`listing_id` = ?");
        assertThat(Arrays.asList(db.executed().get(3).bindings())).contains(2);
    }

    @Test
    @DisplayName("restoreConsumed：CONSUMED→RELEASED 条件更新即 CAS，0 行不重复退库存；1 行退回数量")
    void restoreConsumedIsCasGuarded() {
        PublicId listingId = PublicId.random();
        PublicId orderId = PublicId.random();
        db.enqueueUpdateCount(0);
        assertThat(repository.restoreConsumed(listingId, orderId, "退款完成")).isFalse();
        assertThat(db.statementCount()).as("付款后预约已消费：重复退款不得重复加库存").isEqualTo(1);

        db.enqueueUpdateCount(1);
        db.enqueueRows(new Field<?>[] {field(name("quantity"), Integer.class)}, new Object[] {2});
        assertThat(repository.restoreConsumed(listingId, orderId, "退款完成")).isTrue();

        assertThat(db.executed().get(1).sql()).contains("`released_at`").contains("`release_reason`");
        assertThat(db.executed().get(1).wherePart()).contains("`listing_id` = ?").contains("`order_id` = ?")
                .contains("`state` = ?");
        assertThat(Arrays.asList(db.executed().get(1).bindings())).contains("CONSUMED", "RELEASED");
        assertThat(db.executed().get(3).normalised()).startsWith("update `secondhand_listing_stock`");
        assertThat(Arrays.asList(db.executed().get(3).bindings())).contains(2);
    }

    @Test
    @DisplayName("consume：只有 ACTIVE 预约可转实占，重复消费 0 行返回 false（订单必须走退款）")
    void consumeOnlyFromActive() {
        PublicId listingId = PublicId.random();
        PublicId orderId = PublicId.random();
        db.enqueueUpdateCount(1);
        assertThat(repository.consume(listingId, orderId)).isTrue();
        assertThat(db.wherePart()).contains("`state` = ?").contains("`order_id` = ?");
        assertThat(Arrays.asList(db.lastBindings())).contains("ACTIVE", "CONSUMED");

        db.enqueueUpdateCount(0);
        assertThat(repository.consume(listingId, orderId)).isFalse();
    }

    @Test
    @DisplayName("find：ACTIVE/CONSUMED 可见（consumed 如实映射），RELEASED 不可见")
    void findHidesReleased() {
        PublicId reservationId = PublicId.random();
        db.enqueueRows(ROW, row(reservationId, "ACTIVE"));
        ReservationRepository.Reservation active = repository.find(listing(), order()).orElseThrow();
        assertThat(active.reservationId()).isEqualTo(reservationId);
        assertThat(active.consumed()).isFalse();

        db.enqueueRows(ROW, row(reservationId, "CONSUMED"));
        assertThat(repository.find(listing(), order()).orElseThrow().consumed()).isTrue();

        db.enqueueRows(ROW, row(reservationId, "RELEASED"));
        assertThat(repository.find(listing(), order())).isEmpty();
    }

    @Test
    @DisplayName("ensureStock：INSERT IGNORE 落初值，重放/自愈不改写已有余量")
    void ensureStockInsertsIdempotently() {
        repository.ensureStock(listing(), 1001L, 1);

        assertThat(db.statementCount()).isEqualTo(1);
        assertThat(db.executed().get(0).normalised())
                .startsWith("insert ignore into `secondhand_listing_stock`")
                .as("唯一键冲突即忽略：发布重放不得叠加余量")
                .contains("insert ignore");
        assertThat(Arrays.asList(db.executed().get(0).bindings())).contains(1, 1001L, 0L);
    }

    @Test
    @DisplayName("ensureStock 参数守卫：非正租户或非正初值在入口拒绝")
    void ensureStockRejectsInvalidInput() {
        assertRejected(ErrorCode.VALIDATION_FAILED, "租户", () -> repository.ensureStock(listing(), 0L, 1));
        assertRejected(ErrorCode.VALIDATION_FAILED, "初值", () -> repository.ensureStock(listing(), 1001L, 0));
    }

    @Test
    @DisplayName("TTL 必须为正：非正时长在构造期拒绝")
    void rejectsNonPositiveTtl() {
        assertThatExceptionOfType(com.feige.v2.kernel.error.V2Exception.class)
                .isThrownBy(() -> new JooqReservationRepository(db.dsl(), time, Duration.ZERO));
    }

    // ------------------------------------------------------------------ 造数

    private static ReservationRepository.Ticket ticket() {
        return new ReservationRepository.Ticket(PublicId.random(), PublicId.random(), 1001L, 2,
                "secondhand.place:key-1");
    }

    private static PublicId listing() {
        return PublicId.random();
    }

    private static PublicId order() {
        return PublicId.random();
    }

    private static Object[] row(PublicId reservationId, String state) {
        return new Object[] {UuidBytes.toBytes(reservationId.uuid()), UuidBytes.toBytes(listing().uuid()),
                UuidBytes.toBytes(order().uuid()), 2, state, UTC_EXPIRES};
    }
}
