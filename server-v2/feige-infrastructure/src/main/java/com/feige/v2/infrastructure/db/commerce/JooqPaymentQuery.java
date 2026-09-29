package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.contracts.money.PaymentBizType;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@link PaymentQueryPort} 的 jOOQ 实现：交易域复核支付事实的唯一入口。
 *
 * <p>直接读资金上下文的持久化事实（{@code payment_order} + {@code ledger_account}）——
 * 表是共享 schema 下的行，Java 类型依旧互不 import。查询口径：
 * <ul>
 *   <li>只有渠道侧已成功的支付才算事实（{@code state IN (PAID, REFUNDED_PARTIAL, REFUNDED_FULL)}
 *       且 paid_at 非空），CREATED/AUTHORIZED/FAILED/CLOSED 一律 Optional.empty——
 *       "预授权成功"不是"到账"，拿它推进担保状态机就是 V1 的履约老路；</li>
 *   <li>付款账户 = 付款人的 {@code USER_WALLET}（{@code uk_ledger_account(kind, owner_id, currency)}
 *       保证唯一）；担保持有账户 = 该租户的 {@code PLATFORM_ESCROW}。两者缺一不可，
 *       否则支付回执推进不了状态机（PaymentFacts 不接受 null 账户）。</li>
 * </ul>
 */
public final class JooqPaymentQuery implements PaymentQueryPort {

    private static final Table<?> PAYMENTS = table(name("payment_order"));
    private static final Table<?> LEDGER = table(name("ledger_account"));

    private static final Set<String> SUCCEEDED_STATES = Set.of("PAID", "REFUNDED_PARTIAL", "REFUNDED_FULL");
    private static final String KIND_USER_WALLET = "USER_WALLET";
    private static final String KIND_PLATFORM_ESCROW = "PLATFORM_ESCROW";

    private static final Field<byte[]> PAYMENT_ID = field(name("payment_order", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("payment_order", "tenant_id"), Long.class);
    // V23 起业务归属列是 biz_type/biz_id（money 侧 JooqPaymentOrderRepository 只写这一对）；
    // 旧的 business_id 列 V15 起可空、money 永不写——读它必得 NULL（VC-156 链路 IT 实证）。
    private static final Field<byte[]> BUSINESS_ID = field(name("payment_order", "biz_id"), byte[].class);
    private static final Field<String> BIZ_TYPE = field(name("payment_order", "biz_type"), String.class);
    private static final Field<Long> AMOUNT_MINOR = field(name("payment_order", "amount_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("payment_order", "currency"), String.class);
    private static final Field<String> STATE = field(name("payment_order", "state"), String.class);
    private static final Field<byte[]> PAYER_ID = field(name("payment_order", "payer_id"), byte[].class);
    private static final Field<String> CHANNEL_TXN_ID =
            field(name("payment_order", "channel_txn_id"), String.class);
    private static final Field<java.time.LocalDateTime> PAID_AT =
            field(name("payment_order", "paid_at"), java.time.LocalDateTime.class);

    private static final Field<byte[]> ACCOUNT_ID = field(name("ledger_account", "id"), byte[].class);
    private static final Field<String> ACCOUNT_KIND = field(name("ledger_account", "kind"), String.class);
    private static final Field<String> ACCOUNT_CURRENCY =
            field(name("ledger_account", "currency"), String.class);
    private static final Field<byte[]> OWNER_ID = field(name("ledger_account", "owner_id"), byte[].class);
    private static final Field<Long> ACCOUNT_TENANT_ID =
            field(name("ledger_account", "tenant_id"), Long.class);

    private static final Field<?>[] PAYMENT_COLUMNS = {PAYMENT_ID, TENANT_ID, BUSINESS_ID, BIZ_TYPE, AMOUNT_MINOR,
            CURRENCY, STATE, PAYER_ID, CHANNEL_TXN_ID, PAID_AT};

    private final DSLContext dsl;

    public JooqPaymentQuery(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<PaymentFacts> findPayment(PublicId paymentId) {
        Objects.requireNonNull(paymentId, "paymentId");
        Record row = dsl.select(PAYMENT_COLUMNS)
                .from(PAYMENTS)
                .where(PAYMENT_ID.eq(UuidBytes.toBytes(paymentId.uuid())))
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        String state = requireColumn(row.get(STATE), "state", "支付订单", paymentId);
        java.time.LocalDateTime paidAt = row.get(PAID_AT);
        if (!SUCCEEDED_STATES.contains(state) || paidAt == null) {
            // 渠道侧尚未成功：交易域拿不到任何可复核的"到账事实"，也不得编造。
            return Optional.empty();
        }
        PublicId payerId = requireColumn(id(row.get(PAYER_ID)), "payer_id", "支付订单", paymentId);
        long tenantId = requireColumn(row.get(TENANT_ID), "tenant_id", "支付订单", paymentId);
        String currency = requireColumn(row.get(CURRENCY), "currency", "支付订单", paymentId);
        return Optional.of(new PaymentFacts(
                paymentId,
                requireColumn(id(row.get(BUSINESS_ID)), "business_id", "支付订单", paymentId),
                tenantId,
                Money.ofMinor(requireColumn(row.get(AMOUNT_MINOR), "amount_minor", "支付订单", paymentId), currency),
                walletAccountOf(payerId, currency, tenantId),
                escrowAccountOf(tenantId, currency),
                requireInstant(paidAt, "paid_at", "支付订单", paymentId),
                row.get(CHANNEL_TXN_ID),
                bizTypeOf(row.get(BIZ_TYPE))));
    }

    @Override
    public PublicId settlementAccountOf(long tenantId, PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        return walletAccountOf(userId, Money.CNY, tenantId);
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 未知/历史空值按 null 呈现而不是抛错：{@code findPayment} 是复核路径，路由方（事件消费）
     * 必须显式处理 default 分支；这里炸掉会让任何一笔非交易支付拖死整个复核入口。
     */
    private static PaymentBizType bizTypeOf(String stored) {
        if (stored == null || stored.isBlank()) {
            return null;
        }
        try {
            return PaymentBizType.valueOf(stored);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    private PublicId walletAccountOf(PublicId ownerId, String currency, long tenantId) {
        List<byte[]> found = dsl.select(ACCOUNT_ID)
                .from(LEDGER)
                .where(ACCOUNT_KIND.eq(KIND_USER_WALLET))
                .and(OWNER_ID.eq(UuidBytes.toBytes(ownerId.uuid())))
                .and(ACCOUNT_CURRENCY.eq(currency))
                .limit(2)
                .fetch(ACCOUNT_ID);
        if (found.isEmpty() || found.size() > 1) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("用户 " + ownerId + " 在租户 " + tenantId
                    + " 下" + (found.size() > 1 ? "存在多笔" : "没有") + "可用的 " + KIND_USER_WALLET
                    + " 账户（" + currency + "），无法复核支付事实");
        }
        return PublicId.of(UuidBytes.fromBytes(found.get(0)));
    }

    private PublicId escrowAccountOf(long tenantId, String currency) {
        byte[] found = dsl.select(ACCOUNT_ID)
                .from(LEDGER)
                .where(ACCOUNT_KIND.eq(KIND_PLATFORM_ESCROW))
                .and(ACCOUNT_TENANT_ID.eq(tenantId))
                .and(ACCOUNT_CURRENCY.eq(currency))
                .limit(1)
                .fetchOne(ACCOUNT_ID);
        if (found == null) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("租户 " + tenantId + " 没有可用的 " + KIND_PLATFORM_ESCROW
                    + " 账户（" + currency + "），支付事实缺少担保持有方");
        }
        return PublicId.of(UuidBytes.fromBytes(found));
    }
}
