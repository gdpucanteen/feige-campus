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
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.TradeShippingState;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code secondhand_order} 的 jOOQ 仓储：五轴状态机唯一的落库通道。
 *
 * <p><b>CAS 是硬要求（附录 B 6.3）</b>：{@link #compareAndSet} 把调用方读到的
 * {@code expectedState + expectVersion} 原样拼进
 * {@code WHERE id = ? AND order_state = ? AND version = ?}，影响行数为 0 返回 false，
 * 由应用层翻译成 {@code OPTIMISTIC_LOCK_CONFLICT}——绝不退化成读—改—写，
 * 因此"发货后直接退款""重复放款"在并发下也进不了库。审计与 Outbox 由应用层在同一事务内
 * 产出；本类只保证状态行、仲裁案密文行要么一起成功，要么都不发生。
 *
 * <p>仲裁案是聚合内的值列表：随 CAS 整列重写 {@code secondhand_order_arbitration} 密文
 * （AAD 绑定订单号），读路径 LEFT JOIN 一次取回。V1 的 {@code arbitration_case} 独立流程表
 * 与聚合的状态/裁决枚举不对应，本仓储不写它。
 */
public final class JooqSecondhandOrderRepository implements SecondhandOrderRepository {

    private static final Table<?> ORDERS = table(name("secondhand_order"));
    private static final Table<?> ARBITRATIONS = table(name("secondhand_order_arbitration"));
    private static final Table<?> EVIDENCE_MEDIA = table(name("secondhand_arbitration_evidence_media"));
    private static final Table<?> BUYER_LOCKS = table(name("secondhand_buyer_reservation_lock"));
    private static final Field<Long> LOCK_TENANT = field(name("secondhand_buyer_reservation_lock", "tenant_id"), Long.class);
    private static final Field<byte[]> LOCK_BUYER = field(name("secondhand_buyer_reservation_lock", "buyer_id"), byte[].class);
    private static final int ORDER_NO_WIDTH = 64;
    private static final int TITLE_WIDTH = 200;

    private static final Field<byte[]> ID = field(name("secondhand_order", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("secondhand_order", "tenant_id"), Long.class);
    private static final Field<String> ORDER_NO = field(name("secondhand_order", "order_no"), String.class);
    private static final Field<byte[]> LISTING_ID = field(name("secondhand_order", "listing_id"), byte[].class);
    private static final Field<byte[]> SELLER_ID = field(name("secondhand_order", "seller_id"), byte[].class);
    private static final Field<byte[]> BUYER_ID = field(name("secondhand_order", "buyer_id"), byte[].class);
    private static final Field<String> ITEM_TITLE = field(name("secondhand_order", "item_title"), String.class);
    private static final Field<Long> AMOUNT_MINOR = field(name("secondhand_order", "amount_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("secondhand_order", "currency"), String.class);
    private static final Field<Long> PAID_MINOR = field(name("secondhand_order", "paid_minor"), Long.class);
    private static final Field<Long> REFUNDED_MINOR = field(name("secondhand_order", "refunded_minor"), Long.class);
    private static final Field<byte[]> PAYER_ACCOUNT =
            field(name("secondhand_order", "payer_account_id"), byte[].class);
    private static final Field<byte[]> HOLDING_ACCOUNT =
            field(name("secondhand_order", "holding_account_id"), byte[].class);
    private static final Field<String> ORDER_STATE = field(name("secondhand_order", "order_state"), String.class);
    private static final Field<String> PAYMENT_STATE =
            field(name("secondhand_order", "payment_state"), String.class);
    private static final Field<String> SHIPPING_STATE =
            field(name("secondhand_order", "shipping_state"), String.class);
    private static final Field<String> ESCROW_STATE = field(name("secondhand_order", "escrow_state"), String.class);
    private static final Field<String> SETTLEMENT_STATE =
            field(name("secondhand_order", "settlement_state"), String.class);
    private static final Field<java.time.LocalDateTime> PAID_AT =
            field(name("secondhand_order", "paid_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> SHIPPED_AT =
            field(name("secondhand_order", "shipped_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> RECEIVED_AT =
            field(name("secondhand_order", "received_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> COMPLETED_AT =
            field(name("secondhand_order", "completed_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> CANCELLED_AT =
            field(name("secondhand_order", "cancelled_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> CLOSED_AT =
            field(name("secondhand_order", "closed_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("secondhand_order", "created_at"), java.time.LocalDateTime.class);
    private static final Field<byte[]> PENDING_REFUND_TICKET =
            field(name("secondhand_order", "pending_refund_ticket"), byte[].class);
    /** V89：买家申请退款时主张的金额（分值）；NULL=当前没有待审批的买家退款申请。币种与订单一致。 */
    private static final Field<Long> PENDING_REFUND_AMOUNT =
            field(name("secondhand_order", "pending_refund_amount_minor"), Long.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("secondhand_order", "updated_at"), java.time.LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("secondhand_order", "version"), Long.class);

    private static final Field<byte[]> DOC_ORDER_ID =
            field(name("secondhand_order_arbitration", "order_id"), byte[].class);
    private static final Field<Long> DOC_TENANT_ID =
            field(name("secondhand_order_arbitration", "tenant_id"), Long.class);
    private static final Field<byte[]> DOC_CIPHERTEXT =
            field(name("secondhand_order_arbitration", "arbitrations_ciphertext"), byte[].class);
    private static final Field<Boolean> DOC_HAS_OPEN_CASE =
            field(name("secondhand_order_arbitration", "has_open_case"), Boolean.class);
    private static final Field<Boolean> DOC_HAS_UNEXECUTED_CASE =
            field(name("secondhand_order_arbitration", "has_unexecuted_case"), Boolean.class);
    private static final Field<byte[]> DOC_PROJECTION_HASH =
            field(name("secondhand_order_arbitration", "open_case_document_sha256"), byte[].class);
    private static final Field<java.time.LocalDateTime> DOC_UPDATED_AT =
            field(name("secondhand_order_arbitration", "updated_at"), java.time.LocalDateTime.class);
    /** join 后按别名读仲裁密文，避免与订单列混淆。 */
    private static final Field<byte[]> ARBITRATIONS_CIPHERTEXT =
            field(name("arbitrations_ciphertext"), byte[].class);
    /** V70：买家自取地点快照（下单时随单冻结；历史行为 NULL）。 */
    private static final Field<String> PICKUP_ADDRESS = field(name("secondhand_order", "pickup_address"), String.class);
    /** V73：交付方式与运单号（发货 CAS 时冻结；无运单交付 tracking_no 为 NULL，历史行为 NULL）。 */
    private static final Field<String> CARRIER_CODE = field(name("secondhand_order", "carrier_code"), String.class);
    private static final Field<String> TRACKING_NO = field(name("secondhand_order", "tracking_no"), String.class);
    /** V80：交接留言快照（下单 remark / 发货 ship_note），选填，未填为 NULL。 */
    private static final Field<String> REMARK = field(name("secondhand_order", "remark"), String.class);
    private static final Field<String> SHIP_NOTE = field(name("secondhand_order", "ship_note"), String.class);
    /** V127：卖家否决退款申请的留痕（理由随单回显给买家；新申请会清空）。 */
    private static final Field<java.time.LocalDateTime> REFUND_REJECTED_AT =
            field(name("secondhand_order", "refund_rejected_at"), java.time.LocalDateTime.class);
    private static final Field<String> REFUND_REJECT_REASON =
            field(name("secondhand_order", "refund_reject_reason"), String.class);
    /** V1 持久字段：让财务报表能把零元赠送单与普通订单分开统计。 */
    private static final Field<Boolean> FREE_GIFT = field(name("secondhand_order", "free_gift"), Boolean.class);
    private static final Field<java.time.LocalDateTime> GIFT_CLAIM_DEADLINE_AT =
            field(name("secondhand_order", "gift_claim_deadline_at"), java.time.LocalDateTime.class);

    /** 显式类型化投影：星号读回来的 DATETIME(6) 会是 Timestamp，类型化字段直接 ClassCastException。 */
    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ORDER_NO, LISTING_ID, SELLER_ID, BUYER_ID, ITEM_TITLE,
            AMOUNT_MINOR, CURRENCY, PAID_MINOR, REFUNDED_MINOR, PAYER_ACCOUNT, HOLDING_ACCOUNT,
            ORDER_STATE, PAYMENT_STATE, SHIPPING_STATE, ESCROW_STATE, SETTLEMENT_STATE,
            PAID_AT, SHIPPED_AT, RECEIVED_AT, COMPLETED_AT, CANCELLED_AT, CLOSED_AT, PENDING_REFUND_TICKET,
            PENDING_REFUND_AMOUNT,
            CREATED_AT, UPDATED_AT, VERSION, DOC_CIPHERTEXT.as(ARBITRATIONS_CIPHERTEXT), PICKUP_ADDRESS,
            REMARK, CARRIER_CODE, TRACKING_NO, SHIP_NOTE, REFUND_REJECTED_AT, REFUND_REJECT_REASON,
            FREE_GIFT, GIFT_CLAIM_DEADLINE_AT};

    /**
     * 包内可见：仲裁队列读端口必须用这份带类型的列清单，不能用 {@code DSL.asterisk()}。
     * 星号查询里 jOOQ 拿不到列类型，{@code row.get(CREATED_AT)} 会按字段类型强转，驱动给的
     * {@code java.sql.Timestamp} 直接抛 ClassCastException（2026-11-28 线上复现的 500）。
     */
    static Field<?>[] orderColumns() {
        return COLUMNS.clone();
    }

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqSecondhandOrderRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    /** 档案统计（V45）：买家/卖家两视角各两条计数，无行内容出仓；完成 = 主流程 COMPLETED。 */
    @Override
    public OrderStats orderStatsFor(long tenantId, PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        byte[] userKey = UuidBytes.toBytes(userId.uuid());
        return new OrderStats(
                countOrders(TENANT_ID.eq(tenantId).and(BUYER_ID.eq(userKey))),
                countOrders(TENANT_ID.eq(tenantId).and(BUYER_ID.eq(userKey))
                        .and(ORDER_STATE.eq(TradeOrderState.COMPLETED.name()))),
                countOrders(TENANT_ID.eq(tenantId).and(SELLER_ID.eq(userKey))),
                countOrders(TENANT_ID.eq(tenantId).and(SELLER_ID.eq(userKey))
                        .and(ORDER_STATE.eq(TradeOrderState.COMPLETED.name()))));
    }

    private long countOrders(org.jooq.Condition condition) {
        Long count = dsl.selectCount().from(ORDERS).where(condition).fetchOne(0, Long.class);
        return count == null ? 0L : count;
    }

    @Override
    public boolean existsByListingAndParty(long tenantId, PublicId listingId, PublicId partyId) {
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(partyId, "partyId");
        byte[] listingKey = UuidBytes.toBytes(listingId.uuid());
        byte[] partyKey = UuidBytes.toBytes(partyId.uuid());
        return dsl.fetchExists(dsl.selectOne()
                .from(ORDERS)
                .where(TENANT_ID.eq(tenantId))
                .and(LISTING_ID.eq(listingKey))
                .and(SELLER_ID.eq(partyKey).or(BUYER_ID.eq(partyKey))));
    }

    @Override
    public boolean hasPendingOrderForListing(long tenantId, PublicId listingId) {
        var actualHash = field("unhex(sha2({0},256))", byte[].class, DOC_CIPHERTEXT);
        Condition unresolvedCase = DOC_ORDER_ID.isNotNull().and(DOC_HAS_OPEN_CASE.isTrue()
                .or(DOC_HAS_OPEN_CASE.isNull()).or(DOC_HAS_UNEXECUTED_CASE.isTrue())
                .or(DOC_HAS_UNEXECUTED_CASE.isNull()).or(DOC_PROJECTION_HASH.isNull())
                .or(DOC_PROJECTION_HASH.ne(actualHash)));
        Condition pending = ORDER_STATE.in(TradeOrderState.CREATED.name(), TradeOrderState.RESERVED.name(),
                TradeOrderState.PAID.name(), TradeOrderState.SHIPPED.name())
                .or(PAYMENT_STATE.eq(PaymentState.REFUND_REQUESTED.name())).or(unresolvedCase);
        return dsl.fetchExists(dsl.selectOne().from(ORDERS)
                .leftJoin(ARBITRATIONS).on(DOC_ORDER_ID.eq(ID).and(DOC_TENANT_ID.eq(TENANT_ID)))
                .where(TENANT_ID.eq(tenantId))
                .and(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(pending));
    }

    @Override
    public Optional<SecondhandOrder> findById(PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return fetchOne(ID.eq(UuidBytes.toBytes(orderId.uuid())));
    }

    /**
     * 主键与租户在同一条 SQL 中收口，仲裁密文随命中的订单行一起读取并解密。
     * 跨校与不存在都返回空，不先全局读取，也不泄露资源存在性。
     */
    @Override
    public Optional<SecondhandOrder> findByIdInTenant(PublicId orderId, long tenantId) {
        Objects.requireNonNull(orderId, "orderId");
        return fetchOne(ID.eq(UuidBytes.toBytes(orderId.uuid())).and(TENANT_ID.eq(tenantId)));
    }

    /** Lock the source aggregate before a dependent errand is placed or a full-refund receipt invalidates it. */
    @Override
    public Optional<SecondhandOrder> findByIdInTenantForUpdate(PublicId orderId, long tenantId) {
        Objects.requireNonNull(orderId, "orderId");
        return dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(ARBITRATIONS).on(DOC_ORDER_ID.eq(ID).and(DOC_TENANT_ID.eq(TENANT_ID)))
                .where(ID.eq(UuidBytes.toBytes(orderId.uuid())).and(TENANT_ID.eq(tenantId)))
                .limit(1)
                .forUpdate()
                .fetch(this::mapRow)
                .stream()
                .findFirst();
    }

    /**
     * 当事人视角的订单翻页。租户谓词与当事人谓词同时进 WHERE——少一个就是
     * "任一订单号跨校可读"或"翻不出我的单"，两者都是越权面而不是便利性问题。
     */
    /** 历史口径：无状态过滤。 */
    @Override
    public CursorPage<SecondhandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId,
                                                       String cursor, int pageSize) {
        return findPageByParty(role, tenantId, partyId, cursor, pageSize, null);
    }

    /**
     * 带派生状态过滤：每个 {@link ListState} 对应一条确定的多轴谓词，与交付层
     * {@code stateOf} 的"五轴 → 展示派生值"映射严格互逆——过滤结果再读出来必须仍落在
     * 同一派生档里，否则 Tab 之间会出现重复/漏单。
     */
    @Override
    public CursorPage<SecondhandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId,
                                                       String cursor, int pageSize, ListState state) {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(partyId, "partyId");
        Field<byte[]> party = role == PartyRole.BUYER ? BUYER_ID : SELLER_ID;
        Condition predicate = TENANT_ID.eq(tenantId).and(party.eq(UuidBytes.toBytes(partyId.uuid())));
        if (state != null) {
            predicate = predicate.and(statePredicate(state));
        }
        return scan(predicate, cursor, pageSize);
    }

    /** 派生状态 → 轴列谓词（与 {@code stateOf} 派生映射互逆）。 */
    private static Condition statePredicate(ListState state) {
        // stateOf 先看付款轴：退款在途/已退完会压过主流程状态。因此所有主流程档
        // 都必须排除这两格，否则同一单会同时出现在"已关闭/已发货"和"退款中"两个 Tab。
        Condition notRefundAxis = PAYMENT_STATE.notIn(PaymentState.REFUND_REQUESTED.name(),
                PaymentState.REFUNDED_FULL.name());
        return switch (state) {
            case CREATED -> ORDER_STATE.eq(TradeOrderState.CREATED.name());
            case AWAITING_PAYMENT -> ORDER_STATE.eq(TradeOrderState.RESERVED.name());
            case PAID -> ORDER_STATE.eq(TradeOrderState.PAID.name()).and(notRefundAxis);
            case SHIPPED -> ORDER_STATE.eq(TradeOrderState.SHIPPED.name()).and(notRefundAxis);
            case CONFIRMED -> ORDER_STATE.eq(TradeOrderState.COMPLETED.name())
                    .and(ESCROW_STATE.ne(TradeEscrowState.RELEASED.name())).and(notRefundAxis);
            case COMPLETED -> ORDER_STATE.eq(TradeOrderState.COMPLETED.name())
                    .and(ESCROW_STATE.eq(TradeEscrowState.RELEASED.name())).and(notRefundAxis);
            case REFUND_REQUESTED -> PAYMENT_STATE.eq(PaymentState.REFUND_REQUESTED.name());
            case REFUNDED -> PAYMENT_STATE.eq(PaymentState.REFUNDED_FULL.name());
            case CLOSED -> ORDER_STATE.in(TradeOrderState.CANCELLED.name(), TradeOrderState.CLOSED.name())
                    .and(notRefundAxis);
        };
    }

    @Override
    public boolean insert(SecondhandOrder order) {
        Objects.requireNonNull(order, "order");
        requireFreshVersion(order.version(), "二手订单", order.orderId());
        requireWidth(order.orderNo(), ORDER_NO_WIDTH, "order_no", "二手订单");
        requireWidth(order.itemTitle(), TITLE_WIDTH, "item_title", "二手订单");
        try {
            dsl.insertInto(ORDERS)
                    .set(ID, UuidBytes.toBytes(order.orderId().uuid()))
                    .set(TENANT_ID, order.tenantId())
                    .set(ORDER_NO, order.orderNo())
                    .set(LISTING_ID, UuidBytes.toBytes(order.listingId().uuid()))
                    .set(SELLER_ID, UuidBytes.toBytes(order.sellerId().uuid()))
                    .set(BUYER_ID, UuidBytes.toBytes(order.buyerId().uuid()))
                    .set(ITEM_TITLE, order.itemTitle())
                    .set(AMOUNT_MINOR, order.price().minor())
                    .set(CURRENCY, order.price().currency())
                    .set(PAID_MINOR, order.paidAmount().minor())
                    .set(REFUNDED_MINOR, order.refundedAmount().minor())
                    .set(PAYER_ACCOUNT, bytes(order.payerAccountId()))
                    .set(HOLDING_ACCOUNT, bytes(order.holdingAccountId()))
                    .set(ORDER_STATE, order.orderState().name())
                    .set(PAYMENT_STATE, order.paymentState().name())
                    .set(SHIPPING_STATE, order.shippingState().name())
                    .set(ESCROW_STATE, order.escrowState().name())
                    .set(SETTLEMENT_STATE, order.settlementState().name())
                    .set(PAID_AT, utc(order.paidAt()))
                    .set(SHIPPED_AT, utc(order.shippedAt()))
                    .set(RECEIVED_AT, utc(order.receivedAt()))
                    .set(COMPLETED_AT, utc(order.completedAt()))
                    .set(CANCELLED_AT, utc(order.cancelledAt()))
                    .set(CLOSED_AT, utc(order.closedAt()))
                    .set(PENDING_REFUND_TICKET, bytes(order.pendingRefundTicket()))
                    .set(PENDING_REFUND_AMOUNT, order.pendingRefundAmount() == null ? null
                            : order.pendingRefundAmount().minor())
                    .set(PICKUP_ADDRESS, order.pickupAddress())
                    .set(REMARK, order.remark())
                    .set(CARRIER_CODE, order.carrierCode())
                    .set(TRACKING_NO, order.trackingNo())
                    .set(SHIP_NOTE, order.shipNote())
                    .set(REFUND_REJECTED_AT, utc(order.refundRejectedAt()))
                    .set(REFUND_REJECT_REASON, order.refundRejectReason())
                    .set(CREATED_AT, utc(order.createdAt()))
                    .set(UPDATED_AT, utc(order.createdAt()))
                    .set(VERSION, order.version())
                    .set(FREE_GIFT, order.freeGift())
                    .set(GIFT_CLAIM_DEADLINE_AT, utc(order.giftClaimDeadlineAt()))
                    .execute();
        } catch (RuntimeException ex) {
            // 正常 INSERT（错误照抛）+ 只按数据库判定的唯一键冲突分类：INSERT IGNORE 会把
            // 非空违规、列宽溢出这些真 bug 一并降级成"0 行 = 已存在"。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public boolean compareAndSet(SecondhandOrder next, TradeOrderState expectedState, long expectVersion) {
        Objects.requireNonNull(next, "next");
        requireNextVersion(next.version(), expectVersion + 1, "二手订单", next.orderId());
        int affected = dsl.update(ORDERS)
                .set(AMOUNT_MINOR, next.price().minor())
                .set(PAID_MINOR, next.paidAmount().minor())
                .set(REFUNDED_MINOR, next.refundedAmount().minor())
                .set(PAYER_ACCOUNT, bytes(next.payerAccountId()))
                .set(HOLDING_ACCOUNT, bytes(next.holdingAccountId()))
                .set(ORDER_STATE, next.orderState().name())
                .set(PAYMENT_STATE, next.paymentState().name())
                .set(SHIPPING_STATE, next.shippingState().name())
                .set(ESCROW_STATE, next.escrowState().name())
                .set(SETTLEMENT_STATE, next.settlementState().name())
                .set(PAID_AT, utc(next.paidAt()))
                .set(SHIPPED_AT, utc(next.shippedAt()))
                .set(RECEIVED_AT, utc(next.receivedAt()))
                .set(COMPLETED_AT, utc(next.completedAt()))
                .set(CANCELLED_AT, utc(next.cancelledAt()))
                .set(CLOSED_AT, utc(next.closedAt()))
                .set(PENDING_REFUND_TICKET, bytes(next.pendingRefundTicket()))
                .set(PENDING_REFUND_AMOUNT, next.pendingRefundAmount() == null ? null
                        : next.pendingRefundAmount().minor())
                .set(PICKUP_ADDRESS, next.pickupAddress())
                .set(REMARK, next.remark())
                .set(CARRIER_CODE, next.carrierCode())
                .set(TRACKING_NO, next.trackingNo())
                .set(SHIP_NOTE, next.shipNote())
                .set(REFUND_REJECTED_AT, utc(next.refundRejectedAt()))
                .set(REFUND_REJECT_REASON, next.refundRejectReason())
                .set(UPDATED_AT, utc(latestFact(next)))
                .set(VERSION, expectVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.orderId().uuid())))
                .and(ORDER_STATE.eq(expectedState.name()))
                .and(VERSION.eq(expectVersion))
                .execute();
        if (affected == 0) {
            return false;
        }
        // 仲裁案随同一事务落库：CAS 成功而密文行缺失/陈旧都会让重载后的聚合丢事实。
        byte[] arbitrationsDoc = cipher.encrypt(
                ArbitrationDocCodec.toJson(next.arbitrations(), next.orderId()), aad(next.orderId()));
        java.time.LocalDateTime updatedAt = utc(latestFact(next));
        var evidenceIndexed = field(name("evidence_media_index_complete"), Boolean.class);
        var hash = field("unhex(sha2({0},256))", byte[].class, org.jooq.impl.DSL.val(arbitrationsDoc));
        boolean open = next.arbitrations().stream().anyMatch(c -> c.state().open());
        boolean unexecuted = next.hasUnexecutedArbitration();
        boolean allEvidenceIndexed = next.arbitrations().stream()
                .flatMap(arbitration -> arbitration.evidences().stream())
                .allMatch(evidence -> PublicId.isValid(evidence.fileReference()));
        dsl.insertInto(ARBITRATIONS)
                .set(DOC_ORDER_ID, UuidBytes.toBytes(next.orderId().uuid()))
                .set(DOC_TENANT_ID, next.tenantId())
                .set(DOC_CIPHERTEXT, arbitrationsDoc)
                .set(DOC_HAS_OPEN_CASE, open)
                .set(DOC_HAS_UNEXECUTED_CASE, unexecuted)
                .set(evidenceIndexed, allEvidenceIndexed)
                .set(DOC_PROJECTION_HASH, hash)
                .set(DOC_UPDATED_AT, updatedAt)
                .onDuplicateKeyUpdate()
                .set(DOC_CIPHERTEXT, arbitrationsDoc)
                .set(DOC_HAS_OPEN_CASE, open)
                .set(DOC_HAS_UNEXECUTED_CASE, unexecuted)
                .set(evidenceIndexed, allEvidenceIndexed)
                .set(DOC_PROJECTION_HASH, hash)
                .set(DOC_UPDATED_AT, updatedAt)
                .execute();
        for (ArbitrationCase arbitration : next.arbitrations()) {
            for (ArbitrationCase.Evidence evidence : arbitration.evidences()) {
                PublicId mediaId;
                try {
                    mediaId = PublicId.parse(evidence.fileReference());
                } catch (IllegalArgumentException legacyPath) {
                    // Historical controlled paths remain encrypted in the document pending backfill.
                    continue;
                }
                dsl.insertInto(EVIDENCE_MEDIA)
                        .set(field(name("tenant_id"), Long.class), next.tenantId())
                        .set(field(name("order_id"), byte[].class), bytes(next.orderId()))
                        .set(field(name("evidence_id"), byte[].class), bytes(evidence.evidenceId()))
                        .set(field(name("media_id"), byte[].class), bytes(mediaId))
                        .set(field(name("created_at"), java.time.LocalDateTime.class), utc(evidence.at()))
                        .onDuplicateKeyIgnore()
                        .execute();
            }
        }
        return true;
    }

    @Override
    public Optional<SecondhandOrder> findByOrderNo(long tenantId, String orderNo) {
        Objects.requireNonNull(orderNo, "orderNo");
        return fetchOne(TENANT_ID.eq(tenantId).and(ORDER_NO.eq(orderNo)));
    }

    @Override
    public CursorPage<SecondhandOrder> findAwaitingPaymentBefore(Instant createdBefore, String cursor, int limit) {
        return scan(ORDER_STATE.in(TradeOrderState.CREATED.name(), TradeOrderState.RESERVED.name())
                .and(FREE_GIFT.isFalse())
                .and(AMOUNT_MINOR.gt(0L))
                .and(CREATED_AT.le(utc(createdBefore))), cursor, limit);
    }

    @Override
    public void lockBuyerReservations(long tenantId, PublicId buyerId) {
        // InnoDB 的重复键 UPDATE 也持排他行锁至事务结束。
        dsl.insertInto(BUYER_LOCKS).set(LOCK_TENANT, tenantId).set(LOCK_BUYER, bytes(buyerId))
                .onDuplicateKeyUpdate().set(LOCK_TENANT, LOCK_TENANT).execute();
    }

    @Override
    public long activeReservationUnits(long tenantId, PublicId buyerId) {
        var reservations = table(name("secondhand_listing_reservation"));
        var reservationTenant = field(name("secondhand_listing_reservation", "tenant_id"), Long.class);
        var reservationListing = field(name("secondhand_listing_reservation", "listing_id"), byte[].class);
        var reservationOrder = field(name("secondhand_listing_reservation", "order_id"), byte[].class);
        var reservationState = field(name("secondhand_listing_reservation", "state"), String.class);
        var quantity = field(name("secondhand_listing_reservation", "quantity"), Integer.class);
        var total = org.jooq.impl.DSL.coalesce(org.jooq.impl.DSL.sum(quantity), java.math.BigDecimal.ZERO);
        var result = dsl.select(total).from(ORDERS).join(reservations)
                .on(reservationListing.eq(LISTING_ID).and(reservationOrder.eq(ID)).and(reservationTenant.eq(TENANT_ID)))
                .where(TENANT_ID.eq(tenantId).and(BUYER_ID.eq(bytes(buyerId))))
                .and(ORDER_STATE.in(TradeOrderState.CREATED.name(), TradeOrderState.RESERVED.name()))
                .and(reservationState.eq("ACTIVE")).fetchSingle(total);
        return Objects.requireNonNull(result, "active reservation unit count").longValueExact();
    }

    @Override
    public boolean hasBuyerCancellationAfter(long tenantId, PublicId buyerId, PublicId listingId, Instant cutoff) {
        return dsl.fetchExists(dsl.selectOne().from(ORDERS)
                .join(table(name("trade_order_move"))).on(
                        field(name("trade_order_move", "aggregate_id"), byte[].class).eq(ID)
                        .and(field(name("trade_order_move", "tenant_id"), Long.class).eq(TENANT_ID)))
                .where(TENANT_ID.eq(tenantId).and(BUYER_ID.eq(bytes(buyerId))).and(LISTING_ID.eq(bytes(listingId))))
                .and(field(name("trade_order_move", "aggregate_type"), String.class).eq("secondhand_order"))
                .and(field(name("trade_order_move", "action"), String.class).eq("secondhand.cancel"))
                .and(field(name("trade_order_move", "operator_id"), byte[].class).eq(BUYER_ID))
                .and(field(name("trade_order_move", "approval_ref"), String.class).isNull())
                .and(field(name("trade_order_move", "order_state_from"), String.class)
                        .in(TradeOrderState.CREATED.name(), TradeOrderState.RESERVED.name()))
                .and(field(name("trade_order_move", "order_state_to"), String.class).eq(TradeOrderState.CANCELLED.name()))
                .and(field(name("trade_order_move", "moved_at"), java.time.LocalDateTime.class).gt(utc(cutoff))));
    }

    @Override
    public CursorPage<FreeGiftClaimCandidate> findDueFreeGiftClaims(Instant now, String cursor, int limit) {
        Objects.requireNonNull(now, "now");
        Condition predicate = ORDER_STATE.in(TradeOrderState.CREATED.name(), TradeOrderState.RESERVED.name())
                .and(FREE_GIFT.isTrue())
                .and(GIFT_CLAIM_DEADLINE_AT.isNotNull())
                .and(GIFT_CLAIM_DEADLINE_AT.le(utc(now)));
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<FreeGiftClaimCandidate> fetched = dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(ARBITRATIONS).on(DOC_ORDER_ID.eq(ID))
                .where(condition)
                .orderBy(ID)
                .limit(limit + 1)
                .fetch(row -> new FreeGiftClaimCandidate(mapRow(row),
                        requireInstant(row.get(GIFT_CLAIM_DEADLINE_AT), "gift_claim_deadline_at", "二手赠送订单",
                                id(row.get(ID)))));
        return pageOf(fetched, limit, candidate -> candidate.order().orderId().value());
    }

    @Override
    public CursorPage<SecondhandOrder> findShippedBefore(Instant shippedBefore, String cursor, int limit) {
        return scan(ORDER_STATE.eq(TradeOrderState.SHIPPED.name())
                .and(SHIPPED_AT.isNotNull())
                .and(SHIPPED_AT.le(utc(shippedBefore))), cursor, limit);
    }

    @Override
    public CursorPage<SecondhandOrder> findPaidNotShippedBefore(Instant paidBefore, String cursor, int limit) {
        return scan(ORDER_STATE.eq(TradeOrderState.PAID.name())
                .and(SHIPPING_STATE.eq(TradeShippingState.NOT_SHIPPED.name()))
                .and(PAID_AT.isNotNull())
                .and(PAID_AT.le(utc(paidBefore))), cursor, limit);
    }

    @Override
    public CursorPage<SecondhandOrder> findAwaitingSettlementBefore(Instant requestedBefore, String cursor,
                                                                    int limit) {
        return scan(SETTLEMENT_STATE.in(SettlementState.SETTLEMENT_REQUESTED.name(),
                        SettlementState.SETTLEMENT_FAILED.name())
                .and(COMPLETED_AT.isNotNull())
                .and(COMPLETED_AT.le(utc(requestedBefore))), cursor, limit);
    }

    @Override
    public CursorPage<SecondhandOrder> findPendingRefundBefore(Instant requestedBefore, String cursor, int limit) {
        return scan(PAYMENT_STATE.eq(PaymentState.REFUND_REQUESTED.name())
                .and(CANCELLED_AT.isNotNull())
                .and(CANCELLED_AT.le(utc(requestedBefore))), cursor, limit);
    }

    @Override
    public CursorPage<SecondhandOrder> findConfirmedAwaitingReleaseBefore(Instant receivedBefore, String cursor,
                                                                          int limit) {
        return scan(ORDER_STATE.eq(TradeOrderState.COMPLETED.name())
                .and(ESCROW_STATE.eq(TradeEscrowState.RELEASE_READY.name()))
                .and(SETTLEMENT_STATE.eq(SettlementState.NOT_SETTLED.name()))
                .and(RECEIVED_AT.isNotNull())
                .and(RECEIVED_AT.le(utc(receivedBefore))), cursor, limit);
    }

    // ------------------------------------------------------------------ 内部

    private CursorPage<SecondhandOrder> scan(Condition predicate, String cursor, int limit) {
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<SecondhandOrder> fetched = dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(ARBITRATIONS).on(DOC_ORDER_ID.eq(ID))
                .where(condition)
                .orderBy(ID)
                .limit(limit + 1)
                .fetch(this::mapRow);
        return pageOf(fetched, limit, order -> order.orderId().value());
    }

    @Override
    public CursorPage<SecondhandOrder> findAdminTimelinePage(long tenantId, PublicId buyerId, String cursor,
                                                            int limit) {
        Objects.requireNonNull(buyerId, "buyerId");
        Condition predicate = TENANT_ID.eq(tenantId)
                .and(BUYER_ID.eq(UuidBytes.toBytes(buyerId.uuid())));
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<SecondhandOrder> fetched = dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(ARBITRATIONS).on(DOC_ORDER_ID.eq(ID))
                .where(condition)
                .orderBy(ID.desc())
                .limit(limit + 1)
                .fetch(this::mapRow);
        return pageOf(fetched, limit, order -> order.orderId().value());
    }

    private Optional<SecondhandOrder> fetchOne(Condition condition) {
        return dsl.select(COLUMNS)
                .from(ORDERS)
                .leftJoin(ARBITRATIONS).on(DOC_ORDER_ID.eq(ID).and(DOC_TENANT_ID.eq(TENANT_ID)))
                .where(condition)
                .limit(1)
                .fetch(this::mapRow)
                .stream()
                .findFirst();
    }

    /** 包内可见：仲裁队列读端口复用同一行映射（列顺序漂移时只改这一处）。 */
    SecondhandOrder mapRow(Record row) {
        PublicId orderId = requireColumn(id(row.get(ID)), "id", "二手订单", null);
        List<ArbitrationCase> arbitrations = ArbitrationDocCodec.fromJson(
                decryptArbitrationDoc(row.get(ARBITRATIONS_CIPHERTEXT), orderId), orderId);
        return new SecondhandOrder(
                orderId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "二手订单", orderId),
                requireColumn(row.get(ORDER_NO), "order_no", "二手订单", orderId),
                requireColumn(id(row.get(LISTING_ID)), "listing_id", "二手订单", orderId),
                requireColumn(id(row.get(SELLER_ID)), "seller_id", "二手订单", orderId),
                requireColumn(id(row.get(BUYER_ID)), "buyer_id", "二手订单", orderId),
                requireColumn(row.get(ITEM_TITLE), "item_title", "二手订单", orderId),
                money(row, AMOUNT_MINOR, CURRENCY, orderId),
                money(row, PAID_MINOR, CURRENCY, orderId),
                money(row, REFUNDED_MINOR, CURRENCY, orderId),
                id(row.get(PAYER_ACCOUNT)),
                id(row.get(HOLDING_ACCOUNT)),
                TradeOrderState.valueOf(requireColumn(row.get(ORDER_STATE), "order_state", "二手订单", orderId)),
                PaymentState.valueOf(requireColumn(row.get(PAYMENT_STATE), "payment_state", "二手订单", orderId)),
                TradeShippingState.valueOf(requireColumn(row.get(SHIPPING_STATE), "shipping_state", "二手订单",
                        orderId)),
                TradeEscrowState.valueOf(requireColumn(row.get(ESCROW_STATE), "escrow_state", "二手订单", orderId)),
                SettlementState.valueOf(requireColumn(row.get(SETTLEMENT_STATE), "settlement_state", "二手订单",
                        orderId)),
                requireInstant(row.get(CREATED_AT), "created_at", "二手订单", orderId),
                instant(row.get(PAID_AT)),
                instant(row.get(SHIPPED_AT)),
                instant(row.get(RECEIVED_AT)),
                instant(row.get(COMPLETED_AT)),
                instant(row.get(CANCELLED_AT)),
                instant(row.get(CLOSED_AT)),
                requireColumn(row.get(VERSION), "version", "二手订单", orderId),
                arbitrations,
                id(row.get(PENDING_REFUND_TICKET)),
                optionalMinor(row.get(PENDING_REFUND_AMOUNT), row.get(CURRENCY), orderId),
                row.get(PICKUP_ADDRESS),
                row.get(REMARK),
                row.get(CARRIER_CODE),
                row.get(TRACKING_NO),
                row.get(SHIP_NOTE),
                instant(row.get(REFUND_REJECTED_AT)),
                row.get(REFUND_REJECT_REASON),
                requireColumn(row.get(FREE_GIFT), "free_gift", "二手订单", orderId),
                instant(row.get(GIFT_CLAIM_DEADLINE_AT)));
    }

    private static Money money(Record row, Field<Long> minor, Field<String> currency, PublicId orderId) {
        return Money.ofMinor(requireColumn(row.get(minor), minor.getName(), "二手订单", orderId),
                requireColumn(row.get(currency), currency.getName(), "二手订单", orderId));
    }

    /** 可空金额列（pending_refund_amount_minor）：NULL → null；否则按订单币种构造。 */
    private static Money optionalMinor(Long minor, String currency, PublicId orderId) {
        if (minor == null) {
            return null;
        }
        return Money.ofMinor(minor, requireColumn(currency, "currency", "二手订单", orderId));
    }

    /** 写入侧的 updated_at：聚合没有"最后修改时刻"字段，取时间线上最新的事实时刻。 */
    static Instant latestFact(SecondhandOrder order) {
        Instant latest = order.createdAt();
        for (Instant candidate : new Instant[] {order.paidAt(), order.shippedAt(), order.receivedAt(),
                order.completedAt(), order.cancelledAt(), order.closedAt(), order.refundRejectedAt()}) {
            if (candidate != null && candidate.isAfter(latest)) {
                latest = candidate;
            }
        }
        return latest;
    }

    /**
     * 读回仲裁案密文的<b>解密</b>半区。
     *
     * <p>写侧（{@code compareAndSet}）存的是 {@code cipher.encrypt(toJson(...), aad(orderId))}，
     * 而读侧曾经把这段字节直接交给 JSON 解析器——密文容器首字节是格式版本 0x01，
     * Jackson 报 "Illegal character (CTRL-CHAR, code 1)"，聚合层看到的是 INTERNAL_ERROR。
     * 后果不是"仲裁案读不出"而是<b>整条订单永久读不回来</b>：任何一次状态迁移（发货、退款、
     * 确认收货…）都会写下这行密文，之后详情、列表、当事人翻页、超时扫描全部 500。
     * 单测走 MockConnection（不接数据库、只看 SQL 形状），状态机测试走内存替身，
     * 两侧都不经过"写进真列再读回来"这一步，所以缺陷一直活着。
     * 真库 IT 捕获：{@code SecondhandArbitrationSettlementIT}。
     *
     * <p>列缺失（从未发生过 CAS 写入的历史行）按"无仲裁案"处理而不是抛错：聚合的仲裁列表
     * 本来就由 {@code fileArbitration} 从空列表增长，为一个可选事实让整条订单分页 500
     * 是不成比例的失败（与同目录 {@link JooqSecondhandListingRepository} 的正文解密同一口径）。
     */
    private byte[] decryptArbitrationDoc(byte[] container, PublicId orderId) {
        if (container == null || container.length == 0) {
            return null;
        }
        return cipher.decrypt(container, aad(orderId));
    }

    static String aad(PublicId orderId) {
        return "secondhand-order:" + orderId.value() + ":arbitrations";
    }
}
