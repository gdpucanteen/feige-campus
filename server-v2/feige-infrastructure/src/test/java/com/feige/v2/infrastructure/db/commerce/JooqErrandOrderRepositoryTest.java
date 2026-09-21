package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Locale;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqErrandOrderRepository} 的 SQL 与映射断言。
 *
 * <p>重点：并发抢单的 CAS 谓词（两个骑手同时 UPDATE，只有一个能命中）、
 * {@code rider_id IS NULL} 的无人接单扫描、以及聚合里没有的 V1 列（service_type）写常量。
 */
class JooqErrandOrderRepositoryTest {

    /** 与仓储投影一致的显式列清单。 */
    private static final Field<?>[] ROW = {
            field(name("id"), byte[].class),
            field(name("tenant_id"), Long.class),
            field(name("order_no"), String.class),
            field(name("requester_id"), byte[].class),
            field(name("rider_id"), byte[].class),
            field(name("campus_id"), byte[].class),
            field(name("required_rider_tier"), Integer.class),
            field(name("distance_meters"), Integer.class),
            field(name("service_window_start"), LocalDateTime.class),
            field(name("service_window_end"), LocalDateTime.class),
            field(name("pickup_point"), String.class),
            field(name("deliver_to_point"), String.class),
            field(name("fee_minor"), Long.class),
            field(name("currency"), String.class),
            field(name("paid_minor"), Long.class),
            field(name("refunded_minor"), Long.class),
            field(name("payer_account_id"), byte[].class),
            field(name("holding_account_id"), byte[].class),
            field(name("rider_income_minor"), Long.class),
            field(name("rider_debit_minor"), Long.class),
            field(name("order_state"), String.class),
            field(name("payment_state"), String.class),
            field(name("settlement_state"), String.class),
            field(name("paid_at"), LocalDateTime.class),
            field(name("accepted_at"), LocalDateTime.class),
            field(name("picked_up_at"), LocalDateTime.class),
            field(name("delivered_at"), LocalDateTime.class),
            field(name("completed_at"), LocalDateTime.class),
            field(name("cancelled_at"), LocalDateTime.class),
            field(name("created_at"), LocalDateTime.class),
            field(name("updated_at"), LocalDateTime.class),
            field(name("version"), Long.class),
            field(name("pending_refund_ticket"), byte[].class)};

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final PublicId CAMPUS = PublicId.random();

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqErrandOrderRepository repository = new JooqErrandOrderRepository(db.dsl());

    @Test
    @DisplayName("insert 绑定开单事实：订单号/校园/服务窗/取送点，service_type 写 OTHER，version=1")
    void insertBindsEveryAggregateFact() {
        ErrandOrder order = newOrder(PublicId.random());

        assertThat(repository.insert(order)).isTrue();

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("insert into `errand_order`");
        assertThat(sql).contains("`order_no`").contains("`campus_id`").contains("`service_window_start`")
                .contains("`deliver_to_point`").contains("`rider_debit_minor`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(34);
        assertThat(bindings[1]).isEqualTo(1001L);
        assertThat(bindings[2]).isEqualTo("ER-1001-20260919-00000001");
        assertThat(bindings[5]).isEqualTo(UuidBytes.toBytes(CAMPUS.uuid()));
        assertThat(bindings[6]).isEqualTo(1);
        assertThat(bindings[7]).isEqualTo(800);
        assertThat(bindings[12]).isEqualTo("OTHER");
        assertThat(bindings[13]).isEqualTo(300L);
        assertThat(bindings[21]).isEqualTo("CREATED");
        assertThat(bindings[22]).isEqualTo("UNPAID");
        assertThat(bindings[23]).isEqualTo("NOT_SETTLED");
        assertThat((byte[]) bindings[32]).as("开单没有在途退款命令，工单列必须留 NULL 而不是零值字节")
                .isNull();
        assertThat(bindings[33]).isEqualTo(1L);
    }

    @Test
    @DisplayName("insert 只认数据库判定的唯一键冲突：1062 → false，其余错误原样上抛")
    void insertClassifiesOnlyRealDuplicateKeys() {
        db.enqueueDuplicateKey("uk_errand_order_no");
        assertThat(repository.insert(newOrder(PublicId.random()))).isFalse();

        db.enqueueFailure(new IllegalStateException("not null violation"));
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> repository.insert(newOrder(PublicId.random())));
    }

    @Test
    @DisplayName("抢单 CAS：WHERE id+order_state+version，SET rider_id 与 version=期望+1；0 行 = 抢单失败")
    void casForRiderAcceptanceBindsPredicates() {
        ErrandOrder paid = paidOrder();
        PublicId riderId = PublicId.random();
        ErrandOrder accepted = paid.accept(new ErrandOrder.RiderAcceptance(riderId, T0.plusSeconds(90)),
                eligibility(paid, riderId),
                Supervision.byParty(riderId, ActorRole.STUDENT, "抢单", T0.plusSeconds(90)),
                ErrandOrderState.PAID, paid.version());
        db.enqueueUpdateCount(1);

        assertThat(repository.compareAndSet(accepted, ErrandOrderState.PAID, paid.version())).isTrue();

        assertThat(db.setPart()).contains("`version` = ?").contains("`order_state` = ?")
                .contains("`accepted_at` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`order_state` = ?").contains("`version` = ?");
        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(22);
        assertThat((byte[]) bindings[0]).isEqualTo(UuidBytes.toBytes(riderId.uuid()));
        assertThat(bindings[7]).isEqualTo("ACCEPTED");
        assertThat(bindings[11]).isEqualTo(LocalDateTime.ofInstant(T0.plusSeconds(90), ZoneOffset.UTC));
        assertThat((byte[]) bindings[16]).as("CAS 必须把在途退款工单整列重写，否则重启后在途事实丢失")
                .isNull();
        assertThat(bindings[18]).isEqualTo(3L);
        assertThat((byte[]) bindings[19]).isEqualTo(UuidBytes.toBytes(paid.orderId().uuid()));
        assertThat(bindings[20]).isEqualTo("PAID");
        assertThat(bindings[21]).isEqualTo(paid.version());

        db.enqueueUpdateCount(0);
        assertThat(repository.compareAndSet(accepted, ErrandOrderState.PAID, paid.version()))
                .as("并发下另一个骑手已改行，本 UPDATE 影响行数为 0")
                .isFalse();
    }

    @Test
    @DisplayName("findById 还原接单态聚合：骑手、金额账户与三轴状态都要对得上")
    void findByIdMapsRowBack() {
        PublicId orderId = PublicId.random();
        PublicId riderId = PublicId.random();
        PublicId payer = PublicId.random();
        PublicId holding = PublicId.random();
        db.enqueueRows(ROW, acceptedRow(orderId, riderId, payer, holding));

        ErrandOrder loaded = repository.findById(orderId).orElseThrow();

        assertThat(loaded.orderState()).isEqualTo(ErrandOrderState.ACCEPTED);
        assertThat(loaded.paymentState()).isEqualTo(PaymentState.PAID);
        assertThat(loaded.settlementState()).isEqualTo(SettlementState.NOT_SETTLED);
        assertThat(loaded.riderId()).isEqualTo(riderId);
        assertThat(loaded.paidAmount()).isEqualTo(Money.ofCnyMinor(300));
        assertThat(loaded.funds().payerAccountId()).isEqualTo(payer);
        assertThat(loaded.acceptedAt()).isEqualTo(T0.plusSeconds(90));
        assertThat(loaded.riderEarning()).isNull();
        assertThat(loaded.refundable()).isEqualTo(Money.ofCnyMinor(300));
    }

    @Test
    @DisplayName("V27 在途退款工单往返：列必须读回聚合，回执落地的 CAS 再把它清成 NULL")
    void pendingRefundTicketRoundTripsThroughTheColumn() {
        PublicId orderId = PublicId.random();
        PublicId ticket = PublicId.random();
        Object[] row = acceptedRow(orderId, PublicId.random(), PublicId.random(), PublicId.random());
        row[20] = "CANCELLED";                                // order_state
        row[21] = "REFUND_REQUESTED";                         // payment_state（工单只在这个态下合法）
        row[28] = LocalDateTime.ofInstant(T0.plusSeconds(100), ZoneOffset.UTC);  // cancelled_at（终止态必填）
        row[32] = UuidBytes.toBytes(ticket.uuid());           // pending_refund_ticket（投影最后一列）
        db.enqueueRows(ROW, row);

        ErrandOrder loaded = repository.findById(orderId).orElseThrow();
        assertThat(loaded.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(loaded.pendingRefundTicket())
                .as("读不回工单就等于把\"命令已投出\"这条事实丢掉，重启后再审一次就是第二次出账")
                .isEqualTo(ticket);

        Supervision channel = Supervision.bySystem(PublicId.random(), "refund.receipt", "msg-errand-1",
                T0.plusSeconds(120));
        ErrandOrder refunded = loaded.confirmRefund(new ErrandOrder.RefundTicket(ticket, loaded.paidAmount(),
                "全额退款到账"), channel, loaded.orderState(), loaded.version());
        db.enqueueUpdateCount(1);
        assertThat(repository.compareAndSet(refunded, loaded.orderState(), loaded.version())).isTrue();
        // executed() 的第 0 条是上面 findById 的投影，第 1 条才是这次 CAS。
        assertThat((byte[]) db.executed().get(1).bindings()[16])
                .as("回执落地必须把在途工单清成 NULL，否则这单永远退不了下一笔")
                .isNull();
    }

    @Test
    @DisplayName("读路径缺列必须报可定位错误：NULL 的 campus_id 撑不起聚合不变量")
    void nullColumnsFailLoudly() {
        PublicId orderId = PublicId.random();
        Object[] row = acceptedRow(orderId, PublicId.random(), PublicId.random(), PublicId.random());
        row[5] = null;
        db.enqueueRows(ROW, row);

        assertRejected(ErrorCode.INTERNAL_ERROR, "campus_id", () -> repository.findById(orderId));
    }

    @Test
    @DisplayName("按订单号查必须带租户谓词：order_no 只在租户内唯一")
    void findByOrderNoUsesTenantScopedUniqueKey() {
        db.enqueueEmptySelect();

        assertThat(repository.findByOrderNo(1001L, "ER-1001-20260919-00000001")).isEmpty();

        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`order_no` = ?");
        assertThat(Arrays.asList(db.lastBindings())).contains(1001L, "ER-1001-20260919-00000001");
    }

    @Test
    @DisplayName("当日接单量：租户 + 骑手两把锁，窗口是半开区间 [from, to)")
    void riderQuotaCountsInsideHalfOpenWindow() {
        PublicId riderId = PublicId.random();
        Instant from = T0;
        Instant to = T0.plusSeconds(86_400);
        db.enqueueRows(new Field<?>[] { field(name("count"), Integer.class) }, new Object[] { 7 });

        assertThat(repository.countAcceptedBetween(1001L, riderId, from, to))
                .as("count 的返回值必须原样交给配额判定，不能在仓储层被改写")
                .isEqualTo(7);

        String where = db.wherePart();
        assertThat(where).contains("`tenant_id` = ?").contains("`rider_id` = ?")
                .contains("`accepted_at` >= ?").contains("`accepted_at` < ?");
        // 闭区间会把跨日边界那一秒重复计入相邻两天：接单—取消—再接单因此能刷穿配额。
        assertThat(where).doesNotContain("`accepted_at` <= ?");
        assertThat(db.lastBindings()).containsExactly(1001L, UuidBytes.toBytes(riderId.uuid()),
                LocalDateTime.ofInstant(from, ZoneOffset.UTC), LocalDateTime.ofInstant(to, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("无人接单扫描：PAID + rider_id IS NULL + paid_at <= ?，游标落 id > ?，limit+1 判 hasMore")
    void paidUnacceptedScanBindsPredicateAndCursor() {
        PublicId second = PublicId.random();
        db.enqueueRows(ROW, paidUnacceptedRow(PublicId.random()), paidUnacceptedRow(second),
                paidUnacceptedRow(PublicId.random()));

        CursorPage<ErrandOrder> page = repository.findPaidUnacceptedBefore(T0, null, 2);

        assertThat(db.wherePart()).contains("`order_state` = ?").contains("`rider_id` is null")
                .contains("`paid_at` <= ?");
        assertThat(db.lastSql()).doesNotContainIgnoringCase("offset");
        assertThat(page.items()).hasSize(2);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isEqualTo(second.value());
    }

    @Test
    @DisplayName("其余扫描各自锁定自己的谓词：未付款、已送达待完成、已完成未入账")
    void otherScansLockTheirOwnPredicates() {
        repository.findAwaitingPaymentBefore(T0, null, 5);
        assertThat(db.wherePart()).contains("`order_state` = ?").contains("`created_at` <= ?");
        assertThat(Arrays.asList(db.lastBindings())).contains("CREATED");

        repository.findDeliveredBefore(T0, null, 5);
        assertThat(db.wherePart()).contains("`order_state` = ?").contains("`delivered_at` is not null")
                .contains("`delivered_at` <= ?");
        assertThat(Arrays.asList(db.lastBindings())).contains("DELIVERED");

        repository.findAwaitingSettlementBefore(T0, null, 5);
        assertThat(db.wherePart()).contains("`order_state` = ?").contains("`settlement_state` <> ?")
                .contains("`completed_at` <= ?");
        assertThat(Arrays.asList(db.lastBindings())).contains("COMPLETED", "SETTLED");
    }

    // ------------------------------------------------------------------ 造数

    private static ErrandOrder newOrder(PublicId orderId) {
        return ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, 1001L, "ER-1001-20260919-00000001",
                PublicId.random(), CAMPUS, 1, 800, T0, T0.plusSeconds(7200), "东门菜鸟驿站", "17 号楼 502",
                Money.ofCnyMinor(300), T0));
    }

    private static ErrandOrder paidOrder() {
        ErrandOrder created = newOrder(PublicId.random());
        Supervision channel = Supervision.bySystem(PublicId.random(), "payment.succeeded", "msg-e1",
                T0.plusSeconds(60));
        return created.confirmPayment(new ErrandOrder.PaymentConfirmation(PublicId.random(),
                Money.ofCnyMinor(300), PublicId.random(), PublicId.random(), T0.plusSeconds(60)), channel,
                ErrandOrderState.CREATED, created.version());
    }

    private static RiderEligibility eligibility(ErrandOrder order, PublicId riderId) {
        return new RiderEligibility(riderId, order.orderId(), order.tenantId(), CAMPUS, 3, 1, 800, 3000,
                order.serviceWindowStart(), order.serviceWindowEnd(), T0.plusSeconds(90), T0.plusSeconds(89),
                RiderEligibility.Decision.ELIGIBLE, null);
    }

    private static Object[] acceptedRow(PublicId orderId, PublicId riderId, PublicId payer, PublicId holding) {
        return new Object[] {UuidBytes.toBytes(orderId.uuid()), 1001L, "ER-1001-20260919-00000001",
                UuidBytes.toBytes(PublicId.random().uuid()), UuidBytes.toBytes(riderId.uuid()),
                UuidBytes.toBytes(CAMPUS.uuid()), 1, 800,
                UTC_T0, LocalDateTime.ofInstant(T0.plusSeconds(7200), ZoneOffset.UTC),
                "东门菜鸟驿站", "17 号楼 502", 300L, "CNY", 300L, 0L,
                UuidBytes.toBytes(payer.uuid()), UuidBytes.toBytes(holding.uuid()),
                null, null,
                "ACCEPTED", "PAID", "NOT_SETTLED",
                LocalDateTime.ofInstant(T0.plusSeconds(60), ZoneOffset.UTC),
                LocalDateTime.ofInstant(T0.plusSeconds(90), ZoneOffset.UTC),
                null, null, null, null,
                UTC_T0, LocalDateTime.ofInstant(T0.plusSeconds(90), ZoneOffset.UTC), 3L, null};
    }

    private static Object[] paidUnacceptedRow(PublicId orderId) {
        return new Object[] {UuidBytes.toBytes(orderId.uuid()), 1001L, "ER-1001-" + orderId.value().substring(0, 8),
                UuidBytes.toBytes(PublicId.random().uuid()), null,
                UuidBytes.toBytes(CAMPUS.uuid()), 1, 800,
                UTC_T0, LocalDateTime.ofInstant(T0.plusSeconds(7200), ZoneOffset.UTC),
                "东门菜鸟驿站", "17 号楼 502", 300L, "CNY", 300L, 0L,
                UuidBytes.toBytes(PublicId.random().uuid()), UuidBytes.toBytes(PublicId.random().uuid()),
                null, null,
                "PAID", "PAID", "NOT_SETTLED",
                LocalDateTime.ofInstant(T0.plusSeconds(60), ZoneOffset.UTC),
                null, null, null, null, null,
                UTC_T0, LocalDateTime.ofInstant(T0.plusSeconds(60), ZoneOffset.UTC), 2L, null};
    }
}
