package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.TradeShippingState;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqSecondhandOrderRepository} 的 SQL 与映射断言。
 *
 * <p>锁死三条最容易写坏的语义：CAS 谓词落在 {@code WHERE id + order_state + version}；
 * 0 行即并发失败且绝不写仲裁密文；仲裁案随 CAS 同事务整列落库且密文 AAD 绑定订单号。
 */
class JooqSecondhandOrderRepositoryTest {

    /** 与仓储投影一致的显式列清单（末列是 LEFT JOIN 出来的仲裁密文别名）。 */
    private static final Field<?>[] ROW = {
            field(name("id"), byte[].class),
            field(name("tenant_id"), Long.class),
            field(name("order_no"), String.class),
            field(name("listing_id"), byte[].class),
            field(name("seller_id"), byte[].class),
            field(name("buyer_id"), byte[].class),
            field(name("item_title"), String.class),
            field(name("amount_minor"), Long.class),
            field(name("currency"), String.class),
            field(name("paid_minor"), Long.class),
            field(name("refunded_minor"), Long.class),
            field(name("payer_account_id"), byte[].class),
            field(name("holding_account_id"), byte[].class),
            field(name("order_state"), String.class),
            field(name("payment_state"), String.class),
            field(name("shipping_state"), String.class),
            field(name("escrow_state"), String.class),
            field(name("settlement_state"), String.class),
            field(name("paid_at"), LocalDateTime.class),
            field(name("shipped_at"), LocalDateTime.class),
            field(name("received_at"), LocalDateTime.class),
            field(name("completed_at"), LocalDateTime.class),
            field(name("cancelled_at"), LocalDateTime.class),
            field(name("closed_at"), LocalDateTime.class),
            field(name("pending_refund_ticket"), byte[].class),
            field(name("pending_refund_amount_minor"), Long.class),
            field(name("created_at"), LocalDateTime.class),
            field(name("updated_at"), LocalDateTime.class),
            field(name("version"), Long.class),
            field(name("arbitrations_ciphertext"), byte[].class),
            field(name("pickup_address"), String.class),
            field(name("remark"), String.class),
            field(name("carrier_code"), String.class),
            field(name("tracking_no"), String.class),
            field(name("ship_note"), String.class),
            field(name("refund_rejected_at"), LocalDateTime.class),
            field(name("refund_reject_reason"), String.class),
            field(name("free_gift"), Boolean.class),
            field(name("gift_claim_deadline_at"), LocalDateTime.class)};

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final OrderTimeoutPolicy TIMEOUTS = new OrderTimeoutPolicy(Duration.ofHours(1),
            Duration.ofHours(2), Duration.ofDays(3), Duration.ofHours(4), Duration.ofDays(7), Duration.ofDays(3),
            Duration.ofHours(2), Duration.ofHours(4));

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    private final JooqSecondhandOrderRepository repository = new JooqSecondhandOrderRepository(db.dsl(), cipher);

    @Test
    @DisplayName("insert 绑定全部聚合事实：38 个绑定值含赠送标记、冻结领取期限、五轴状态及退款事实")
    void insertBindsEveryAggregateFact() {
        PublicId orderId = PublicId.random();
        SecondhandOrder order = newOrder(orderId);

        assertThat(repository.insert(order)).isTrue();

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("insert into `secondhand_order`");
        assertThat(sql).contains("`order_no`").contains("`item_title`").contains("`paid_minor`")
                .contains("`escrow_state`").contains("`settlement_state`").contains("`remark`").contains("`ship_note`")
                .contains("`pending_refund_amount_minor`").contains("`refund_reject_reason`")
                .contains("`free_gift`").contains("`gift_claim_deadline_at`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(38);
        assertThat((byte[]) bindings[0]).isEqualTo(UuidBytes.toBytes(orderId.uuid()));
        assertThat(bindings[1]).isEqualTo(1001L);
        assertThat(bindings[2]).isEqualTo("SH-1001-20260919-00000001");
        assertThat(bindings[7]).isEqualTo(5000L);
        assertThat(bindings[8]).isEqualTo("CNY");
        assertThat(bindings[9]).isEqualTo(0L);
        assertThat(bindings[13]).isEqualTo("CREATED");
        assertThat(bindings[14]).isEqualTo("UNPAID");
        assertThat(bindings[15]).isEqualTo("NOT_SHIPPED");
        assertThat(bindings[16]).isEqualTo("NONE");
        assertThat(bindings[17]).isEqualTo("NOT_SETTLED");
        // 第 24 位是在途退款工单（V26 新列）：新开单没有退款，必须是 NULL 而不是全零字节。
        assertThat(bindings[24]).isNull();
        // 第 25 位是待审批退款额（V89 新列）：新开单没有退款申请，为 NULL。
        assertThat(bindings[25]).isNull();
        // V73 发货三列与 V80 交接留言：取件地址/下单留言随开单事实落库，承运商/单号/发货留言未发货为 NULL。
        assertThat(bindings[26]).isEqualTo("宿舍区 5 栋快递驿站");
        assertThat(bindings[27]).as("V80 下单留言随开单事实落库").isEqualTo("周日下午在图书馆门口交易");
        assertThat(bindings[28]).isNull();
        assertThat(bindings[29]).isNull();
        assertThat(bindings[30]).as("V80 发货留言未发货为 NULL").isNull();
        // V127 退款否决留痕：新开单从未发生否决，两列均为 NULL。
        assertThat(bindings[31]).isNull();
        assertThat(bindings[32]).isNull();
        assertThat(bindings[37]).as("付费订单不应保存赠送领取截止时刻").isNull();
        assertThat(bindings[33]).isEqualTo(UTC_T0);
        assertThat(bindings[35]).isEqualTo(1L);
        assertThat(bindings[36]).as("付费商品不得被记成免费赠送").isEqualTo(false);
    }

    @Test
    @DisplayName("insert 把零元赠送单显式记录为 free_gift")
    void insertPersistsFreeGiftMarker() {
        SecondhandOrder gift = newOrder(PublicId.random(), Money.ZERO_CNY);

        assertThat(repository.insert(gift)).isTrue();

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("`free_gift`");
        assertThat(db.lastBindings()[36]).isEqualTo(true);
    }

    @Test
    @DisplayName("insert 只认数据库判定的唯一键冲突：1062 → false，其余错误原样上抛")
    void insertClassifiesOnlyRealDuplicateKeys() {
        db.enqueueDuplicateKey("uk_sh_order_no");
        assertThat(repository.insert(newOrder(PublicId.random()))).isFalse();

        db.enqueueFailure(new IllegalStateException("column width overflow"));
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> repository.insert(newOrder(PublicId.random())));
    }

    @Test
    @DisplayName("非 version=1 的聚合不得 insert：拿改过状态的聚合开新行会造出没有历史的记录")
    void insertRejectsNonFreshVersion() {
        SecondhandOrder order = newOrder(PublicId.random());

        assertThatThrownBy(() -> repository.insert(new SecondhandOrder(
                order.orderId(), order.tenantId(), order.orderNo(), order.listingId(), order.sellerId(),
                order.buyerId(), order.itemTitle(), order.price(), order.paidAmount(), order.refundedAmount(),
                order.payerAccountId(), order.holdingAccountId(), order.orderState(), order.paymentState(),
                order.shippingState(), order.escrowState(), order.settlementState(), order.createdAt(),
                order.paidAt(), order.shippedAt(), order.receivedAt(), order.completedAt(), order.cancelledAt(),
                order.closedAt(), 2L, order.arbitrations(), order.pendingRefundTicket(),
                order.pendingRefundAmount(), order.pickupAddress(), order.remark(), order.carrierCode(),
                order.trackingNo(), order.shipNote(), order.refundRejectedAt(), order.refundRejectReason())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("version 必须为 1");
    }

    @Test
    @DisplayName("compareAndSet：谓词落 WHERE id+order_state+version，SET version=期望+1，仲裁密文随同事务落库")
    void casBindsExpectedStateAndVersion() {
        PublicId orderId = PublicId.random();
        SecondhandOrder created = newOrder(orderId);
        SecondhandOrder reserved = created.reserve(TradeOrderState.CREATED, created.version(), T0);
        Supervision channel = Supervision.bySystem(PublicId.random(), "payment.succeeded", "msg-1",
                T0.plusSeconds(60));
        SecondhandOrder paid = reserved.confirmPayment(new SecondhandOrder.PaymentConfirmation(
                        PublicId.random(), reserved.price(), PublicId.random(), PublicId.random(),
                        T0.plusSeconds(60)), channel, TradeOrderState.RESERVED, reserved.version());
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(1);

        // 调用方读到的是 (RESERVED, v2)，迁移产出的 paid 是 v3。
        assertThat(repository.compareAndSet(paid, TradeOrderState.RESERVED, reserved.version())).isTrue();

        assertThat(db.executed()).hasSize(2);
        RecordingDatabase.Executed cas = db.executed().get(0);
        assertThat(cas.normalised()).contains("`version` = ?").contains("`order_state` = ?")
                .contains("`paid_minor` = ?").contains("`escrow_state` = ?");
        assertThat(cas.wherePart()).contains("`id` = ?").contains("`order_state` = ?").contains("`version` = ?");
        Object[] bindings = cas.bindings();
        // CAS 语句的绑定：SET 27 个（V89 待审批退款额 + V127 退款否决两列随同落库；最后是 version=3），
        // WHERE 3 个（id、期望态 RESERVED、期望版本 2）。
        assertThat(bindings).hasSize(30);
        assertThat(bindings[5]).isEqualTo("PAID");
        assertThat(bindings[9]).isEqualTo("NOT_SETTLED");
        assertThat(bindings[16]).as("已付款但无在途退款命令：绑 NULL，不能留上一次的工单").isNull();
        assertThat(bindings[17]).as("V89 待审批退款额：已付款无退款申请，绑 NULL").isNull();
        assertThat(bindings[10]).isEqualTo(LocalDateTime.ofInstant(T0.plusSeconds(60), ZoneOffset.UTC));
        assertThat(bindings[18]).isEqualTo("宿舍区 5 栋快递驿站");
        assertThat(bindings[19]).as("V80 下单留言在每次 CAS 原样回写").isEqualTo("周日下午在图书馆门口交易");
        assertThat(bindings[23]).as("V127 退款否决时刻：本单从未否决，绑 NULL").isNull();
        assertThat(bindings[24]).as("V127 退款否决理由：本单从未否决，绑 NULL").isNull();
        assertThat(bindings[26]).isEqualTo(3L);
        assertThat((byte[]) bindings[27]).isEqualTo(UuidBytes.toBytes(orderId.uuid()));
        assertThat(bindings[28]).isEqualTo("RESERVED");
        assertThat(bindings[29]).isEqualTo(reserved.version());
        // 仲裁密文（第二条语句，onDuplicateKeyUpdate 前后的密文是同一份字节）必须能解回空列表。
        Object[] docBindings = db.executed().get(1).bindings();
        byte[] doc = (byte[]) docBindings[2];
        assertThat(ArbitrationDocCodec.fromJson(cipher.decrypt(doc,
                JooqSecondhandOrderRepository.aad(orderId)), orderId)).isEmpty();
    }

    @Test
    @DisplayName("0 行受影响 = 并发失败：返回 false 且绝不写仲裁密文（防止覆盖胜者的版本）")
    void casConflictWritesNothingElse() {
        SecondhandOrder created = newOrder(PublicId.random());
        SecondhandOrder reserved = created.reserve(TradeOrderState.CREATED, created.version(), T0);
        db.enqueueUpdateCount(0);

        assertThat(repository.compareAndSet(reserved, TradeOrderState.CREATED, created.version())).isFalse();
        assertThat(db.statementCount()).as("CAS 失败后不得再写仲裁密文").isEqualTo(1);
    }

    @Test
    @DisplayName("仲裁案值列表整列落库、AAD 绑订单号：立案+举证的往返不失真，搬行即解不开")
    void arbitrationDocRoundTrips() {
        PublicId orderId = PublicId.random();
        SecondhandOrder paid = confirmPaid(newOrder(orderId));
        PublicId applicant = paid.buyerId();
        SecondhandOrder filed = paid.openArbitration(new SecondhandOrder.ArbitrationFiling(
                        PublicId.random(), applicant, paid.sellerId(), "商品与描述不符", T0),
                Supervision.byParty(applicant, ActorRole.STUDENT, "申请仲裁", T0),
                TIMEOUTS, TradeOrderState.PAID, paid.version());
        ArbitrationCase withEvidence = filed.arbitrations().get(0)
                .submitEvidence(new ArbitrationCase.Evidence(PublicId.random(), applicant,
                                PublicId.random().value(), "开箱照片", T0.plusSeconds(30), true),
                        Supervision.byParty(applicant, ActorRole.STUDENT, "补充举证", T0.plusSeconds(30)));

        byte[] doc = cipher.encrypt(ArbitrationDocCodec.toJson(List.of(withEvidence), orderId),
                JooqSecondhandOrderRepository.aad(orderId));

        assertThat(ArbitrationDocCodec.fromJson(cipher.decrypt(doc,
                JooqSecondhandOrderRepository.aad(orderId)), orderId)).containsExactly(withEvidence);
        byte[] movedDoc = cipher.encrypt(ArbitrationDocCodec.toJson(List.of(withEvidence), orderId),
                JooqSecondhandOrderRepository.aad(PublicId.random()));
        assertThatThrownBy(() -> cipher.decrypt(movedDoc, JooqSecondhandOrderRepository.aad(orderId)))
                .as("把仲裁密文搬到别的订单行必须解不开")
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("findById 还原聚合：五轴状态、金额账户与时间线都要对得上")
    void findByIdMapsRowBack() {
        PublicId orderId = PublicId.random();
        PublicId payer = PublicId.random();
        PublicId holding = PublicId.random();
        db.enqueueRows(ROW, paidRow(orderId, payer, holding));

        SecondhandOrder loaded = repository.findById(orderId).orElseThrow();

        assertThat(loaded.orderState()).isEqualTo(TradeOrderState.PAID);
        assertThat(loaded.paymentState()).isEqualTo(PaymentState.PAID);
        assertThat(loaded.shippingState()).isEqualTo(TradeShippingState.NOT_SHIPPED);
        assertThat(loaded.escrowState()).isEqualTo(TradeEscrowState.HELD);
        assertThat(loaded.settlementState()).isEqualTo(SettlementState.NOT_SETTLED);
        assertThat(loaded.paidAmount()).isEqualTo(Money.ofCnyMinor(5000));
        assertThat(loaded.paidAt()).isEqualTo(T0.plusSeconds(60));
        assertThat(loaded.payerAccountId()).isEqualTo(payer);
        assertThat(loaded.holdingAccountId()).isEqualTo(holding);
        assertThat(loaded.arbitrations()).isEmpty();
        assertThat(loaded.heldBalance()).isEqualTo(Money.ofCnyMinor(5000));
    }

    @Test
    @DisplayName("V26 在途退款工单往返：列读回来进聚合，回执落地后 CAS 把它写回 NULL")
    void pendingRefundTicketRoundTripsThroughTheColumn() {
        PublicId orderId = PublicId.random();
        PublicId ticket = PublicId.random();
        Object[] row = paidRow(orderId, PublicId.random(), PublicId.random());
        row[14] = "REFUND_REQUESTED";                            // payment_state
        row[24] = UuidBytes.toBytes(ticket.uuid());               // pending_refund_ticket（closed_at 之后）
        db.enqueueRows(ROW, row);

        SecondhandOrder loaded = repository.findById(orderId).orElseThrow();
        assertThat(loaded.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(loaded.pendingRefundTicket())
                .as("命令在途这条事实必须读得回来——读不回就等于允许再审核一次（P0-F）")
                .isEqualTo(ticket);

        Supervision channel = Supervision.bySystem(PublicId.random(), "refund.receipt", "msg-pending-1",
                T0.plusSeconds(120));
        SecondhandOrder refunded = loaded.confirmRefund(new SecondhandOrder.RefundTicket(ticket,
                loaded.paidAmount(), "全额退款到账"), channel, loaded.orderState(), loaded.version());
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(1);
        assertThat(repository.compareAndSet(refunded, loaded.orderState(), loaded.version())).isTrue();
        // executed() 里第 0 条是上面 findById 的投影，第 1 条才是这次 CAS。
        assertThat(db.executed().get(1).bindings()[16])
                .as("回执落地即释放：这一列必须写回 NULL，不然下一笔退款永远投不出去")
                .isNull();
    }

    @Test
    @DisplayName("读路径缺列必须报可定位错误，不得返回半截聚合")
    void nullColumnsFailLoudly() {
        PublicId orderId = PublicId.random();
        Object[] row = paidRow(orderId, PublicId.random(), PublicId.random());
        row[6] = null;
        db.enqueueRows(ROW, row);

        assertRejected(ErrorCode.INTERNAL_ERROR, "item_title", () -> repository.findById(orderId));
    }

    @Test
    @DisplayName("未付款超时扫描：状态谓词 IN (CREATED,RESERVED) + created_at，游标落到 id > ?，limit+1 探测 hasMore")
    void awaitingPaymentScanBindsPredicateAndCursor() {
        int limit = 2;
        PublicId second = PublicId.random();
        PublicId third = PublicId.random();
        db.enqueueRows(ROW, awaitingPaymentRow(PublicId.random()), awaitingPaymentRow(second),
                awaitingPaymentRow(third));

        CursorPage<SecondhandOrder> page = repository.findAwaitingPaymentBefore(T0, null, limit);

        assertThat(db.wherePart()).contains("`order_state` in").contains("`free_gift` = false")
                .contains("`created_at` <= ?");
        assertThat(db.lastSql()).doesNotContainIgnoringCase("offset");
        assertThat(page.items()).hasSize(limit);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isEqualTo(second.value());

        db.enqueueRows(ROW, awaitingPaymentRow(PublicId.random()));
        CursorPage<SecondhandOrder> last = repository.findAwaitingPaymentBefore(T0, second.value(), limit);
        assertThat(Arrays.asList(db.lastBindings())).contains(UuidBytes.toBytes(second.uuid()));
        assertThat(last.hasMore()).isFalse();
        assertThat(last.nextCursor()).isNull();
    }

    @Test
    @DisplayName("赠送领取超时扫描按租户配置截止时间在 SQL 端筛选")
    void freeGiftClaimScanUsesSeparatePredicates() {
        db.enqueueEmptySelect();

        repository.findDueFreeGiftClaims(T0, null, 20);

        assertThat(db.wherePart()).contains("`order_state` in").contains("`free_gift` = true")
                .contains("`gift_claim_deadline_at` is not null").contains("`gift_claim_deadline_at` <= ?");
        assertThat(db.lastSql()).doesNotContainIgnoringCase("timestampadd(hour")
                .doesNotContainIgnoringCase("gift_claim_hours");
        assertThat(db.lastSql()).doesNotContainIgnoringCase("offset");
    }

    @Test
    @DisplayName("其余扫描各自锁定自己的事实谓词：发货、付款未发货、待结算、待退款")
    void otherScansLockTheirOwnPredicates() {
        repository.findShippedBefore(T0, null, 5);
        assertThat(db.wherePart()).contains("`order_state` = ?").contains("`shipped_at` is not null")
                .contains("`shipped_at` <= ?");

        repository.findPaidNotShippedBefore(T0, null, 5);
        assertThat(db.wherePart()).contains("`order_state` = ?").contains("`shipping_state` = ?")
                .contains("`paid_at` <= ?");

        repository.findAwaitingSettlementBefore(T0, null, 5);
        assertThat(db.wherePart()).contains("`settlement_state` in").contains("`completed_at` <= ?");
        assertThat(Arrays.asList(db.lastBindings())).contains("SETTLEMENT_REQUESTED", "SETTLEMENT_FAILED");

        repository.findPendingRefundBefore(T0, null, 5);
        assertThat(db.wherePart()).contains("`payment_state` = ?").contains("`cancelled_at` <= ?");
        assertThat(Arrays.asList(db.lastBindings())).contains("REFUND_REQUESTED");
    }

    @Test
    @DisplayName("findByOrderNo 走 (tenant_id, order_no) 唯一键绑定")
    void findByOrderNoUsesTenantScopedUniqueKey() {
        db.enqueueEmptySelect();

        assertThat(repository.findByOrderNo(1001L, "SH-1001-20260919-00000001")).isEmpty();

        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`order_no` = ?");
        assertThat(Arrays.asList(db.lastBindings())).contains(1001L, "SH-1001-20260919-00000001");
    }

    // ------------------------------------------------------------------ 造数

    private static SecondhandOrder newOrder(PublicId orderId) {
        return newOrder(orderId, Money.ofCnyMinor(5000));
    }

    private static SecondhandOrder newOrder(PublicId orderId, Money price) {
        return SecondhandOrder.open(new SecondhandOrder.NewOrder(orderId, 1001L, "SH-1001-20260919-00000001",
                PublicId.random(), PublicId.random(), PublicId.random(), "九成新机械键盘",
                price, T0, "宿舍区 5 栋快递驿站", "周日下午在图书馆门口交易"));
    }

    private static SecondhandOrder confirmPaid(SecondhandOrder created) {
        // 状态机路径与用例一致：CREATED →（锁库存）RESERVED →（支付到账）PAID，CREATED 直迁 PAID 非法。
        SecondhandOrder reserved = created.reserve(TradeOrderState.CREATED, created.version(), T0);
        Supervision channel = Supervision.bySystem(PublicId.random(), "payment.succeeded", "msg-1",
                T0.plusSeconds(60));
        return reserved.confirmPayment(new SecondhandOrder.PaymentConfirmation(PublicId.random(), reserved.price(),
                PublicId.random(), PublicId.random(), T0.plusSeconds(60)), channel, TradeOrderState.RESERVED,
                reserved.version());
    }

    private static Object[] paidRow(PublicId orderId, PublicId payer, PublicId holding) {
        return new Object[] {UuidBytes.toBytes(orderId.uuid()), 1001L, "SH-1001-20260919-00000001",
                UuidBytes.toBytes(PublicId.random().uuid()), UuidBytes.toBytes(PublicId.random().uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()), "九成新机械键盘", 5000L, "CNY", 5000L, 0L,
                UuidBytes.toBytes(payer.uuid()), UuidBytes.toBytes(holding.uuid()),
                "PAID", "PAID", "NOT_SHIPPED", "HELD", "NOT_SETTLED",
                LocalDateTime.ofInstant(T0.plusSeconds(60), ZoneOffset.UTC),
                null, null, null, null, null, null, null,
                UTC_T0, LocalDateTime.ofInstant(T0.plusSeconds(60), ZoneOffset.UTC), 3L, null,
                null, null, null, null, null, null, null, false, null};
    }

    private static Object[] awaitingPaymentRow(PublicId orderId) {
        return new Object[] {UuidBytes.toBytes(orderId.uuid()), 1001L, "SH-1001-" + orderId.value().substring(0, 8),
                UuidBytes.toBytes(PublicId.random().uuid()), UuidBytes.toBytes(PublicId.random().uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()), "九成新机械键盘", 5000L, "CNY", 0L, 0L,
                null, null, "RESERVED", "UNPAID", "NOT_SHIPPED", "NONE", "NOT_SETTLED",
                null, null, null, null, null, null, null, null,
                UTC_T0, UTC_T0, 1L, null, null, null, null, null, null, null, null, false, null};
    }    @Test
    @DisplayName("findByIdInTenant：id/tenant 在同一条 SQL，跨校与不存在统一空，不读取或解密他校仲裁密文")
    void tenantScopedReadDoesNotDecryptForeignRow() {
        final long own = 7101L;
        PublicId orderId = PublicId.random();
        int before = db.statementCount();

        db.enqueueEmptySelect();
        assertThat(repository.findByIdInTenant(orderId, own)).isEmpty();
        assertThat(db.statementCount() - before).as("不得先查 tenant 再查整行").isEqualTo(1);
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("`id` = ?").contains("`tenant_id` = ?");
        assertThat(db.lastBindings()).containsExactly(UuidBytes.toBytes(orderId.uuid()), own, 1L);
    }

    @Test
    @DisplayName("来源工作流锁定读取：订单 ID、租户和 FOR UPDATE 在同一条查询中")
    void tenantScopedLockingReadUsesOneForUpdateQuery() {
        long tenant = 7101L;
        PublicId orderId = PublicId.random();
        int before = db.statementCount();

        db.enqueueEmptySelect();
        assertThat(repository.findByIdInTenantForUpdate(orderId, tenant)).isEmpty();
        assertThat(db.statementCount() - before).isEqualTo(1);
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("`id` = ?").contains("`tenant_id` = ?").contains("for update");
        assertThat(db.lastBindings()).containsExactly(UuidBytes.toBytes(orderId.uuid()), tenant, 1L);
    }
}
