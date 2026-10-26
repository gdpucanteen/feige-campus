package com.feige.v2.infrastructure.db.money;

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

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.port.PaymentOrderRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code payment_order} 的 jOOQ 仓储。写入一律条件覆盖：只有库中版本仍等于期望版本时
 * 状态机迁移才生效，并发回调/关单/退款只有一个赢家，其余拿到 {@code OPTIMISTIC_LOCK_CONFLICT}
 * 后按聚合当前状态走重放分支。
 *
 * <p>两处派生列与 V2 契约（{@code CallbackSignatureVerifier.Translation}）钉死：
 * <ul>
 *   <li>{@code out_trade_no} = 本地支付订单号字符串（回调凭它定位原订单）；</li>
 *   <li>{@code idempotency_key} = {@code pay:<orderId>}，由订单号确定性派生，
 *       命令级幂等由 {@code IdempotentCommandRepository} 承担，这里是渠道侧兜底。</li>
 * </ul>
 * {@code business_type}/{@code business_id} 在 V2 资金上下文不承载业务关联（业务经结算命令
 * 与事件回流），保持 NULL 而不是写假值。
 */
public final class JooqPaymentOrderRepository implements PaymentOrderRepository {

    /** V96 担保支付单 live 唯一索引名：1062 明细点名它时映射为稳定 409（不是 500/裸 SQL）。 */
    private static final String ESCROW_LIVE_INDEX = "uk_payment_escrow_live";

    private static final Table<?> ORDER = table(name("payment_order"));

    private static final Field<byte[]> ID = field(name("payment_order", "id"), byte[].class);
    private static final Field<Long> TENANT = field(name("payment_order", "tenant_id"), Long.class);
    private static final Field<byte[]> PAYER = field(name("payment_order", "payer_id"), byte[].class);
    private static final Field<Long> AMOUNT_MINOR = field(name("payment_order", "amount_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("payment_order", "currency"), String.class);
    private static final Field<String> STATE = field(name("payment_order", "state"), String.class);
    private static final Field<String> CHANNEL = field(name("payment_order", "channel"), String.class);
    private static final Field<String> CHANNEL_TXN = field(name("payment_order", "channel_txn_id"), String.class);
    private static final Field<String> MERCHANT = field(name("payment_order", "merchant_id"), String.class);
    private static final Field<String> OUT_TRADE_NO = field(name("payment_order", "out_trade_no"), String.class);
    private static final Field<String> IDEMPOTENCY_KEY =
            field(name("payment_order", "idempotency_key"), String.class);
    private static final Field<java.time.LocalDateTime> PAID_AT =
            field(name("payment_order", "paid_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> EXPIRES_AT =
            field(name("payment_order", "expires_at"), java.time.LocalDateTime.class);
    private static final Field<String> FAILURE_REASON =
            field(name("payment_order", "failure_reason"), String.class);
    private static final Field<byte[]> WALLET_ACCOUNT_ID =
            field(name("payment_order", "wallet_account_id"), byte[].class);
    private static final Field<byte[]> PAYEE_ACCOUNT_ID =
            field(name("payment_order", "payee_account_id"), byte[].class);
    private static final Field<Long> REFUNDED_MINOR =
            field(name("payment_order", "refunded_amount_minor"), Long.class);
    private static final Field<String> CHECKOUT_PARAMS =
            field(name("payment_order", "checkout_params"), String.class);
    private static final Field<String> BIZ_TYPE = field(name("payment_order", "biz_type"), String.class);
    private static final Field<byte[]> BIZ_ID = field(name("payment_order", "biz_id"), byte[].class);
    private static final Field<String> TRACE_ID = field(name("payment_order", "trace_id"), String.class);
    private static final Field<String> PAYER_CHANNEL_ID =
            field(name("payment_order", "payer_channel_id"), String.class);
    private static final Field<Long> VERSION = field(name("payment_order", "version"), Long.class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("payment_order", "created_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("payment_order", "updated_at"), java.time.LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT, PAYER, AMOUNT_MINOR, CURRENCY, STATE, CHANNEL,
            CHANNEL_TXN, MERCHANT, PAID_AT, EXPIRES_AT, FAILURE_REASON, WALLET_ACCOUNT_ID, PAYEE_ACCOUNT_ID,
            REFUNDED_MINOR, CHECKOUT_PARAMS, BIZ_TYPE, BIZ_ID, TRACE_ID, PAYER_CHANNEL_ID, VERSION,
            CREATED_AT, UPDATED_AT};

    /** 需要超时关单的"还可支付"状态，与 {@link PaymentState#payable()} 对齐。 */
    private static final List<String> PAYABLE_STATES =
            List.of(PaymentState.CREATED.name(), PaymentState.AUTHORIZED.name());

    private final DSLContext dsl;
    private final CursorCodec cursors;
    private final TimeProvider time;

    public JooqPaymentOrderRepository(DSLContext dsl, CursorCodec cursors, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cursors = Objects.requireNonNull(cursors, "cursors");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public Optional<PaymentOrder> findById(PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return fetchOne(ID.eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(orderId.uuid())));
    }

    @Override
    public Optional<PaymentOrder> findByChannelTransaction(PaymentChannel channel, String channelTransactionId) {
        Objects.requireNonNull(channel, "channel");
        if (channelTransactionId == null || channelTransactionId.isBlank()) {
            return Optional.empty();
        }
        return fetchOne(CHANNEL.eq(channel.name()).and(CHANNEL_TXN.eq(channelTransactionId)));
    }

    @Override
    public PaymentOrder insert(PaymentOrder order) {
        Objects.requireNonNull(order, "order");
        try {
            dsl.insertInto(ORDER)
                    .set(ID, com.feige.v2.infrastructure.db.UuidBytes.toBytes(order.orderId().uuid()))
                    .set(TENANT, order.tenantId())
                    .set(PAYER, com.feige.v2.infrastructure.db.UuidBytes.toBytes(order.userId().uuid()))
                    .set(AMOUNT_MINOR, order.amount().minor())
                    .set(CURRENCY, order.amount().currency())
                    .set(STATE, order.state().name())
                    .set(CHANNEL, order.channel().name())
                    .set(CHANNEL_TXN, order.channelTransactionId())
                    .set(MERCHANT, order.merchantId())
                    .set(OUT_TRADE_NO, order.orderId().value())
                    .set(IDEMPOTENCY_KEY, "pay:" + order.orderId().value())
                    .set(PAID_AT, utc(order.paidAt()))
                    .set(EXPIRES_AT, utc(order.expiresAt()))
                    .set(FAILURE_REASON, order.failureReason())
                    .set(WALLET_ACCOUNT_ID, MoneyValues.bytes(order.walletAccountId()))
                    .set(PAYEE_ACCOUNT_ID, MoneyValues.bytes(order.payeeAccountId()))
                    .set(REFUNDED_MINOR, order.refundedAmount().minor())
                    .set(CHECKOUT_PARAMS, CheckoutParamsCodec.encode(order.checkoutParams()))
                    .set(BIZ_TYPE, order.bizType())
                    .set(BIZ_ID, order.bizId() == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(order.bizId().uuid()))
                    .set(TRACE_ID, order.traceId())
                    .set(PAYER_CHANNEL_ID, order.payerChannelId())
                    .set(VERSION, order.version())
                    .set(CREATED_AT, utc(order.createdAt()))
                    .set(UPDATED_AT, utc(order.updatedAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            String detail = MoneyValues.duplicateKeyDetail(ex);
            // V96：担保业务（SECONDHAND/ERRAND）同一 bizId 的 live 唯一键。应用层 findLiveByBiz
            // 的 check-then-act 在并发下会双双放行，这里由数据库裁决；输家必须是稳定 409，
            // 由命令层 abandon 幂等键（PaymentApplicationService.createPaymentInTx），
            // 不能把唯一键异常以 500 暴露给下单方。
            // 注意：duplicateKeyDetail 会把详情截到 300 字（排障文案），而 jOOQ 最外层
            // DataAccessException 的 message 含完整 SQL，索引名可能被截掉；这里查完整 cause 链。
            if (mentionsConstraint(ex, ESCROW_LIVE_INDEX)) {
                throw ErrorCode.PAYMENT_STATE_TRANSITION_DENIED.of(
                        "业务订单已有进行中的担保支付单，拒绝重复受理：" + detail);
            }
            // uk_payment_idempotency / uk_payment_out_trade_no 都由订单号派生：
            // 冲突即同一订单被并发受理，落到稳定 409，由命令幂等层返回首次结果。
            throw ErrorCode.CONFLICT.of("支付订单 " + order.orderId() + " 已存在：" + detail);
        }
        return order;
    }

    /**
     * 在完整 cause 链的消息里找约束名（不截断）：{@code DuplicateKeys.detail} 为排障文案会截 300 字，
     * 而 jOOQ 外层异常 message 含完整 SQL，真实索引名可能已被截掉；这里用未截断的原始消息判定。
     */
    private static boolean mentionsConstraint(Throwable failure, String constraintName) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null && message.contains(constraintName)) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return false;
    }

    @Override
    public PaymentOrder save(PaymentOrder order, long expectedVersion) {
        Objects.requireNonNull(order, "order");
        MoneyValues.requireNextVersion(order.version(), expectedVersion + 1, "支付订单", order.orderId());
        int affected = dsl.update(ORDER)
                .set(STATE, order.state().name())
                .set(CHANNEL, order.channel().name())
                .set(CHANNEL_TXN, order.channelTransactionId())
                .set(MERCHANT, order.merchantId())
                .set(PAID_AT, utc(order.paidAt()))
                .set(EXPIRES_AT, utc(order.expiresAt()))
                .set(FAILURE_REASON, order.failureReason())
                .set(WALLET_ACCOUNT_ID, MoneyValues.bytes(order.walletAccountId()))
                .set(PAYEE_ACCOUNT_ID, MoneyValues.bytes(order.payeeAccountId()))
                .set(REFUNDED_MINOR, order.refundedAmount().minor())
                .set(CHECKOUT_PARAMS, CheckoutParamsCodec.encode(order.checkoutParams()))
                .set(BIZ_TYPE, order.bizType())
                .set(BIZ_ID, order.bizId() == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(order.bizId().uuid()))
                .set(TRACE_ID, order.traceId())
                .set(VERSION, expectedVersion + 1)
                .set(UPDATED_AT, utc(order.updatedAt()))
                .where(ID.eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(order.orderId().uuid())))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("支付订单 " + order.orderId()
                    + " 乐观锁冲突：期望 version=" + expectedVersion + "（并发回调/关单/退款只有一方生效）");
        }
        return order;
    }

    @Override
    public List<PublicId> findExpiredPayable(Instant now, int limit) {
        Objects.requireNonNull(now, "now");
        if (limit < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("关单批次必须为正");
        }
        return dsl.select(ID).from(ORDER)
                .where(STATE.in(PAYABLE_STATES)).and(EXPIRES_AT.le(utc(now)))
                .orderBy(EXPIRES_AT, ID)
                .limit(limit)
                .fetch(row -> requireColumn(id(row.get(ID)), "id", "支付订单", null));
    }

    @Override
    public List<PaymentOrder> findPaidBetween(long tenantId, Instant from, Instant to,
                                              Instant afterPaidAt, PublicId afterOrderId, int limit) {
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("支付订单查询必须限定租户");
        }
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (limit < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("对账批次必须为正");
        }
        if ((afterPaidAt == null) != (afterOrderId == null)) {
            throw ErrorCode.VALIDATION_FAILED.of("对账游标的 paidAt 与订单号必须同时给出或同时为空");
        }
        Condition cursor = org.jooq.impl.DSL.noCondition();
        if (afterPaidAt != null) {
            // keyset 分页：严格按 (paid_at, id) 升序续取。同一毫秒多条时用订单号破平，
            // 因此任何一页都不会重复或漏行（offset 分页在并发写入下会漏）。
            cursor = PAID_AT.gt(utc(afterPaidAt))
                    .or(PAID_AT.eq(utc(afterPaidAt))
                            .and(ID.gt(com.feige.v2.infrastructure.db.UuidBytes.toBytes(afterOrderId.uuid()))));
        }
        return dsl.select(COLUMNS).from(ORDER)
                .where(TENANT.eq(tenantId))
                .and(STATE.eq(PaymentState.PAID.name()))
                .and(PAID_AT.ge(utc(from)))
                .and(PAID_AT.lt(utc(to)))
                .and(cursor)
                .orderBy(PAID_AT.asc(), ID.asc())
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public CursorPage<PaymentOrder> findByUser(long tenantId, PublicId userId, String cursor, int pageSize) {
        Objects.requireNonNull(userId, "userId");
        if (pageSize < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须为正");
        }
        Condition condition = TENANT.eq(tenantId).and(PAYER.eq(MoneyValues.bytes(userId)));
        if (cursor != null && !cursor.isBlank()) {
            PublicId cursorId = PublicId.parse(decodeCursor(cursors, cursor, time.now()));
            condition = condition.and(ID.lt(MoneyValues.bytes(cursorId)));
        }
        List<PaymentOrder> fetched = dsl.select(COLUMNS).from(ORDER)
                .where(condition)
                .orderBy(ID.desc())
                .limit(pageSize + 1)
                .fetch(this::map);
        return pageOf(fetched, pageSize,
                order -> encodeCursor(cursors, order.orderId().value(), time.now()));
    }

    private Optional<PaymentOrder> fetchOne(org.jooq.Condition condition) {
        return dsl.select(COLUMNS).from(ORDER)
                .where(condition)
                .limit(1)
                .fetch(this::map).stream().findFirst();
    }

    @Override
    public List<PaymentOrder> findLiveByBiz(long tenantId, String bizType, PublicId bizId) {
        Objects.requireNonNull(bizType, "bizType");
        Objects.requireNonNull(bizId, "bizId");
        // 同 biz 的支付单是个位数：终态过滤放 Java 侧（isFinal 单一真源），SQL 只按 biz 定位。
        return dsl.select(COLUMNS).from(ORDER)
                .where(TENANT.eq(tenantId))
                .and(BIZ_TYPE.eq(bizType))
                .and(BIZ_ID.eq(MoneyValues.bytes(bizId)))
                .fetch(this::map).stream()
                .filter(order -> !order.state().isFinal())
                .toList();
    }

    private PaymentOrder map(Record row) {
        PublicId orderId = requireColumn(id(row.get(ID)), "id", "支付订单", null);
        String currency = requireColumn(row.get(CURRENCY), "currency", "支付订单", orderId);
        return PaymentOrder.restore(orderId,
                requireColumn(row.get(TENANT), "tenant_id", "支付订单", orderId),
                requireColumn(id(row.get(PAYER)), "payer_id", "支付订单", orderId),
                requireColumn(id(row.get(WALLET_ACCOUNT_ID)), "wallet_account_id", "支付订单", orderId),
                requireColumn(id(row.get(PAYEE_ACCOUNT_ID)), "payee_account_id", "支付订单", orderId),
                requireColumn(row.get(MERCHANT), "merchant_id", "支付订单", orderId),
                PaymentChannel.valueOf(requireColumn(row.get(CHANNEL), "channel", "支付订单", orderId)),
                Money.ofMinor(requireColumn(row.get(AMOUNT_MINOR), "amount_minor", "支付订单", orderId), currency),
                PaymentState.valueOf(requireColumn(row.get(STATE), "state", "支付订单", orderId)),
                Money.ofMinor(requireColumn(row.get(REFUNDED_MINOR), "refunded_amount_minor", "支付订单", orderId),
                        currency),
                row.get(CHANNEL_TXN),
                row.get(FAILURE_REASON),
                row.get(TRACE_ID),
                requireInstant(row.get(CREATED_AT), "created_at", "支付订单", orderId),
                requireInstant(row.get(EXPIRES_AT), "expires_at", "支付订单", orderId),
                instant(row.get(PAID_AT)),
                requireInstant(row.get(UPDATED_AT), "updated_at", "支付订单", orderId),
                requireColumn(row.get(VERSION), "version", "支付订单", orderId),
                // V20 前的历史行该列为 NULL：读回空 Map，不做非空校验（V15 补列未回填的教训）。
                CheckoutParamsCodec.decode(row.get(CHECKOUT_PARAMS)),
                row.get(BIZ_TYPE),
                row.get(BIZ_ID) == null ? null : id(row.get(BIZ_ID)),
                // V104 前的历史行为 NULL：渠道网关下单时按缺 payer 语义拒绝，读侧不做非空校验。
                row.get(PAYER_CHANNEL_ID));
    }

    private static Instant instant(java.time.LocalDateTime value) {
        return MoneyValues.instant(value);
    }
}
