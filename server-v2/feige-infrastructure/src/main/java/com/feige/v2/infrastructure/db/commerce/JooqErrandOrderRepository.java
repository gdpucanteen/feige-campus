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
import static org.jooq.impl.DSL.val;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.ErrandCompletionMethod;
import com.feige.v2.commerce.domain.errand.ErrandDisputeStatus;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository.EarningsBucket;
import com.feige.v2.commerce.port.ErrandOrderRepository.UrgeFacts;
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
 * <p>V4 事实分工：完成事实的<b>权威行</b>在 {@code errand_completion_fact}（append-only，
 * 读路径 LEFT JOIN 取回）；{@code errand_order} 上的 {@code completion_method}/{@code completion_backfilled}
 * 只是列表筛选用投影，与事实表在同一事务内写入。履约策略快照、争议镜像、自动完结截止、
 * 阻断原因、风险与关闭原因是聚合自身事实，直接落订单行并随 CAS 一起更新。
 */
public final class JooqErrandOrderRepository implements ErrandOrderRepository {

    private static final Table<?> ORDERS = table(name("errand_order"));
    private static final Table<?> COMPLETIONS = table(name("errand_completion_fact"));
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
    /** V74 物品事实：类型（受控词表）/描述（选填）/价值声明（分，选填）；历史行为 NULL。 */
    private static final Field<String> ITEM_TYPE = field(name("errand_order", "item_type"), String.class);
    private static final Field<String> ITEM_DESCRIPTION =
            field(name("errand_order", "item_description"), String.class);
    private static final Field<Long> ITEM_VALUE_MINOR = field(name("errand_order", "item_value_minor"), Long.class);
    /** V154 来源事实三列：直接发单全 NULL，与历史行同形。 */
    private static final Field<String> SOURCE_KIND =
            field(name("errand_order", "source_kind"), String.class);
    private static final Field<byte[]> SOURCE_ORDER_ID =
            field(name("errand_order", "source_order_id"), byte[].class);
    private static final Field<byte[]> SOURCE_COUNTERPARTY_ID =
            field(name("errand_order", "source_counterparty_id"), byte[].class);
    private static final Field<Integer> SOURCE_PRICING_REVISION =
            field(name("errand_order", "source_pricing_revision"), Integer.class);
    private static final Field<Long> FEE_MINOR = field(name("errand_order", "fee_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("errand_order", "currency"), String.class);
    private static final Field<Long> PAID_MINOR = field(name("errand_order", "paid_minor"), Long.class);
    private static final Field<Long> REFUNDED_MINOR = field(name("errand_order", "refunded_minor"), Long.class);
    private static final Field<byte[]> PAYER_ACCOUNT =
            field(name("errand_order", "payer_account_id"), byte[].class);
    private static final Field<byte[]> HOLDING_ACCOUNT =
            field(name("errand_order", "holding_account_id"), byte[].class);
    /** V171 合票代收事实：1 = 跑腿费随来源单一次性收妥，本单不单独退款。 */
    private static final Field<Byte> COVERED_BY_SOURCE =
            field(name("errand_order", "covered_by_source_order"), Byte.class);
    /** V172：卖家包邮·平台垫付（结算时从卖家净额扣回），与 COVERED_BY_SOURCE 互斥。 */
    private static final Field<Byte> SELLER_PAYOUT_ADVANCE =
            field(name("errand_order", "seller_payout_advance"), Byte.class);
    private static final Field<Long> RIDER_INCOME_MINOR =
            field(name("errand_order", "rider_income_minor"), Long.class);
    private static final Field<Long> RIDER_DEBIT_MINOR =
            field(name("errand_order", "rider_debit_minor"), Long.class);
    private static final Field<String> ORDER_STATE = field(name("errand_order", "order_state"), String.class);
    private static final Field<Integer> URGE_COUNT = field(name("errand_order", "urge_count"), Integer.class);
    private static final Field<java.time.LocalDateTime> LAST_URGE_AT =
            field(name("errand_order", "last_urge_at"), java.time.LocalDateTime.class);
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

    // ---------------------------------------------------------------- V4 履约列
    private static final Field<Integer> POLICY_VERSION =
            field(name("errand_order", "policy_version"), Integer.class);
    private static final Field<String> PICKUP_REQ = field(name("errand_order", "pickup_evidence_req"), String.class);
    private static final Field<Integer> PICKUP_MIN = field(name("errand_order", "pickup_evidence_min"), Integer.class);
    private static final Field<Integer> PICKUP_MAX = field(name("errand_order", "pickup_evidence_max"), Integer.class);
    private static final Field<String> DELIVERY_REQ =
            field(name("errand_order", "delivery_evidence_req"), String.class);
    private static final Field<Integer> DELIVERY_MIN =
            field(name("errand_order", "delivery_evidence_min"), Integer.class);
    private static final Field<Integer> DELIVERY_MAX =
            field(name("errand_order", "delivery_evidence_max"), Integer.class);
    private static final Field<Integer> PHONE_MINUTES =
            field(name("errand_order", "phone_visible_minutes"), Integer.class);
    private static final Field<Integer> AUTO_HOURS =
            field(name("errand_order", "auto_complete_hours"), Integer.class);
    private static final Field<Integer> RECEIPT_MAX =
            field(name("errand_order", "receipt_code_max_attempts"), Integer.class);
    private static final Field<Integer> EVIDENCE_RETENTION =
            field(name("errand_order", "evidence_retention_days"), Integer.class);
    private static final Field<Integer> POST_SALE_DAYS =
            field(name("errand_order", "post_sale_window_days"), Integer.class);
    private static final Field<Boolean> RISK_EXEMPT = field(name("errand_order", "risk_exempt"), Boolean.class);
    private static final Field<Integer> ACCEPT_WINDOW =
            field(name("errand_order", "accept_window_minutes"), Integer.class);
    private static final Field<Integer> PICKUP_WINDOW =
            field(name("errand_order", "pickup_window_minutes"), Integer.class);
    private static final Field<Integer> DELIVERY_WINDOW =
            field(name("errand_order", "delivery_window_minutes"), Integer.class);
    private static final Field<Integer> COMMISSION_BPS =
            field(name("errand_order", "platform_commission_bps"), Integer.class);
    private static final Field<Integer> RIDER_DEFAULT_BPS =
            field(name("errand_order", "rider_default_bps"), Integer.class);
    private static final Field<java.time.LocalDateTime> AUTO_DEADLINE =
            field(name("errand_order", "auto_complete_deadline_at"), java.time.LocalDateTime.class);
    private static final Field<String> BLOCK_REASON =
            field(name("errand_order", "auto_completion_block_reason"), String.class);
    private static final Field<String> RISK_LEVEL = field(name("errand_order", "risk_level"), String.class);
    private static final Field<String> CLOSE_KIND = field(name("errand_order", "close_kind"), String.class);
    private static final Field<String> COMPLETION_METHOD_MIRROR =
            field(name("errand_order", "completion_method"), String.class);
    private static final Field<Boolean> COMPLETION_BACKFILLED =
            field(name("errand_order", "completion_backfilled"), Boolean.class);
    private static final Field<String> DISPUTE_STATUS =
            field(name("errand_order", "dispute_status"), String.class);
    private static final Field<String> DISPUTE_KIND = field(name("errand_order", "dispute_kind"), String.class);
    private static final Field<java.time.LocalDateTime> DISPUTE_OPENED_AT =
            field(name("errand_order", "dispute_opened_at"), java.time.LocalDateTime.class);
    private static final Field<byte[]> DISPUTE_OPENED_BY =
            field(name("errand_order", "dispute_opened_by"), byte[].class);
    private static final Field<String> DISPUTE_CATEGORY =
            field(name("errand_order", "dispute_category"), String.class);
    private static final Field<java.time.LocalDateTime> DISPUTE_RESOLVED_AT =
            field(name("errand_order", "dispute_resolved_at"), java.time.LocalDateTime.class);

    // 完成事实权威行（append-only）
    private static final Field<String> FACT_METHOD = field(name("errand_completion_fact", "method"), String.class);
    private static final Field<byte[]> FACT_OPERATOR =
            field(name("errand_completion_fact", "operator_id"), byte[].class);
    private static final Field<String> FACT_OPERATOR_KIND =
            field(name("errand_completion_fact", "operator_kind"), String.class);
    private static final Field<java.time.LocalDateTime> FACT_AT =
            field(name("errand_completion_fact", "completed_at"), java.time.LocalDateTime.class);
    private static final Field<Long> FACT_ORDER_VERSION =
            field(name("errand_completion_fact", "order_version"), Long.class);
    private static final Field<String> FACT_SUMMARY =
            field(name("errand_completion_fact", "evidence_summary"), String.class);
    private static final Field<String> FACT_JOB_ID =
            field(name("errand_completion_fact", "job_id"), String.class);
    private static final Field<Boolean> FACT_BACKFILLED =
            field(name("errand_completion_fact", "backfilled"), Boolean.class);

    /** 显式类型化投影，列顺序即 map() 的读取顺序。 */
    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ORDER_NO, PUBLISHER_ID, RIDER_ID, CAMPUS_ID,
            REQUIRED_TIER, DISTANCE_METERS, WINDOW_START, WINDOW_END, PICKUP_POINT, DELIVER_TO_POINT,
            ITEM_TYPE, ITEM_DESCRIPTION, ITEM_VALUE_MINOR,
            FEE_MINOR, CURRENCY, PAID_MINOR, REFUNDED_MINOR, PAYER_ACCOUNT, HOLDING_ACCOUNT, COVERED_BY_SOURCE,
            SELLER_PAYOUT_ADVANCE,
            RIDER_INCOME_MINOR, RIDER_DEBIT_MINOR,
            ORDER_STATE, PAYMENT_STATE, SETTLEMENT_STATE,
            PAID_AT, ACCEPTED_AT, PICKED_UP_AT, DELIVERED_AT, COMPLETED_AT, CANCELLED_AT,
            CREATED_AT, UPDATED_AT, VERSION, PENDING_REFUND_TICKET,
            POLICY_VERSION, PICKUP_REQ, PICKUP_MIN, PICKUP_MAX, DELIVERY_REQ, DELIVERY_MIN, DELIVERY_MAX,
            PHONE_MINUTES, AUTO_HOURS, RECEIPT_MAX, EVIDENCE_RETENTION, POST_SALE_DAYS, RISK_EXEMPT,
            AUTO_DEADLINE, BLOCK_REASON, RISK_LEVEL, CLOSE_KIND,
            COMPLETION_METHOD_MIRROR, COMPLETION_BACKFILLED,
            DISPUTE_STATUS, DISPUTE_KIND, DISPUTE_OPENED_AT, DISPUTE_OPENED_BY, DISPUTE_CATEGORY,
            DISPUTE_RESOLVED_AT,
            FACT_METHOD, FACT_OPERATOR, FACT_OPERATOR_KIND, FACT_AT, FACT_ORDER_VERSION, FACT_SUMMARY,
            FACT_JOB_ID, FACT_BACKFILLED,
            // V147 快照五列追加在尾部：既有投影位次不动
            ACCEPT_WINDOW, PICKUP_WINDOW, DELIVERY_WINDOW, COMMISSION_BPS, RIDER_DEFAULT_BPS,
            // V154 来源事实三列同样追加在尾部
            SOURCE_KIND, SOURCE_ORDER_ID, SOURCE_COUNTERPARTY_ID, SOURCE_PRICING_REVISION};

    private final DSLContext dsl;

    private final JooqErrandRiskSignalRepository riskProjection;

    public JooqErrandOrderRepository(DSLContext dsl) {
        this(dsl, null);
    }

    public JooqErrandOrderRepository(DSLContext dsl, JooqErrandRiskSignalRepository riskProjection) {
        this.riskProjection = riskProjection;
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<ErrandOrder> findById(PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return fetchOne(ID.eq(UuidBytes.toBytes(orderId.uuid())));
    }

    @Override
    public Optional<ContactParties> contactParties(long tenantId, PublicId orderId) {
        return dsl.select(PUBLISHER_ID, RIDER_ID, ORDER_STATE, COMPLETED_AT, PHONE_MINUTES).from(ORDERS)
                .where(TENANT_ID.eq(tenantId).and(ID.eq(bytes(orderId))))
                .fetchOptional(row -> new ContactParties(id(row.value1()), id(row.value2()),
                        ErrandOrderState.valueOf(row.value3()), instant(row.value4()), row.value5()));
    }

    @Override
    public Optional<Long> findTenantId(PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        // 只读租户列：跨校请求在解密任何 PII 之前就被拒绝。
        return dsl.select(TENANT_ID).from(ORDERS)
                .where(ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .limit(1)
                .fetchOptional()
                .map(row -> row.get(TENANT_ID));
    }

    @Override
    public Optional<ErrandOrder> findByIdInTenantForUpdate(PublicId orderId, long tenantId) {
        Objects.requireNonNull(orderId, "orderId");
        Optional<Long> owner = findTenantId(orderId);
        if (owner.isEmpty()) {
            return Optional.empty();
        }
        if (owner.get() != tenantId) {
            throw ErrorCode.TENANT_MISMATCH.of("订单 " + orderId + " 不属于租户 " + tenantId);
        }
        // 写入前在可信租户范围内重新读当前行并持有行锁，直到调用方 UnitOfWork 提交：
        // 邀约/拒绝不得基于旧 PAID 快照越过骑手接单的 CAS。
        return dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(COMPLETIONS).on(field(name("errand_completion_fact", "order_id"), byte[].class)
                        .eq(ID))
                .where(ID.eq(bytes(orderId)))
                .and(TENANT_ID.eq(tenantId))
                .forUpdate()
                .fetchOptional()
                .map(this::map);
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
                    .set(ITEM_TYPE, order.itemType())
                    .set(ITEM_DESCRIPTION, order.itemDescription())
                    .set(ITEM_VALUE_MINOR, order.itemValueMinor())
                    // V154 来源事实：三列同生同灭（有 kind 才有 id/对手方，否则全 NULL）
                    .set(SOURCE_KIND, order.source() == null ? null : order.source().kind())
                    .set(SOURCE_ORDER_ID, order.source() == null ? null
                            : UuidBytes.toBytes(order.source().sourceOrderId().uuid()))
                    .set(SOURCE_COUNTERPARTY_ID, order.source() == null ? null
                            : UuidBytes.toBytes(order.source().counterpartyId().uuid()))
                    .set(SOURCE_PRICING_REVISION, order.source() == null
                            ? null : order.source().pricingRevision())
                    .set(field(name("service_type"), String.class), SERVICE_TYPE_OTHER)
                    .set(FEE_MINOR, order.fee().minor())
                    .set(CURRENCY, order.fee().currency())
                    .set(PAID_MINOR, order.paidAmount().minor())
                    .set(REFUNDED_MINOR, order.refundedAmount().minor())
                    .set(PAYER_ACCOUNT, bytes(order.funds().payerAccountId()))
                    .set(HOLDING_ACCOUNT, bytes(order.funds().holdingAccountId()))
                    .set(COVERED_BY_SOURCE, (byte) (order.funds().coveredBySource() ? 1 : 0))
                .set(SELLER_PAYOUT_ADVANCE, (byte) (order.sellerAdvance() ? 1 : 0))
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
                    .set(POLICY_VERSION, order.policy().policyVersion())
                    .set(PICKUP_REQ, order.policy().evidenceFor(ErrandEvidenceStage.PICKUP).requirement().name())
                    .set(PICKUP_MIN, order.policy().evidenceFor(ErrandEvidenceStage.PICKUP).minCount())
                    .set(PICKUP_MAX, order.policy().evidenceFor(ErrandEvidenceStage.PICKUP).maxCount())
                    .set(DELIVERY_REQ, order.policy().evidenceFor(ErrandEvidenceStage.DELIVERY).requirement().name())
                    .set(DELIVERY_MIN, order.policy().evidenceFor(ErrandEvidenceStage.DELIVERY).minCount())
                    .set(DELIVERY_MAX, order.policy().evidenceFor(ErrandEvidenceStage.DELIVERY).maxCount())
                    .set(PHONE_MINUTES, order.policy().phoneVisibleMinutes())
                    .set(AUTO_HOURS, order.policy().autoCompleteHours())
                    .set(RECEIPT_MAX, order.policy().receiptCodeMaxAttempts())
                    .set(EVIDENCE_RETENTION, order.policy().evidenceRetentionDays())
                    .set(POST_SALE_DAYS, order.policy().postSaleWindowDays())
                    .set(RISK_EXEMPT, order.policy().riskExempt())
                    .set(AUTO_DEADLINE, utc(order.autoCompleteDeadlineAt()))
                    .set(BLOCK_REASON, order.blockReason().name())
                    .set(RISK_LEVEL, order.riskLevel().name())
                    .set(CLOSE_KIND, order.closeKind() == null ? null : order.closeKind().name())
                    .set(DISPUTE_STATUS, order.dispute().status().name())
                    .set(DISPUTE_KIND, disputeKindOf(order))
                    .set(DISPUTE_OPENED_AT, utc(order.dispute().openedAt()))
                    .set(DISPUTE_OPENED_BY, bytes(order.dispute().openedBy()))
                    .set(DISPUTE_CATEGORY, order.dispute().category())
                    // V147 快照五列追加在尾部：既有绑定位次不动
                    .set(ACCEPT_WINDOW, order.policy().acceptWindowMinutes())
                    .set(PICKUP_WINDOW, order.policy().pickupWindowMinutes())
                    .set(DELIVERY_WINDOW, order.policy().deliveryWindowMinutes())
                    .set(COMMISSION_BPS, order.policy().platformCommissionBps())
                    .set(RIDER_DEFAULT_BPS, order.policy().riderDefaultBps())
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
                .set(COVERED_BY_SOURCE, (byte) (next.funds().coveredBySource() ? 1 : 0))
                .set(SELLER_PAYOUT_ADVANCE, (byte) (next.sellerAdvance() ? 1 : 0))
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
                .set(AUTO_DEADLINE, utc(next.autoCompleteDeadlineAt()))
                .set(BLOCK_REASON, next.blockReason().name())
                .set(RISK_LEVEL, next.riskLevel().name())
                .set(CLOSE_KIND, next.closeKind() == null ? null : next.closeKind().name())
                .set(COMPLETION_METHOD_MIRROR,
                        next.completion() == null ? null : next.completion().method().name())
                .set(COMPLETION_BACKFILLED,
                        next.completion() != null && next.completion().backfilled())
                .set(DISPUTE_STATUS, next.dispute().status().name())
                .set(DISPUTE_KIND, disputeKindOf(next))
                .set(DISPUTE_OPENED_AT, utc(next.dispute().openedAt()))
                .set(DISPUTE_OPENED_BY, bytes(next.dispute().openedBy()))
                .set(DISPUTE_CATEGORY, next.dispute().category())
                .set(DISPUTE_RESOLVED_AT, utc(next.dispute().resolvedAt()))
                .where(ID.eq(UuidBytes.toBytes(next.orderId().uuid())))
                .and(ORDER_STATE.eq(expectedState.name()))
                .and(VERSION.eq(expectVersion))
                .execute();
        if (affected > 0 && next.completion() != null
                && next.completion().orderVersion() == next.version()) {
            // 完成事实权威行：只在"本次 CAS 正是完成迁移"时写入——事实里冻结的 orderVersion
            // 等于完成后的订单版本；完成之后的任何 CAS（结算回执/失败重试/风险调整）都带着
            // 更高的版本，重入这里绝不能再插一次，否则 PK 冲突（ErrandLifecycleChainIT 实证）。
            // CAS 与本插入共用同一事务，"状态已改、事实缺失"的崩溃窗口不存在。
            dsl.insertInto(COMPLETIONS)
                    .set(field(name("errand_completion_fact", "order_id"), byte[].class),
                            UuidBytes.toBytes(next.orderId().uuid()))
                    .set(field(name("errand_completion_fact", "tenant_id"), Long.class), next.tenantId())
                    .set(FACT_METHOD, next.completion().method().name())
                    .set(FACT_OPERATOR, UuidBytes.toBytes(next.completion().operatorId().uuid()))
                    .set(FACT_OPERATOR_KIND, next.completion().operatorKind())
                    .set(FACT_AT, utc(next.completion().at()))
                    .set(FACT_ORDER_VERSION, next.completion().orderVersion())
                    .set(FACT_SUMMARY, next.completion().evidenceSummary())
                    .set(FACT_JOB_ID, next.completion().jobId())
                    .set(FACT_BACKFILLED, next.completion().backfilled())
                    .set(field(name("errand_completion_fact", "created_at"), java.time.LocalDateTime.class),
                            utc(next.completion().at()))
                    .execute();
        }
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
     * <p>按持久接受/确认交接事实计：本人释放解除对应承接轮次，取消不抹掉已占用的运力。
     * 缺少接受审计的旧单沿用可核对的接单快照和首次交出事实，不改写原始 {@code accepted_at}。
     */
    @Override
    public int countAcceptedBetween(long tenantId, PublicId riderId, Instant from, Instant to) {
        Objects.requireNonNull(riderId, "riderId");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        return acceptedCounts(dsl, tenantId, java.util.List.of(UuidBytes.toBytes(riderId.uuid())), from, to)
                .getOrDefault(riderId.value(), 0);
    }

    /** 按承接轮次计数；本人释放仅解除当前轮，交出事实和旧单快照仍可核对。 */
    static java.util.Map<String, Integer> acceptedCounts(DSLContext dsl, long tenantId, java.util.List<byte[]> ids,
                                                         Instant from, Instant to) {
        if (ids.isEmpty()) return java.util.Map.of();
        // 这里只拼参数占位符，骑手 ID / 租户 / 时间全部绑定，不拼用户输入。
        String placeholders = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
        String sql = """
                WITH assignments AS (
                    SELECT m.aggregate_id AS order_id, m.operator_id AS rider_id,
                           m.moved_at AS quota_at, m.to_version AS order_version
                    FROM trade_order_move m
                    WHERE m.tenant_id = ? AND m.aggregate_type = 'errand_order'
                      AND m.action = 'errand.accept' AND m.operator_id IN (%s)
                    UNION ALL
                    SELECT h.order_id, h.to_rider, h.to_confirmed_at, hm.to_version
                    FROM errand_handoff h
                    LEFT JOIN trade_order_move hm
                      ON hm.tenant_id = h.tenant_id AND hm.aggregate_type = 'errand_order'
                     AND hm.aggregate_id = h.order_id AND hm.action = 'errand.handoff.confirm'
                     AND hm.approval_ref = BIN_TO_UUID(h.id)
                    WHERE h.tenant_id = ? AND h.status = 'CONFIRMED' AND h.to_rider IN (%s)
                    UNION ALL
                    SELECT legacy.id, COALESCE(legacy.first_from_rider, legacy.rider_id), legacy.accepted_at, NULL
                    FROM (
                        SELECT o.id, o.rider_id, o.accepted_at,
                               (SELECT h.from_rider FROM errand_handoff h
                                WHERE h.tenant_id = o.tenant_id AND h.order_id = o.id
                                  AND h.status = 'CONFIRMED' AND h.to_confirmed_at >= o.accepted_at
                                ORDER BY h.to_confirmed_at, h.id LIMIT 1) AS first_from_rider
                        FROM errand_order o
                        WHERE o.tenant_id = ? AND o.accepted_at IS NOT NULL
                    ) legacy
                    WHERE COALESCE(legacy.first_from_rider, legacy.rider_id) IN (%s)
                      AND NOT EXISTS (SELECT 1 FROM trade_order_move m
                                      WHERE m.tenant_id = ? AND m.aggregate_type = 'errand_order'
                                        AND m.aggregate_id = legacy.id AND m.action = 'errand.accept'
                                        AND (legacy.first_from_rider IS NULL
                                             OR (m.operator_id = legacy.first_from_rider
                                                 AND m.moved_at = legacy.accepted_at)))
                )
                SELECT a.rider_id AS rider, COUNT(*) AS count
                FROM assignments a
                WHERE a.quota_at >= ? AND a.quota_at < ?
                  AND NOT EXISTS (
                      SELECT 1 FROM trade_order_move r
                      WHERE r.tenant_id = ? AND r.aggregate_type = 'errand_order'
                        AND r.aggregate_id = a.order_id AND r.operator_id = a.rider_id
                        AND r.action = 'errand.released'
                        AND ((a.order_version IS NOT NULL AND r.to_version > a.order_version)
                             OR (a.order_version IS NULL AND r.moved_at > a.quota_at))
                        AND NOT EXISTS (
                            SELECT 1 FROM assignments n
                            WHERE n.order_id = a.order_id AND n.rider_id = a.rider_id
                              AND ((a.order_version IS NOT NULL AND n.order_version IS NOT NULL
                                    AND n.order_version > a.order_version)
                                   OR ((a.order_version IS NULL OR n.order_version IS NULL)
                                       AND n.quota_at > a.quota_at))
                              AND ((n.order_version IS NOT NULL AND n.order_version < r.to_version)
                                   OR (n.order_version IS NULL AND n.quota_at < r.moved_at))
                        )
                  )
                GROUP BY a.rider_id
                """.replace("%s", placeholders);
        java.util.List<Object> bindings = new java.util.ArrayList<>();
        for (int group = 0; group < 3; group++) {
            bindings.add(tenantId);
            bindings.addAll(ids);
        }
        bindings.add(tenantId);
        bindings.add(utc(from));
        bindings.add(utc(to));
        bindings.add(tenantId);
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        for (Record row : dsl.fetch(sql, bindings.toArray())) {
            byte[] rider = row.get("rider", byte[].class);
            Integer count = row.get("count", Integer.class);
            if (rider == null || count == null) {
                throw ErrorCode.INTERNAL_ERROR.of("骑手当日接单量统计未返回完整结果");
            }
            counts.put(UuidBytes.toString(rider), count);
        }
        return counts;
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
                                                   int pageSize, ErrandOrderState state) {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(partyId, "partyId");
        Field<byte[]> party = role == PartyRole.PUBLISHER ? PUBLISHER_ID : RIDER_ID;
        Condition predicate = TENANT_ID.eq(tenantId).and(party.eq(UuidBytes.toBytes(partyId.uuid())));
        if (state != null) {
            predicate = predicate.and(ORDER_STATE.eq(state.name()));
        }
        String pageIndex = role == PartyRole.PUBLISHER
                ? "idx_errand_publisher_page" : "idx_errand_rider_page";
        return scan(predicate, cursor, pageSize, ORDERS.forceIndex(pageIndex));
    }

    @Override
    public CursorPage<ErrandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId, String cursor,
                                                   int pageSize) {
        return findPageByParty(role, tenantId, partyId, cursor, pageSize, null);
    }

    /**
     * 接单广场（本校 PAID 且无骑手的待接单池）。租户必须在谓词里，跨校订单绝不下发。
     *
     * <p>排序是 <b>ID 正序（FIFO，最旧优先）</b>，不是疏忽：游标分页要求排序键唯一且稳定
     * （{@code ID.gt} 即游标水位），而 FIFO 对骑手也是公平口径——先发的单先被接走，
     * 不会出现"老单永远沉底"。紧迫度判断交给骑手（订单卡展示要求送达时间与剩余时间），
     * 超时未接的单由超时任务按 {@code EXPIRED_NO_RIDER} 关单出池，不靠排序过滤。
     */
    @Override
    public CursorPage<ErrandOrder> findOpenPool(long tenantId, String cursor, int pageSize) {
        return scan(TENANT_ID.eq(tenantId)
                .and(ORDER_STATE.eq(ErrandOrderState.PAID.name()))
                .and(RIDER_ID.isNull()), cursor, pageSize);
    }

    /**
     * 任务搜索（用户侧）：可见池 = 可接单（PAID 无骑手）∪ 进行中（ACCEPTED/PICKED_UP/
     * DELIVERED_AWAITING_CONFIRMATION）。关键词对取货点与物品描述做大小写不敏感 LIKE，
     * 通配符按显式转义符 {@code !} 转义（用户输入的 %/_ 是字面量而不是通配符）。
     */
    @Override
    public CursorPage<ErrandOrder> findVisibleTasks(long tenantId, String keyword, String cursor, int pageSize) {
        return findVisibleTasks(tenantId, keyword, cursor, pageSize, true);
    }

    @Override
    public CursorPage<ErrandOrder> findVisibleTasks(long tenantId, String keyword, String cursor, int pageSize,
                                                    boolean includeAwaitingAcceptance) {
        List<String> visibleStates = includeAwaitingAcceptance
                ? List.of(ErrandOrderState.PAID.name(), ErrandOrderState.ACCEPTED.name(),
                ErrandOrderState.PICKED_UP.name(), ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION.name())
                : List.of(ErrandOrderState.ACCEPTED.name(), ErrandOrderState.PICKED_UP.name(),
                ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION.name());
        Condition predicate = TENANT_ID.eq(tenantId).and(ORDER_STATE.in(visibleStates));
        if (keyword != null && !keyword.isBlank()) {
            String like = "%" + keyword.trim()
                    .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            predicate = predicate.and(PICKUP_POINT.likeIgnoreCase(like, '!')
                    .or(ITEM_DESCRIPTION.likeIgnoreCase(like, '!')));
        }
        return scan(predicate, cursor, pageSize);
    }

    @Override
    public CursorPage<ErrandOrder> findAcceptanceOverdue(Instant now, String cursor, int limit) {
        return scan(ORDER_STATE.eq(ErrandOrderState.PAID.name())
                .and(RIDER_ID.isNull())
                .and(PAID_AT.isNotNull())
                .and(overdue(PAID_AT, ACCEPT_WINDOW, now)), cursor, limit);
    }

    @Override
    public CursorPage<ErrandOrder> findAwaitingPaymentBefore(Instant createdBefore, String cursor, int limit) {
        return scan(ORDER_STATE.eq(ErrandOrderState.UNPAID.name())
                .and(CREATED_AT.le(utc(createdBefore))), cursor, limit);
    }

    @Override
    public CursorPage<ErrandOrder> findPickupOverdue(Instant now, String cursor, int limit) {
        return scan(ORDER_STATE.eq(ErrandOrderState.ACCEPTED.name())
                .and(RIDER_ID.isNotNull())
                .and(ACCEPTED_AT.isNotNull())
                .and(overdue(ACCEPTED_AT, PICKUP_WINDOW, now)), cursor, limit);
    }

    @Override
    public CursorPage<ErrandOrder> findDeliveryOverdue(Instant now, String cursor, int limit) {
        return scan(ORDER_STATE.eq(ErrandOrderState.PICKED_UP.name())
                .and(RIDER_ID.isNotNull())
                .and(PICKED_UP_AT.isNotNull())
                .and(overdue(PICKED_UP_AT, DELIVERY_WINDOW, now)), cursor, limit);
    }

    /** 起点 + 本单快照窗口 <= now：窗口按行取（V147），含头语义与聚合侧 {@code !now.isBefore(deadline)} 一致。 */
    private static Condition overdue(Field<java.time.LocalDateTime> startedAt, Field<Integer> windowMinutes,
                                     Instant now) {
        return startedAt.le(field("DATE_SUB({0}, INTERVAL {1} MINUTE)", java.time.LocalDateTime.class,
                val(utc(now)), windowMinutes));
    }

    @Override
    public CursorPage<ErrandOrder> findAwaitingConfirmationBefore(Instant deadlineBefore, String cursor, int limit) {
        return scan(ORDER_STATE.eq(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION.name())
                .and(AUTO_DEADLINE.isNotNull())
                .and(AUTO_DEADLINE.le(utc(deadlineBefore))), cursor, limit);
    }

    @Override
    public CursorPage<ErrandOrder> findAwaitingSettlementBefore(Instant requestedBefore, String cursor, int limit) {
        // 两类"命令在途未落地"必须一起扫（P1-5）。只扫完成态会让中止单的在途退款永远停在
        // REFUND_REQUESTED：那笔钱的退款命令要么没投出去（登记工单后崩），要么被资金上下文拒绝，
        // 而没有任何东西会再试第二次。
        Condition earningDue = ORDER_STATE.in(completedStates())
                .and(SETTLEMENT_STATE.ne(SettlementState.SETTLED.name()))
                .and(COMPLETED_AT.isNotNull())
                .and(COMPLETED_AT.le(utc(requestedBefore)));
        Condition refundDue = ORDER_STATE.eq(ErrandOrderState.CANCELLED.name())
                .and(PAYMENT_STATE.eq(PaymentState.REFUND_REQUESTED.name()))
                // 工单号是出账咽喉的钥匙：没有它 refundCommand 根本造不出来（域内硬校验），
                // 扫进来的单也只会被 in-tx 复核干净跳过。这里先在谓词里排掉，省一次无谓的事务。
                .and(PENDING_REFUND_TICKET.isNotNull())
                .and(CANCELLED_AT.isNotNull())
                .and(CANCELLED_AT.le(utc(requestedBefore)));
        return scan(earningDue.or(refundDue), cursor, limit);
    }

    /**
     * 后台筛选列表：租户谓词永远第一个进 {@code WHERE}（平台管理员也不跨校——本轮口径），
     * 其余条件按"给了才拼"逐项追加。completionMethod 不设筛选——它与 state 一一对应
     * （COMPLETED_MANUAL/AUTO/ADMIN），多一枚冗余筛选只会让两个入口各说一套。
     * 非法词表值由交付层在进 SQL 前拒绝，这里只做等值匹配。
     */
    @Override
    public CursorPage<ErrandOrder> findAdminPage(long tenantId, ErrandOrderRepository.AdminFilter filter,
                                                 String cursor, int limit) {
        return scan(adminFilter(tenantId, filter), cursor, limit);
    }

    private Condition adminFilter(long tenantId, AdminFilter filter) {
        Objects.requireNonNull(filter, "filter");
        Condition predicate = TENANT_ID.eq(tenantId);
        if (filter.state() != null) {
            predicate = predicate.and(ORDER_STATE.eq(filter.state()));
        }
        if (filter.blockReason() != null) {
            predicate = predicate.and(BLOCK_REASON.eq(filter.blockReason()));
        }
        if (filter.riskLevel() != null) {
            predicate = predicate.and(RISK_LEVEL.eq(filter.riskLevel()));
        }
        if (Boolean.TRUE.equals(filter.disputeOpen())) {
            predicate = predicate.and(DISPUTE_STATUS.eq(ErrandDisputeStatus.OPEN.name()));
        }
        if (Boolean.TRUE.equals(filter.pendingConfirmation())) {
            Objects.requireNonNull(filter.now(), "pendingConfirmation 筛选必须携带服务端当前时刻");
            predicate = predicate.and(ORDER_STATE.eq(
                            ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION.name()))
                    .and(AUTO_DEADLINE.isNotNull())
                    .and(AUTO_DEADLINE.le(utc(filter.now().plus(java.time.Duration.ofHours(24)))));
        }
        if (filter.sourceKind() != null) {
            // V154 来源筛选：NONE = 只看直接发单（source_kind 为空的那些行，含名 V154 之前的历史单）；
            // 其余取值按 source_kind 等值。source_kind 与 source_order_id 同生同灭，谓词只需一枚。
            predicate = predicate.and("NONE".equals(filter.sourceKind())
                    ? SOURCE_KIND.isNull()
                    : SOURCE_KIND.eq(filter.sourceKind()));
        }
        if (filter.sourceOrderId() != null) {
            // 反查面：给一张来源单 ID 就能捞出它叫过的全部跑腿单（含历史上已终态的，供对账与赔付出账）
            predicate = predicate.and(SOURCE_ORDER_ID.eq(
                    UuidBytes.toBytes(filter.sourceOrderId().uuid())));
        }
        if (filter.closeKind() != null) {
            // V155 关单方式筛选：NONE 是"这单没被关"的哨兵（close_kind 为空），其余按等值。
            // close_kind 只有 CANCELLED 态有值，所以带非 NONE 值时本谓词天然只剩取消单。
            predicate = predicate.and("NONE".equals(filter.closeKind())
                    ? CLOSE_KIND.isNull()
                    : CLOSE_KIND.eq(filter.closeKind()));
        }
        if (filter.orderNo() != null) {
            predicate = predicate.and(ORDER_NO.eq(filter.orderNo()));
        }
        if (filter.sourceOrderNo() != null) {
            Field<byte[]> sourceId = field(name("secondhand_order", "id"), byte[].class);
            Field<Long> sourceTenantId = field(name("secondhand_order", "tenant_id"), Long.class);
            Field<String> sourceOrderNo = field(name("secondhand_order", "order_no"), String.class);
            predicate = predicate.and(SOURCE_ORDER_ID.in(dsl.select(sourceId)
                    .from(table(name("secondhand_order")))
                    .where(sourceTenantId.eq(tenantId).and(sourceOrderNo.eq(filter.sourceOrderNo())))));
        }
        if (filter.riderId() != null) {
            predicate = predicate.and(RIDER_ID.eq(UuidBytes.toBytes(filter.riderId().uuid())));
        }
        if (filter.campusId() != null) {
            predicate = predicate.and(CAMPUS_ID.eq(UuidBytes.toBytes(filter.campusId().uuid())));
        }
        if (filter.createdFrom() != null) {
            predicate = predicate.and(CREATED_AT.ge(utc(filter.createdFrom())));
        }
        if (filter.createdTo() != null) {
            predicate = predicate.and(CREATED_AT.lt(utc(filter.createdTo())));
        }
        return predicate;
    }

    /**
     * 救援队列：持久风险或 OPEN 跟进任务（可选再按具体阻断原因等值过滤），按截止时间升序、
     * NULL 最后。新游标用精确微秒 keyset（{@code u<epochMicros>|<id>}），旧毫秒游标在当前租户内
     * 通过游标 ID 读取精确截止时间后续页，并在响应时升级为新格式。
     */
    @Override
    public CursorPage<ErrandOrder> findRescueQueue(long tenantId, String blockReason, String cursor, int limit,
                                                 Instant now, java.time.Duration settlementRetryDelay) {
        Condition condition = rescueCondition(tenantId, blockReason, cursor, now, settlementRetryDelay);
        List<ErrandOrder> fetched = dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(COMPLETIONS).on(field(name("errand_completion_fact", "order_id"), byte[].class).eq(ID))
                .where(condition).orderBy(AUTO_DEADLINE.asc().nullsLast(), ID.asc()).limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, this::rescueCursorOf);
    }

    private Condition rescueCondition(long tenantId, String blockReason, String cursor, Instant now,
                                      java.time.Duration settlementRetryDelay) {
        var risks = riskProjection == null ? new JooqErrandRiskSignalRepository(dsl, settlementRetryDelay) : riskProjection;
        Condition openTask = org.jooq.impl.DSL.exists(org.jooq.impl.DSL.selectOne()
                .from(table(name("errand_sla_task")))
                .where(field(name("errand_sla_task", "tenant_id"), Long.class).eq(TENANT_ID))
                .and(field(name("errand_sla_task", "order_id"), byte[].class).eq(ID))
                .and(field(name("errand_sla_task", "status"), String.class).eq("OPEN")));
        Condition predicate = TENANT_ID.eq(tenantId).and(risks.activeRiskCondition(now).or(openTask));
        if (blockReason != null) {
            predicate = predicate.and(BLOCK_REASON.eq(blockReason));
        }
        return cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(afterRescueCursor(tenantId, cursor));
    }

    private org.jooq.SelectJoinStep<Record> adminSummaryQuery() {
        return dsl.select(ID, ORDER_NO, ORDER_STATE, FACT_METHOD, BLOCK_REASON, RISK_LEVEL, DISPUTE_STATUS,
                AUTO_DEADLINE, DELIVERED_AT, COMPLETED_AT, PUBLISHER_ID, RIDER_ID, FEE_MINOR, CURRENCY,
                CLOSE_KIND, CREATED_AT, VERSION, ITEM_TYPE, ITEM_VALUE_MINOR, WINDOW_END,
                SOURCE_KIND, SOURCE_ORDER_ID, SOURCE_PRICING_REVISION).from(ORDERS)
                .leftJoin(COMPLETIONS).on(field(name("errand_completion_fact", "order_id"), byte[].class).eq(ID));
    }

    private static AdminOrderSummary adminSummaryOf(Record row) {
        return new AdminOrderSummary(id(row.get(ID)), row.get(ORDER_NO), row.get(ORDER_STATE), row.get(FACT_METHOD),
                row.get(BLOCK_REASON), row.get(RISK_LEVEL), row.get(DISPUTE_STATUS), instant(row.get(AUTO_DEADLINE)),
                instant(row.get(DELIVERED_AT)), instant(row.get(COMPLETED_AT)), id(row.get(PUBLISHER_ID)),
                id(row.get(RIDER_ID)), row.get(FEE_MINOR), row.get(CURRENCY), row.get(CLOSE_KIND),
                instant(row.get(CREATED_AT)), row.get(VERSION), row.get(ITEM_TYPE), row.get(ITEM_VALUE_MINOR),
                instant(row.get(WINDOW_END)), Objects.requireNonNullElse(row.get(SOURCE_KIND), "NONE"),
                id(row.get(SOURCE_ORDER_ID)), row.get(SOURCE_PRICING_REVISION));
    }

    @Override
    public Optional<AdminOrderSummary> adminSummary(long tenantId, PublicId order) {
        return adminSummaryQuery().where(TENANT_ID.eq(tenantId).and(ID.eq(bytes(order))))
                .fetchOptional(JooqErrandOrderRepository::adminSummaryOf);
    }

    @Override
    public Optional<AdminFulfillmentText> adminFulfillmentText(long tenantId, PublicId order) {
        return dsl.select(PICKUP_POINT, DELIVER_TO_POINT, ITEM_DESCRIPTION).from(ORDERS)
                .where(TENANT_ID.eq(tenantId).and(ID.eq(bytes(order))))
                .fetchOptional(row -> new AdminFulfillmentText(row.value1(), row.value2(), row.value3()));
    }

    @Override
    public CursorPage<AdminOrderSummary> adminSummaryPage(long tenantId, AdminFilter filter, String cursor, int limit) {
        Condition predicate = adminFilter(tenantId, filter);
        if (cursor != null) predicate = predicate.and(ID.gt(bytes(PublicId.parse(cursor))));
        var rows = adminSummaryQuery().where(predicate).orderBy(ID.asc()).limit(limit + 1)
                .fetch(JooqErrandOrderRepository::adminSummaryOf);
        return pageOf(rows, limit, row -> row.id().value());
    }

    @Override
    public CursorPage<AdminOrderSummary> rescueSummaryPage(long tenantId, String reason, String cursor, int limit,
            Instant now, java.time.Duration retryDelay) {
        var rows = adminSummaryQuery().where(rescueCondition(tenantId, reason, cursor, now, retryDelay))
                .orderBy(AUTO_DEADLINE.asc().nullsLast(), ID.asc()).limit(limit + 1)
                .fetch(JooqErrandOrderRepository::adminSummaryOf);
        return pageOf(rows, limit, row -> "u" + (row.autoCompleteDeadlineAt() == null ? "n"
                : epochMicros(row.autoCompleteDeadlineAt())) + "|" + row.id().value());
    }

    /** 复合 keyset"下一页"条件：先比截止时刻，同刻再比 ID；无截止的单按 NULLS LAST 落在队尾。 */
    private Condition afterRescueCursor(long tenantId, String cursor) {
        int separator = cursor.indexOf('|');
        if (separator <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的救援队列游标");
        }
        String deadlinePart = cursor.substring(0, separator);
        String idPart = cursor.substring(separator + 1);
        PublicId cursorId;
        try {
            cursorId = PublicId.parse(idPart);
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的救援队列游标");
        }
        byte[] cursorBytes = UuidBytes.toBytes(cursorId.uuid());
        if (deadlinePart.startsWith("u")) {
            String microsPart = deadlinePart.substring(1);
            if ("n".equals(microsPart)) {
                return afterRescueDeadline(null, cursorBytes);
            }
            try {
                long epochMicros = Long.parseLong(microsPart);
                Instant cursorInstant = Instant.ofEpochSecond(Math.floorDiv(epochMicros, 1_000_000L),
                        Math.floorMod(epochMicros, 1_000_000L) * 1_000L);
                return afterRescueDeadline(utc(cursorInstant), cursorBytes);
            } catch (NumberFormatException | java.time.DateTimeException malformed) {
                throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的救援队列游标");
            }
        }
        // 兼容当前滚动窗口内已发出的旧 cursor。旧格式本身丢了微秒，使用本校游标行回读
        // 精确 DATETIME(6)，并确认该毫秒仍对应同一个截止时刻。失效或跨校 cursor 拒绝续页。
        Record cursorRow = dsl.select(AUTO_DEADLINE)
                .from(ORDERS)
                .where(TENANT_ID.eq(tenantId).and(ID.eq(cursorBytes)).and(BLOCK_REASON.ne(
                        com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason.NONE.name())))
                .fetchOne();
        if (cursorRow == null) {
            throw ErrorCode.VALIDATION_FAILED.of("救援队列游标已失效，请刷新列表");
        }
        java.time.LocalDateTime exactDeadline = cursorRow.get(AUTO_DEADLINE);
        if ("n".equals(deadlinePart)) {
            if (exactDeadline != null) {
                throw ErrorCode.VALIDATION_FAILED.of("救援队列游标已变化，请刷新列表");
            }
            return afterRescueDeadline(null, cursorBytes);
        }
        try {
            long legacyMillis = Long.parseLong(deadlinePart);
            if (exactDeadline == null || exactDeadline.toInstant(java.time.ZoneOffset.UTC).toEpochMilli() != legacyMillis) {
                throw ErrorCode.VALIDATION_FAILED.of("救援队列游标已变化，请刷新列表");
            }
            return afterRescueDeadline(exactDeadline, cursorBytes);
        } catch (NumberFormatException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的救援队列游标");
        }
    }

    private Condition afterRescueDeadline(java.time.LocalDateTime cursorDeadline, byte[] cursorBytes) {
        if (cursorDeadline == null) {
            return AUTO_DEADLINE.isNull().and(ID.gt(cursorBytes));
        }
        return AUTO_DEADLINE.isNotNull().and(AUTO_DEADLINE.gt(cursorDeadline))
                .or(AUTO_DEADLINE.eq(cursorDeadline).and(ID.gt(cursorBytes)))
                .or(AUTO_DEADLINE.isNull());
    }

    private String rescueCursorOf(ErrandOrder order) {
        return "u" + (order.autoCompleteDeadlineAt() == null ? "n"
                : String.valueOf(epochMicros(order.autoCompleteDeadlineAt())))
                + "|" + order.orderId().value();
    }

    private static long epochMicros(Instant instant) {
        return Math.addExact(Math.multiplyExact(instant.getEpochSecond(), 1_000_000L), instant.getNano() / 1_000L);
    }

    // ---------------------------------------------------------------- 用户档案投影（E09）

    /** 当事人订单总数：租户 + 角色（requester/rider）两把锁同时进 WHERE 的一次 count。 */
    @Override
    public int countByParty(long tenantId, PublicId partyId, PartyRole role) {
        return countParty(tenantId, partyId, role, false);
    }

    /** 当事人已完成订单数：同一谓词组再叠加三种完成态（IN 一组，一次 SQL）。 */
    @Override
    public int countCompletedByParty(long tenantId, PublicId partyId, PartyRole role) {
        return countParty(tenantId, partyId, role, true);
    }

    @Override
    public Map<ErrandOrderState, Integer> countByStates(long tenantId, Set<ErrandOrderState> states) {
        Objects.requireNonNull(states, "states");
        if (states.isEmpty()) return Map.of();
        List<String> names = states.stream().map(Enum::name).toList();
        Map<ErrandOrderState, Integer> counts = new LinkedHashMap<>();
        dsl.select(ORDER_STATE, org.jooq.impl.DSL.count())
                .from(ORDERS)
                .where(TENANT_ID.eq(tenantId).and(ORDER_STATE.in(names)))
                .groupBy(ORDER_STATE)
                .fetch()
                .forEach(row -> counts.put(ErrandOrderState.valueOf(row.get(ORDER_STATE)), row.get(1, Integer.class)));
        return Map.copyOf(counts);
    }

    private int countParty(long tenantId, PublicId partyId, PartyRole role, boolean completedOnly) {
        Objects.requireNonNull(partyId, "partyId");
        Field<byte[]> party = role == PartyRole.PUBLISHER ? PUBLISHER_ID : RIDER_ID;
        Condition predicate = TENANT_ID.eq(tenantId).and(party.eq(UuidBytes.toBytes(partyId.uuid())));
        if (completedOnly) {
            predicate = predicate.and(ORDER_STATE.in(completedStates()));
        }
        Integer counted = dsl.selectCount()
                .from(ORDERS)
                .where(predicate)
                .fetchOne(0, Integer.class);
        if (counted == null) {
            throw ErrorCode.INTERNAL_ERROR.of("用户跑腿订单计数统计未返回结果");
        }
        return counted;
    }

    /** 最近参与订单：租户 + 任一侧当事人，按 ID 倒序取前 limit 条（不需要事实表 join 的行也照读）。 */
    @Override
    public List<ErrandOrder> findRecentByParty(long tenantId, PublicId partyId, int limit) {
        Objects.requireNonNull(partyId, "partyId");
        byte[] partyBytes = UuidBytes.toBytes(partyId.uuid());
        return dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(COMPLETIONS).on(field(name("errand_completion_fact", "order_id"), byte[].class)
                        .eq(ID))
                .where(TENANT_ID.eq(tenantId)
                        .and(PUBLISHER_ID.eq(partyBytes).or(RIDER_ID.eq(partyBytes))))
                .orderBy(ID.desc())
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public CursorPage<ErrandOrder> findAdminTimelinePage(long tenantId, PublicId userId, String cursor, int limit) {
        Objects.requireNonNull(userId, "userId");
        byte[] userBytes = UuidBytes.toBytes(userId.uuid());
        Condition predicate = TENANT_ID.eq(tenantId)
                .and(PUBLISHER_ID.eq(userBytes).or(RIDER_ID.eq(userBytes)));
        return scanDesc(predicate, cursor, limit);
    }

    private CursorPage<ErrandOrder> scanDesc(Condition predicate, String cursor, int limit) {
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<ErrandOrder> fetched = dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(COMPLETIONS).on(field(name("errand_completion_fact", "order_id"), byte[].class)
                        .eq(ID))
                .where(condition)
                .orderBy(ID.desc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, order -> order.orderId().value());
    }

    private static String[] completedStates() {
        return new String[] {ErrandOrderState.COMPLETED_MANUAL.name(), ErrandOrderState.COMPLETED_AUTO.name(),
                ErrandOrderState.COMPLETED_ADMIN.name()};
    }

    /**
     * 仍占着来源单的态（V154 去重闸口径，单一事实来源在 {@link ErrandOrderState#occupiesSource()}）：货没到
     * 买家手里就算在途。此查询仅判当前占用；历史取货/完成事实另由 findPickedUpBySource 守住，不能据终态授权第二趟。
     */
    private static String[] sourceOccupyingStates() {
        return Arrays.stream(ErrandOrderState.values())
                .filter(ErrandOrderState::occupiesSource)
                .map(Enum::name)
                .toArray(String[]::new);
    }

    @Override
    public Optional<ErrandOrder> findActiveBySource(long tenantId, String sourceKind, PublicId sourceOrderId) {
        Objects.requireNonNull(sourceKind, "sourceKind");
        Objects.requireNonNull(sourceOrderId, "sourceOrderId");
        // 与 findLatestBySource 同形，多的只是"还占着来源单"谓词与 limit 1：被挡的人要看到的是
        // "挡你的那张单长什么样"，而不是"有没有"。
        return dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(COMPLETIONS).on(field(name("errand_completion_fact", "order_id"), byte[].class)
                        .eq(ID))
                .where(TENANT_ID.eq(tenantId))
                .and(SOURCE_KIND.eq(sourceKind))
                .and(SOURCE_ORDER_ID.eq(UuidBytes.toBytes(sourceOrderId.uuid())))
                .and(ORDER_STATE.in(sourceOccupyingStates()))
                .orderBy(ID.desc())
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<ErrandOrder> findLatestBySource(long tenantId, String sourceKind, PublicId sourceOrderId) {
        Objects.requireNonNull(sourceKind, "sourceKind");
        Objects.requireNonNull(sourceOrderId, "sourceOrderId");
        // 与 fetchOne 同形（COLUMNS 里有完成事实列，必须带 COMPLETIONS 左连接），只多一条"最新在前"的排序。
        return dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(COMPLETIONS).on(field(name("errand_completion_fact", "order_id"), byte[].class)
                        .eq(ID))
                .where(TENANT_ID.eq(tenantId))
                .and(SOURCE_KIND.eq(sourceKind))
                .and(SOURCE_ORDER_ID.eq(UuidBytes.toBytes(sourceOrderId.uuid())))
                .orderBy(ID.desc())
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<ErrandOrder> findPickedUpBySource(long tenantId, String sourceKind, PublicId sourceOrderId) {
        Objects.requireNonNull(sourceKind, "sourceKind");
        Objects.requireNonNull(sourceOrderId, "sourceOrderId");
        String[] pickedUpStates = Arrays.stream(ErrandOrderState.values())
                .filter(ErrandOrderState::pickedUpOrLater).map(Enum::name).toArray(String[]::new);
        return dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(COMPLETIONS).on(field(name("errand_completion_fact", "order_id"), byte[].class).eq(ID))
                .where(TENANT_ID.eq(tenantId))
                .and(SOURCE_KIND.eq(sourceKind))
                .and(SOURCE_ORDER_ID.eq(UuidBytes.toBytes(sourceOrderId.uuid())))
                .and(PICKED_UP_AT.isNotNull().or(DELIVERED_AT.isNotNull()).or(COMPLETED_AT.isNotNull())
                        .or(ORDER_STATE.in(pickedUpStates)))
                .orderBy(ID.desc()).limit(1)
                .fetch(this::map).stream().findFirst();
    }

    @Override
    public Optional<ErrandOrder> findUnresolvedRefundBySource(long tenantId, String sourceKind, PublicId sourceOrderId) {
        Objects.requireNonNull(sourceKind, "sourceKind");
        Objects.requireNonNull(sourceOrderId, "sourceOrderId");
        return dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(COMPLETIONS).on(field(name("errand_completion_fact", "order_id"), byte[].class).eq(ID))
                .where(TENANT_ID.eq(tenantId))
                .and(SOURCE_KIND.eq(sourceKind))
                .and(SOURCE_ORDER_ID.eq(UuidBytes.toBytes(sourceOrderId.uuid())))
                .and(PAYMENT_STATE.eq(PaymentState.REFUND_REQUESTED.name())
                        .or(ORDER_STATE.eq(ErrandOrderState.CANCELLED.name())
                                .and(COVERED_BY_SOURCE.eq((byte) 0)).and(SELLER_PAYOUT_ADVANCE.eq((byte) 0))
                                .and(PAID_MINOR.gt(REFUNDED_MINOR))))
                .orderBy(ID.desc()).limit(1)
                .fetch(this::map).stream().findFirst();
    }

    // ---------------------------------------------------------------- 内部

    private CursorPage<ErrandOrder> scan(Condition predicate, String cursor, int limit) {
        return scan(predicate, cursor, limit, ORDERS);
    }

    private CursorPage<ErrandOrder> scan(Condition predicate, String cursor, int limit, Table<?> orders) {
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<ErrandOrder> fetched = dsl.select(COLUMNS)
                .from(orders)
                .leftJoin(COMPLETIONS).on(field(name("errand_completion_fact", "order_id"), byte[].class)
                        .eq(ID))
                .where(condition)
                .orderBy(ID)
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, order -> order.orderId().value());
    }

    private Optional<ErrandOrder> fetchOne(Condition condition) {
        return dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(COMPLETIONS).on(field(name("errand_completion_fact", "order_id"), byte[].class)
                        .eq(ID))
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
                row.get(ITEM_TYPE),
                row.get(ITEM_DESCRIPTION),
                row.get(ITEM_VALUE_MINOR),
                new ErrandOrder.Funds(
                        money(row, FEE_MINOR, CURRENCY, orderId),
                        money(row, PAID_MINOR, CURRENCY, orderId),
                        money(row, REFUNDED_MINOR, CURRENCY, orderId),
                        minor(row, RIDER_INCOME_MINOR, CURRENCY, orderId),
                        minor(row, RIDER_DEBIT_MINOR, CURRENCY, orderId),
                        id(row.get(PAYER_ACCOUNT)),
                        id(row.get(HOLDING_ACCOUNT)),
                        Byte.valueOf((byte) 1).equals(row.get(COVERED_BY_SOURCE))),
                new ErrandOrder.Status(
                        ErrandOrderState.valueOf(requireColumn(row.get(ORDER_STATE), "order_state", "跑腿订单",
                                orderId)),
                        PaymentState.valueOf(requireColumn(row.get(PAYMENT_STATE), "payment_state", "跑腿订单",
                                orderId)),
                        SettlementState.valueOf(requireColumn(row.get(SETTLEMENT_STATE), "settlement_state",
                                "跑腿订单", orderId))),
                fulfillment(row, orderId),
                new ErrandOrder.Timeline(
                        requireInstant(row.get(CREATED_AT), "created_at", "跑腿订单", orderId),
                        instant(row.get(PAID_AT)),
                        instant(row.get(ACCEPTED_AT)),
                        instant(row.get(PICKED_UP_AT)),
                        instant(row.get(DELIVERED_AT)),
                        instant(row.get(COMPLETED_AT)),
                        instant(row.get(CANCELLED_AT))),
                requireColumn(row.get(VERSION), "version", "跑腿订单", orderId),
                id(row.get(PENDING_REFUND_TICKET)),
                source(row, orderId),
                Byte.valueOf((byte) 1).equals(row.get(SELLER_PAYOUT_ADVANCE)));
    }

    /** V154/V199 来源事实：kind 为 NULL = 直接发单（历史行同形）；历史 revision 不可重建时保持 NULL。 */
    private ErrandOrder.ErrandSource source(Record row, PublicId orderId) {
        String kind = row.get(SOURCE_KIND);
        if (kind == null || kind.isBlank()) {
            if (row.get(SOURCE_ORDER_ID) != null || row.get(SOURCE_COUNTERPARTY_ID) != null
                    || row.get(SOURCE_PRICING_REVISION) != null) {
                throw new IllegalStateException("errand_order 来源事实与 source_pricing_revision 不一致: " + orderId);
            }
            return null;
        }
        return new ErrandOrder.ErrandSource(kind,
                requireColumn(id(row.get(SOURCE_ORDER_ID)), "source_order_id", "跑腿订单", orderId),
                requireColumn(id(row.get(SOURCE_COUNTERPARTY_ID)), "source_counterparty_id", "跑腿订单", orderId),
                row.get(SOURCE_PRICING_REVISION));
    }

    /** V4 履约事实束：策略快照 + 完成事实（权威行）+ 争议镜像 + 门槛事实。 */
    private ErrandOrder.Fulfillment fulfillment(Record row, PublicId orderId) {
        ErrandFulfillmentPolicy policy = new ErrandFulfillmentPolicy(
                requireColumn(row.get(POLICY_VERSION), "policy_version", "跑腿订单", orderId),
                new ErrandEvidencePolicy(
                        ErrandEvidenceRequirement.valueOf(requireColumn(row.get(PICKUP_REQ),
                                "pickup_evidence_req", "跑腿订单", orderId)),
                        requireColumn(row.get(PICKUP_MIN), "pickup_evidence_min", "跑腿订单", orderId),
                        requireColumn(row.get(PICKUP_MAX), "pickup_evidence_max", "跑腿订单", orderId)),
                new ErrandEvidencePolicy(
                        ErrandEvidenceRequirement.valueOf(requireColumn(row.get(DELIVERY_REQ),
                                "delivery_evidence_req", "跑腿订单", orderId)),
                        requireColumn(row.get(DELIVERY_MIN), "delivery_evidence_min", "跑腿订单", orderId),
                        requireColumn(row.get(DELIVERY_MAX), "delivery_evidence_max", "跑腿订单", orderId)),
                requireColumn(row.get(PHONE_MINUTES), "phone_visible_minutes", "跑腿订单", orderId),
                requireColumn(row.get(AUTO_HOURS), "auto_complete_hours", "跑腿订单", orderId),
                requireColumn(row.get(RECEIPT_MAX), "receipt_code_max_attempts", "跑腿订单", orderId),
                requireColumn(row.get(EVIDENCE_RETENTION), "evidence_retention_days", "跑腿订单", orderId),
                requireColumn(row.get(POST_SALE_DAYS), "post_sale_window_days", "跑腿订单", orderId),
                Boolean.TRUE.equals(row.get(RISK_EXEMPT)),
                requireColumn(row.get(ACCEPT_WINDOW), "accept_window_minutes", "跑腿订单", orderId),
                requireColumn(row.get(PICKUP_WINDOW), "pickup_window_minutes", "跑腿订单", orderId),
                requireColumn(row.get(DELIVERY_WINDOW), "delivery_window_minutes", "跑腿订单", orderId),
                requireColumn(row.get(COMMISSION_BPS), "platform_commission_bps", "跑腿订单", orderId),
                requireColumn(row.get(RIDER_DEFAULT_BPS), "rider_default_bps", "跑腿订单", orderId));
        ErrandOrder.CompletionFact completion = row.get(FACT_METHOD) == null ? null
                : new ErrandOrder.CompletionFact(
                        ErrandCompletionMethod.valueOf(row.get(FACT_METHOD)),
                        requireColumn(id(row.get(FACT_OPERATOR)), "completion.operator_id", "跑腿订单", orderId),
                        requireColumn(row.get(FACT_OPERATOR_KIND), "completion.operator_kind", "跑腿订单", orderId),
                        requireInstant(row.get(FACT_AT), "completion.completed_at", "跑腿订单", orderId),
                        requireColumn(row.get(FACT_ORDER_VERSION), "completion.order_version", "跑腿订单", orderId),
                        row.get(FACT_SUMMARY),
                        row.get(FACT_JOB_ID),
                        Boolean.TRUE.equals(row.get(FACT_BACKFILLED)));
        ErrandOrder.Dispute dispute = row.get(DISPUTE_STATUS) == null
                || ErrandDisputeStatus.NONE.name().equals(row.get(DISPUTE_STATUS))
                ? ErrandOrder.Dispute.none()
                : new ErrandOrder.Dispute(
                        ErrandDisputeStatus.valueOf(row.get(DISPUTE_STATUS)),
                        row.get(DISPUTE_CATEGORY),
                        null,
                        id(row.get(DISPUTE_OPENED_BY)),
                        instant(row.get(DISPUTE_OPENED_AT)),
                        instant(row.get(DISPUTE_RESOLVED_AT)),
                        null);
        return new ErrandOrder.Fulfillment(
                policy,
                completion,
                dispute,
                instant(row.get(AUTO_DEADLINE)),
                row.get(BLOCK_REASON) == null ? ErrandAutoCompletionBlockReason.NONE
                        : ErrandAutoCompletionBlockReason.valueOf(row.get(BLOCK_REASON)),
                row.get(RISK_LEVEL) == null ? ErrandRiskLevel.LOW : ErrandRiskLevel.valueOf(row.get(RISK_LEVEL)),
                row.get(CLOSE_KIND) == null ? null : ErrandCloseKind.valueOf(row.get(CLOSE_KIND)));
    }

    private static String disputeKindOf(ErrandOrder order) {
        if (order.dispute().status() == ErrandDisputeStatus.NONE) {
            return null;
        }
        return order.orderState() == ErrandOrderState.POST_COMPLETION_DISPUTE ? "POST_SALE"
                : "AWAITING_CONFIRMATION";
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
                order.deliveredAt(), order.completedAt(), order.cancelledAt(), order.dispute().openedAt(),
                order.autoCompleteDeadlineAt()}) {
            if (candidate != null && candidate.isAfter(latest)) {
                latest = candidate;
            }
        }
        return latest;
    }

    @Override
    public Optional<UrgeFacts> findUrgeFacts(long tenantId, PublicId orderId) {
        return Optional.ofNullable(dsl.select(PUBLISHER_ID, RIDER_ID, ORDER_STATE, URGE_COUNT, LAST_URGE_AT)
                .from(ORDERS)
                .where(ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .limit(1)
                .fetchOne())
                .map(row -> {
                    PublicId publisher = requireColumn(id(row.get(PUBLISHER_ID)),
                            "publisher_id", "跑腿订单", null);
                    PublicId rider = id(row.get(RIDER_ID));
                    Integer urgeCount = requireColumn(row.get(URGE_COUNT), "urge_count", "跑腿订单", publisher);
                    Instant lastUrgeAt = instant(row.get(LAST_URGE_AT));
                    String state = requireColumn(row.get(ORDER_STATE), "order_state", "跑腿订单", publisher);
                    return new UrgeFacts(orderId, tenantId, publisher, rider, state, urgeCount, lastUrgeAt);
                });
    }

    @Override
    public boolean casUrge(long tenantId, PublicId orderId, List<String> fulfillmentStates,
                           Instant now, java.time.Duration cooldown) {
        Instant cooldownDeadline = now.minus(cooldown);
        return dsl.update(ORDERS)
                .set(URGE_COUNT, URGE_COUNT.add(1))
                .set(LAST_URGE_AT, utc(now))
                .where(ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(ORDER_STATE.in(fulfillmentStates))
                .and(LAST_URGE_AT.isNull().or(LAST_URGE_AT.le(utc(cooldownDeadline))))
                .execute() > 0;
    }

    @Override
    public EarningsBucket riderEarningsSince(long tenantId, PublicId riderId, Instant from) {
        // SUM(bigint) 在 MySQL 回 DECIMAL，按 Number 取避免类型踩坑；空集 coalesce 0
        org.jooq.Field<?> settledIncome = org.jooq.impl.DSL.coalesce(
                org.jooq.impl.DSL.sum(org.jooq.impl.DSL.when(SETTLEMENT_STATE.eq("SETTLED"), RIDER_INCOME_MINOR)
                        .otherwise(0L)), org.jooq.impl.DSL.val(0L)).as("income");
        org.jooq.Record row = dsl.select(org.jooq.impl.DSL.count().as("cnt"), settledIncome)
                .from(ORDERS)
                .where(TENANT_ID.eq(tenantId))
                .and(RIDER_ID.eq(UuidBytes.toBytes(riderId.uuid())))
                .and(ORDER_STATE.like("COMPLETED%").or(ORDER_STATE.eq("POST_COMPLETION_DISPUTE")))
                .and(COMPLETED_AT.ge(utc(from)))
                .fetchOne();
        if (row == null) {
            return EarningsBucket.empty();
        }
        Number count = row.get(0, Number.class);
        Number sum = row.get(1, Number.class);
        if (count == null || count.longValue() == 0) {
            return EarningsBucket.empty();
        }
        return new EarningsBucket(count.longValue(), sum == null ? 0L : sum.longValue());
    }
}
