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
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.port.ErrandOrderRepository;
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
 * {@code rider_id IS NULL} 的无人接单扫描、V4 履约快照列随 insert 整组落库、
 * 以及聚合里没有的 V1 列（service_type）写常量。
 */
class JooqErrandOrderRepositoryTest {

    /**
     * 与仓储投影一致的显式列清单（V74 基础列 + 履约列 + 完成事实列，含 V168/V172 两列后共 71 列；物品三列随 V74 落库；
     * V147 快照五列在仓储投影与本清单里都追加在尾部——模拟结果集按位次对齐，追加不挪动既有夹具下标）。
     */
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
            field(name("item_type"), String.class),
            field(name("item_description"), String.class),
            field(name("item_value_minor"), Long.class),
            field(name("fee_minor"), Long.class),
            field(name("currency"), String.class),
            field(name("paid_minor"), Long.class),
            field(name("refunded_minor"), Long.class),
            field(name("payer_account_id"), byte[].class),
            field(name("holding_account_id"), byte[].class),
            // V168/V172 两列：covered_by_source_order（合票冻结）与 seller_payout_advance（卖家包邮垫付）
            field(name("covered_by_source_order"), Byte.class),
            field(name("seller_payout_advance"), Byte.class),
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
            field(name("pending_refund_ticket"), byte[].class),
            field(name("policy_version"), Integer.class),
            field(name("pickup_evidence_req"), String.class),
            field(name("pickup_evidence_min"), Integer.class),
            field(name("pickup_evidence_max"), Integer.class),
            field(name("delivery_evidence_req"), String.class),
            field(name("delivery_evidence_min"), Integer.class),
            field(name("delivery_evidence_max"), Integer.class),
            field(name("phone_visible_minutes"), Integer.class),
            field(name("auto_complete_hours"), Integer.class),
            field(name("receipt_code_max_attempts"), Integer.class),
            field(name("evidence_retention_days"), Integer.class),
            field(name("post_sale_window_days"), Integer.class),
            field(name("risk_exempt"), Boolean.class),
            field(name("auto_complete_deadline_at"), LocalDateTime.class),
            field(name("auto_completion_block_reason"), String.class),
            field(name("risk_level"), String.class),
            field(name("close_kind"), String.class),
            field(name("completion_method"), String.class),
            field(name("completion_backfilled"), Boolean.class),
            field(name("dispute_status"), String.class),
            field(name("dispute_kind"), String.class),
            field(name("dispute_opened_at"), LocalDateTime.class),
            field(name("dispute_opened_by"), byte[].class),
            field(name("dispute_category"), String.class),
            field(name("dispute_resolved_at"), LocalDateTime.class),
            field(name("fact_method"), String.class),
            field(name("fact_operator_id"), byte[].class),
            field(name("fact_operator_kind"), String.class),
            field(name("fact_completed_at"), LocalDateTime.class),
            field(name("fact_order_version"), Long.class),
            field(name("fact_evidence_summary"), String.class),
            field(name("fact_job_id"), String.class),
            field(name("fact_backfilled"), Boolean.class),
            field(name("accept_window_minutes"), Integer.class),
            field(name("pickup_window_minutes"), Integer.class),
            field(name("delivery_window_minutes"), Integer.class),
            field(name("platform_commission_bps"), Integer.class),
            field(name("rider_default_bps"), Integer.class),
            // V154/V199 来源事实与取价 revision 追加在投影尾部：旧来源 revision 可为 NULL
            field(name("source_kind"), String.class),
            field(name("source_order_id"), byte[].class),
            field(name("source_counterparty_id"), byte[].class),
            field(name("source_pricing_revision"), Integer.class)};

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final PublicId CAMPUS = PublicId.random();

    /** 与状态机测试同参数的合法 V4 策略快照。 */
    private static final ErrandFulfillmentPolicy V4_POLICY = new ErrandFulfillmentPolicy(1,
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            30, 48, 5, 180, 7, false);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqErrandOrderRepository repository = new JooqErrandOrderRepository(db.dsl());

    @Test
    void historicalSourcePickupQueryKeepsTenantAndFactsAcrossTerminalStates() {
        PublicId sourceOrder = PublicId.random();
        db.enqueueEmptySelect();

        assertThat(repository.findPickedUpBySource(1001L, ErrandOrder.ErrandSource.SECONDHAND_ORDER, sourceOrder))
                .isEmpty();

        assertThat(db.wherePart()).contains("`tenant_id` = ?", "`source_kind` = ?", "`source_order_id` = ?",
                "`picked_up_at` is not null", "`delivered_at` is not null", "`completed_at` is not null");
        assertThat(db.lastBindings()).contains(1001L, ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                UuidBytes.toBytes(sourceOrder.uuid()), "COMPLETED_MANUAL", "COMPLETED_AUTO", "COMPLETED_ADMIN",
                "POST_COMPLETION_DISPUTE");
        assertThat(db.wherePart()).doesNotContain("`picked_up_at` is null", "`order_state` <>");
    }

    @Test
    void unresolvedSourceRefundQueryKeepsScopeAndCancellationBalanceAfterPartialReceipt() {
        PublicId sourceOrder = PublicId.random();
        db.enqueueEmptySelect();

        assertThat(repository.findUnresolvedRefundBySource(1001L, ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                sourceOrder)).isEmpty();

        assertThat(db.wherePart()).contains("`tenant_id` = ?", "`source_kind` = ?", "`source_order_id` = ?",
                "`payment_state` = ?", "`order_state` = ?", "`covered_by_source_order` = ?",
                "`seller_payout_advance` = ?", "`paid_minor` > `errand_order`.`refunded_minor`");
        assertThat(db.lastBindings()).contains(1001L, ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                UuidBytes.toBytes(sourceOrder.uuid()), "REFUND_REQUESTED", "CANCELLED", (byte) 0);
    }

    @Test
    @DisplayName("insert 绑定开单事实：订单号/校园/服务窗/取送点 + V4 策略快照，service_type 写 OTHER，version=1")
    void insertBindsEveryAggregateFact() {
        ErrandOrder order = newOrder(PublicId.random());

        assertThat(repository.insert(order)).isTrue();

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("insert into `errand_order`");
        assertThat(sql).contains("`order_no`").contains("`campus_id`").contains("`service_window_start`")
                .contains("`deliver_to_point`").contains("`rider_debit_minor`")
                .contains("`policy_version`").contains("`auto_complete_hours`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(70);
        assertThat(bindings[1]).isEqualTo(1001L);
        assertThat(bindings[2]).isEqualTo("ER-1001-20260919-00000001");
        assertThat(bindings[5]).isEqualTo(UuidBytes.toBytes(CAMPUS.uuid()));
        assertThat(bindings[6]).isEqualTo(1);
        assertThat(bindings[7]).isEqualTo(800);
        // V74 物品三列：随开单事实落库
        assertThat(bindings[12]).isEqualTo("CATERING");
        assertThat(bindings[13]).isEqualTo("一杯热奶茶");
        assertThat(bindings[14]).isEqualTo(1_200L);
        // V154/V199 来源事实与 revision 紧跟物品三列；直接发单整组 NULL
        assertThat(Arrays.copyOfRange(bindings, 15, 19))
                .as("直接发单必须把来源事实与取价 revision 全写成 NULL，而不是哨兵值")
                .containsOnlyNulls();
        assertThat(bindings[19]).isEqualTo("OTHER");
        assertThat(bindings[20]).isEqualTo(300L);
        assertThat(bindings[30]).isEqualTo("UNPAID");
        assertThat(bindings[31]).isEqualTo("UNPAID");
        assertThat(bindings[32]).isEqualTo("NOT_SETTLED");
        assertThat((byte[]) bindings[41]).as("开单没有在途退款命令，工单列必须留 NULL 而不是零值字节")
                .isNull();
        assertThat(bindings[42]).isEqualTo(1L);
        assertThat(bindings[43]).isEqualTo(1);
        assertThat(bindings[44]).isEqualTo("REQUIRED");
        assertThat(bindings[51]).isEqualTo(48);
        assertThat(bindings[55]).isEqualTo(false);
        assertThat(bindings[58]).isEqualTo("LOW");
        assertThat(bindings[59]).as("非取消态不带关闭原因").isNull();
        assertThat(bindings[60]).isEqualTo("NONE");
        // V147 快照五列追加在尾部：接单/取货/送达窗口 + 抽成 + 违约比例随开单冻结
        assertThat(Arrays.copyOfRange(bindings, 65, 70)).containsExactly(120, 120, 240, 300, 100);
    }

    @Test
    @DisplayName("insert 冻结来源二手跑腿取价 revision，与来源 ID 同行持久化")
    void insertBindsSourcePricingRevision() {
        ErrandOrder order = newOrder(PublicId.random(), 9);

        assertThat(repository.insert(order)).isTrue();

        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("`source_pricing_revision`");
        assertThat(db.lastBindings()[18]).isEqualTo(9);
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
                consent(T0.plusSeconds(90)),
                Supervision.byParty(riderId, ActorRole.STUDENT, "抢单", T0.plusSeconds(90)),
                ErrandOrderState.PAID, paid.version());
        db.enqueueUpdateCount(1);

        assertThat(repository.compareAndSet(accepted, ErrandOrderState.PAID, paid.version())).isTrue();

        assertThat(db.setPart()).contains("`version` = ?").contains("`order_state` = ?")
                .contains("`accepted_at` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`order_state` = ?").contains("`version` = ?");
        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(36);
        assertThat((byte[]) bindings[0]).isEqualTo(UuidBytes.toBytes(riderId.uuid()));
        assertThat(bindings[9]).isEqualTo("ACCEPTED");
        assertThat(bindings[13]).isEqualTo(LocalDateTime.ofInstant(T0.plusSeconds(90), ZoneOffset.UTC));
        assertThat((byte[]) bindings[18]).as("CAS 必须把在途退款工单整列重写，否则重启后在途事实丢失")
                .isNull();
        assertThat(bindings[20]).isEqualTo(3L);
        assertThat((byte[]) bindings[33]).isEqualTo(UuidBytes.toBytes(paid.orderId().uuid()));
        assertThat(bindings[34]).isEqualTo("PAID");
        assertThat(bindings[35]).isEqualTo(paid.version());

        db.enqueueUpdateCount(0);
        assertThat(repository.compareAndSet(accepted, ErrandOrderState.PAID, paid.version()))
                .as("并发下另一个骑手已改行，本 UPDATE 影响行数为 0")
                .isFalse();
    }

    @Test
    @DisplayName("订单写锁读取先验租户，再对同租户当前行加 FOR UPDATE")
    void inviteWriteLookupLocksTheTenantScopedCurrentOrder() {
        PublicId orderId = PublicId.random();
        db.enqueueRows(new Field<?>[] {field(name("tenant_id"), Long.class)}, new Object[] {1001L});
        db.enqueueRows(ROW, paidUnacceptedRow(orderId));

        assertThat(repository.findByIdInTenantForUpdate(orderId, 1001L)).isPresent();

        assertThat(db.executed()).hasSize(2);
        assertThat(db.executed().get(0).normalised())
                .contains("select `errand_order`.`tenant_id`").contains("`id` = ?");
        assertThat(db.lastSql().toLowerCase(Locale.ROOT))
                .contains("from `errand_order`")
                .contains("left outer join `errand_completion_fact`")
                .contains("`tenant_id` = ?")
                .endsWith("for update");
        assertThat(db.lastBindings()).containsExactly(UuidBytes.toBytes(orderId.uuid()), 1001L);
    }

    @Test
    @DisplayName("findById 还原接单态聚合：骑手、金额账户、三轴状态与 V4 履约快照都要对得上")
    void findByIdMapsRowBack() {
        PublicId orderId = PublicId.random();
        PublicId riderId = PublicId.random();
        PublicId payer = PublicId.random();
        PublicId holding = PublicId.random();
        Object[] row = acceptedRow(orderId, riderId, payer, holding);
        row[columnIndex("source_kind")] = ErrandOrder.ErrandSource.SECONDHAND_ORDER;
        row[columnIndex("source_order_id")] = UuidBytes.toBytes(PublicId.random().uuid());
        row[columnIndex("source_counterparty_id")] = UuidBytes.toBytes(PublicId.random().uuid());
        row[columnIndex("source_pricing_revision")] = 7;
        db.enqueueRows(ROW, row);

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
        // V4 策略快照整组读回
        assertThat(loaded.policy()).isEqualTo(V4_POLICY);
        assertThat(loaded.blockReason()).isEqualTo(com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason.NONE);
        assertThat(loaded.riskLevel()).isEqualTo(com.feige.v2.commerce.domain.errand.ErrandRiskLevel.LOW);
        assertThat(loaded.dispute().status()).isEqualTo(com.feige.v2.commerce.domain.errand.ErrandDisputeStatus.NONE);
        assertThat(loaded.source().pricingRevision()).isEqualTo(7);
    }

    @Test
    @DisplayName("V27 在途退款工单往返：列必须读回聚合，回执落地的 CAS 再把它清成 NULL")
    void pendingRefundTicketRoundTripsThroughTheColumn() {
        PublicId orderId = PublicId.random();
        PublicId ticket = PublicId.random();
        Object[] row = acceptedRow(orderId, PublicId.random(), PublicId.random(), PublicId.random());
        row[25] = "CANCELLED";                                // order_state（V74 物品三列后移 3 位）
        row[26] = "REFUND_REQUESTED";                         // payment_state（工单只在这个态下合法）
        row[33] = LocalDateTime.ofInstant(T0.plusSeconds(100), ZoneOffset.UTC);  // cancelled_at（终止态必填）
        row[37] = UuidBytes.toBytes(ticket.uuid());           // pending_refund_ticket（投影最后一列基础段）
        row[54] = "USER_CANCEL";                              // close_kind（取消态必填）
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
    @DisplayName("最近参与订单：租户谓词 AND 必须包住当事人 OR——rider 右支不带 tenant 就是跨租户订单泄漏")
    void findRecentByPartyScopesPartyOrUnderTenantPredicate() {
        PublicId party = PublicId.random();
        db.enqueueEmptySelect();

        repository.findRecentByParty(1001L, party, 10);

        String where = db.wherePart();
        // 正确形状：tenant = ? AND (requester = ? OR rider = ?)——OR 两侧任一命中都先命中租户
        assertThat(where).contains("`tenant_id` = ?");
        assertThat(where)
                .contains("(`errand_order`.`requester_id` = ? or `errand_order`.`rider_id` = ?)");
        // 错误形状红线：若写成 (tenant AND requester) OR rider，rider 分支漏租户谓词，
        // 同一骑手跨租户的订单会在本租户的"我的订单"里泄漏出来。
        assertThat(where)
                .doesNotContain("`errand_order`.`tenant_id` = ? and `errand_order`.`requester_id` = ? "
                        + "or `errand_order`.`rider_id` = ?");
        // 绑定序：租户先行，当事人两次（发布者侧 + 骑手侧），最后是 limit
        assertThat(db.lastBindings()).containsExactly(1001L,
                UuidBytes.toBytes(party.uuid()), UuidBytes.toBytes(party.uuid()), 10L);
    }

    @Test
    void adminPageAppliesNumberPartyCampusAndDateFiltersWithinTenant() {
        PublicId rider = PublicId.random();
        PublicId campus = PublicId.random();
        Instant from = T0.minusSeconds(3600);
        Instant to = T0.plusSeconds(3600);
        db.enqueueEmptySelect();

        repository.findAdminPage(1001L, new ErrandOrderRepository.AdminFilter(
                null, null, null, null, null, T0, null, null, null,
                "ER-1001-20260919-00000001", "SH-1001-20260919-00000001",
                rider, campus, from, to), null, 20);

        assertThat(db.wherePart()).contains("`tenant_id` = ?", "`order_no` = ?", "`rider_id` = ?",
                "`campus_id` = ?", "`created_at` >= ?", "`created_at` < ?",
                "`secondhand_order`.`tenant_id` = ?", "`secondhand_order`.`order_no` = ?");
        assertThat(db.lastBindings()).contains(1001L, "ER-1001-20260919-00000001",
                UuidBytes.toBytes(rider.uuid()), UuidBytes.toBytes(campus.uuid()), 1001L,
                "SH-1001-20260919-00000001", 21L);
    }

    @Test
    void rescueCursorDoesNotRestrictNullDeadlineRowsByDatedCursorId() {
        PublicId lastDatedId = PublicId.random();
        db.enqueueEmptySelect();
        long deadlineMicros = Math.addExact(Math.multiplyExact(T0.getEpochSecond(), 1_000_000L),
                T0.getNano() / 1_000L);

        repository.findRescueQueue(1001L, null, "u" + deadlineMicros + "|" + lastDatedId.value(), 20, T0, java.time.Duration.ofMinutes(10));

        assertThat(Arrays.stream(db.lastBindings())
                .filter(value -> value instanceof byte[] bytes
                        && Arrays.equals(bytes, UuidBytes.toBytes(lastDatedId.uuid())))
                .count()).isEqualTo(1);
    }

    @Test
    @DisplayName("当日接单量：租户 + 骑手两把锁，窗口是半开区间 [from, to)")
    void riderQuotaCountsInsideHalfOpenWindow() {
        PublicId riderId = PublicId.random();
        Instant from = T0;
        Instant to = T0.plusSeconds(86_400);
        db.enqueueRows(new Field<?>[] { field(name("rider"), byte[].class), field(name("count"), Integer.class) },
                new Object[] { UuidBytes.toBytes(riderId.uuid()), 7 });

        assertThat(repository.countAcceptedBetween(1001L, riderId, from, to))
                .as("count 的返回值必须原样交给配额判定，不能在仓储层被改写")
                .isEqualTo(7);

        String where = db.lastSql().toLowerCase(Locale.ROOT).replace("`", "");
        assertThat(where).contains("tenant_id = ?")
                .contains("quota_at >= ?").contains("quota_at < ?");
        // 闭区间会把跨日边界那一秒重复计入相邻两天：接单—取消—再接单因此能刷穿配额。
        assertThat(where).doesNotContain("quota_at <= ?");
        assertThat(db.lastBindings()).contains(1001L, UuidBytes.toBytes(riderId.uuid()),
                LocalDateTime.ofInstant(from, ZoneOffset.UTC), LocalDateTime.ofInstant(to, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("无人接单扫描（V147）：PAID + rider_id IS NULL + paid_at <= now - 本单快照接单窗口（按行算），"
            + "游标落 id > ?，limit+1 判 hasMore")
    void acceptanceOverdueScanBindsPredicateAndCursor() {
        PublicId second = PublicId.random();
        db.enqueueRows(ROW, paidUnacceptedRow(PublicId.random()), paidUnacceptedRow(second),
                paidUnacceptedRow(PublicId.random()));

        CursorPage<ErrandOrder> page = repository.findAcceptanceOverdue(T0, null, 2);

        assertThat(db.wherePart()).contains("`order_state` = ?").contains("`rider_id` is null")
                .contains("`paid_at` <= date_sub(?, interval").contains("`accept_window_minutes` minute)");
        assertThat(db.lastSql()).doesNotContainIgnoringCase("offset");
        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0).policy().acceptWindowMinutes())
                .as("快照窗口从行上读回，不取任何全局常量").isEqualTo(V4_POLICY.acceptWindowMinutes());
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isEqualTo(second.value());
    }

    @Test
    @DisplayName("取货/送达超时扫描（V147）：截止按本单快照窗口逐行计算，不再接受统一截止时刻")
    void pickupAndDeliveryOverdueScansUsePerRowWindows() {
        repository.findPickupOverdue(T0, null, 5);
        assertThat(db.wherePart()).contains("`order_state` = ?").contains("`rider_id` is not null")
                .contains("`accepted_at` <= date_sub(?, interval").contains("`pickup_window_minutes` minute)");
        assertThat(Arrays.asList(db.lastBindings())).contains("ACCEPTED");

        repository.findDeliveryOverdue(T0, null, 5);
        assertThat(db.wherePart()).contains("`order_state` = ?").contains("`rider_id` is not null")
                .contains("`picked_up_at` <= date_sub(?, interval").contains("`delivery_window_minutes` minute)");
        assertThat(Arrays.asList(db.lastBindings())).contains("PICKED_UP");
    }

    @Test
    @DisplayName("其余扫描各自锁定自己的谓词：未付款、送达待确认到期、完成未入账（V4 三完成态）")
    void otherScansLockTheirOwnPredicates() {
        repository.findAwaitingPaymentBefore(T0, null, 5);
        assertThat(db.wherePart()).contains("`order_state` = ?").contains("`created_at` <= ?");
        assertThat(Arrays.asList(db.lastBindings())).contains("UNPAID");

        repository.findAwaitingConfirmationBefore(T0, null, 5);
        assertThat(db.wherePart()).contains("`order_state` = ?")
                .contains("`auto_complete_deadline_at` is not null")
                .contains("`auto_complete_deadline_at` <= ?");
        assertThat(Arrays.asList(db.lastBindings()))
                .contains("DELIVERED_AWAITING_CONFIRMATION");

        repository.findAwaitingSettlementBefore(T0, null, 5);
        assertThat(db.wherePart()).contains("`order_state` in").contains("`settlement_state` <> ?")
                .contains("`completed_at` <= ?");
        assertThat(Arrays.asList(db.lastBindings())).contains(
                "COMPLETED_MANUAL", "COMPLETED_AUTO", "COMPLETED_ADMIN", "SETTLED");
    }

    @Test
    @DisplayName("P1-5 资金命令重投扫描：完成单的放款分支与中止单的退款分支同在一个 OR 里")
    void settlementRetryScanCoversRefundInFlightOnCancelledOrders() {
        repository.findAwaitingSettlementBefore(T0, null, 5);

        String where = db.wherePart();
        // 放款分支：完成态 + 未入账 + 按完成时刻
        assertThat(where).contains("`order_state` in").contains("`settlement_state` <> ?")
                .contains("`completed_at` <= ?");
        // 退款分支：CANCELLED + 退款在途 + 有在途工单 + 按取消时刻；缺任一条，那笔被拒/没投出去的
        // 退款就永远停在 REFUND_REQUESTED——用户的钱扣了却回不来，还没有任何东西会再试。
        assertThat(where).contains("`payment_state` = ?")
                .contains("`pending_refund_ticket` is not null")
                .contains("`cancelled_at` <= ?");
        // 两个分支必须由 OR 并列，而不是被 AND 串成"既完成又取消"的空集
        assertThat(where).containsIgnoringCase(" or ");
        // 谓词两侧的词表值逐字进绑定，缺一不可（漏 CANCELLED 就是整条退款分支失效）
        assertThat(Arrays.asList(db.lastBindings())).contains(
                "COMPLETED_MANUAL", "COMPLETED_AUTO", "COMPLETED_ADMIN", "SETTLED",
                "CANCELLED", "REFUND_REQUESTED");
        // 游标推进仍按 ID，不得混入 offset 分页
        assertThat(db.lastSql()).doesNotContainIgnoringCase("offset");
    }

    // ------------------------------------------------------------------ 造数

    private static ErrandOrder newOrder(PublicId orderId) {
        return newOrder(orderId, null);
    }

    private static ErrandOrder newOrder(PublicId orderId, Integer pricingRevision) {
        ErrandOrder.ErrandSource source = pricingRevision == null ? null
                : new ErrandOrder.ErrandSource(ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                PublicId.random(), PublicId.random(), pricingRevision);
        return ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, 1001L, "ER-1001-20260919-00000001",
                PublicId.random(), CAMPUS, 1, 800, T0, T0.plusSeconds(7200), "东门菜鸟驿站", "17 号楼 502",
                "CATERING", "一杯热奶茶", 1_200L, Money.ofCnyMinor(300), V4_POLICY, T0, source));
    }

    private static ErrandOrder paidOrder() {
        ErrandOrder created = newOrder(PublicId.random());
        Supervision channel = Supervision.bySystem(PublicId.random(), "payment.succeeded", "msg-e1",
                T0.plusSeconds(60));
        return created.confirmPayment(new ErrandOrder.PaymentConfirmation(PublicId.random(),
                Money.ofCnyMinor(300), PublicId.random(), PublicId.random(), T0.plusSeconds(60)), channel,
                ErrandOrderState.UNPAID, created.version());
    }

    private static ErrandOrder.LocationConsent consent(Instant at) {
        return new ErrandOrder.LocationConsent(1, "rider-terms-2026-09", at, 30.6586D, 104.0634D, 20, at);
    }

    private static RiderEligibility eligibility(ErrandOrder order, PublicId riderId) {
        return new RiderEligibility(riderId, order.orderId(), order.tenantId(), CAMPUS, 3, 1, 800, 3000,
                order.serviceWindowStart(), order.serviceWindowEnd(), T0.plusSeconds(90), T0.plusSeconds(89),
                RiderEligibility.Decision.ELIGIBLE, null);
    }

    private static Object[] acceptedRow(PublicId orderId, PublicId riderId, PublicId payer, PublicId holding) {
        Object[] row = new Object[ROW.length];
        row[0] = UuidBytes.toBytes(orderId.uuid());
        row[1] = 1001L;
        row[2] = "ER-1001-20260919-00000001";
        row[3] = UuidBytes.toBytes(PublicId.random().uuid());
        row[4] = UuidBytes.toBytes(riderId.uuid());
        row[5] = UuidBytes.toBytes(CAMPUS.uuid());
        row[6] = 1;
        row[7] = 800;
        row[8] = UTC_T0;
        row[9] = LocalDateTime.ofInstant(T0.plusSeconds(7200), ZoneOffset.UTC);
        row[10] = "东门菜鸟驿站";
        row[11] = "17 号楼 502";
        // V74 物品三列（本夹具行按"无物品事实"的 NULL 口径）
        row[12] = null;
        row[13] = null;
        row[14] = null;
        row[15] = 300L;
        row[16] = "CNY";
        row[17] = 300L;
        row[18] = 0L;
        row[19] = UuidBytes.toBytes(payer.uuid());
        row[20] = UuidBytes.toBytes(holding.uuid());
        row[23] = null;
        row[24] = null;
        row[25] = "ACCEPTED";
        row[26] = "PAID";
        row[27] = "NOT_SETTLED";
        row[28] = LocalDateTime.ofInstant(T0.plusSeconds(60), ZoneOffset.UTC);
        row[29] = LocalDateTime.ofInstant(T0.plusSeconds(90), ZoneOffset.UTC);
        row[30] = null;
        row[31] = null;
        row[32] = null;
        row[33] = null;
        row[34] = UTC_T0;
        row[35] = LocalDateTime.ofInstant(T0.plusSeconds(90), ZoneOffset.UTC);
        row[36] = 3L;
        row[37] = null;
        fillV4Defaults(row);
        return row;
    }

    private static Object[] paidUnacceptedRow(PublicId orderId) {
        Object[] row = new Object[ROW.length];
        row[0] = UuidBytes.toBytes(orderId.uuid());
        row[1] = 1001L;
        row[2] = "ER-1001-" + orderId.value().substring(0, 8);
        row[3] = UuidBytes.toBytes(PublicId.random().uuid());
        row[4] = null;
        row[5] = UuidBytes.toBytes(CAMPUS.uuid());
        row[6] = 1;
        row[7] = 800;
        row[8] = UTC_T0;
        row[9] = LocalDateTime.ofInstant(T0.plusSeconds(7200), ZoneOffset.UTC);
        row[10] = "东门菜鸟驿站";
        row[11] = "17 号楼 502";
        // V74 物品三列（本夹具行按"无物品事实"的 NULL 口径）
        row[12] = null;
        row[13] = null;
        row[14] = null;
        row[15] = 300L;
        row[16] = "CNY";
        row[17] = 300L;
        row[18] = 0L;
        row[19] = UuidBytes.toBytes(PublicId.random().uuid());
        row[20] = UuidBytes.toBytes(PublicId.random().uuid());
        row[23] = null;
        row[24] = null;
        row[25] = "PAID";
        row[26] = "PAID";
        row[27] = "NOT_SETTLED";
        row[28] = LocalDateTime.ofInstant(T0.plusSeconds(60), ZoneOffset.UTC);
        row[29] = null;
        row[30] = null;
        row[31] = null;
        row[32] = null;
        row[33] = null;
        row[34] = UTC_T0;
        row[35] = LocalDateTime.ofInstant(T0.plusSeconds(60), ZoneOffset.UTC);
        row[36] = 2L;
        row[37] = null;
        fillV4Defaults(row);
        return row;
    }

    /** V4 履约列的缺省形状：策略快照 + 无完成事实 + 无争议。 */
    private static void fillV4Defaults(Object[] row) {
        row[38] = V4_POLICY.policyVersion();
        row[39] = "REQUIRED";
        row[40] = 1;
        row[41] = 3;
        row[42] = "REQUIRED";
        row[43] = 1;
        row[44] = 3;
        row[45] = 30;
        row[46] = 48;
        row[47] = 5;
        row[48] = 180;
        row[49] = 7;
        row[50] = false;
        row[51] = null;
        row[52] = "NONE";
        row[53] = "LOW";
        row[54] = null;
        row[55] = null;
        row[56] = false;
        row[57] = "NONE";
        row[58] = null;
        row[59] = null;
        row[60] = null;
        row[61] = null;
        row[62] = null;
        for (int index = 61; index < ROW.length; index++) {
            row[index] = null;
        }
        row[columnIndex("accept_window_minutes")] = V4_POLICY.acceptWindowMinutes();
        row[columnIndex("pickup_window_minutes")] = V4_POLICY.pickupWindowMinutes();
        row[columnIndex("delivery_window_minutes")] = V4_POLICY.deliveryWindowMinutes();
        row[columnIndex("platform_commission_bps")] = V4_POLICY.platformCommissionBps();
        row[columnIndex("rider_default_bps")] = V4_POLICY.riderDefaultBps();
    }

    private static int columnIndex(String column) {
        for (int index = 0; index < ROW.length; index++) {
            if (ROW[index].getName().equals(column)) {
                return index;
            }
        }
        throw new IllegalArgumentException("夹具列清单里没有 " + column);
    }
}
