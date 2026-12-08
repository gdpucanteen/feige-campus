package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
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
 * {@link PaymentQueryPort} 的 jOOQ 实现：交易域复核支付事实的唯一入口，兼"出账前确保收款方账户存在"的
 * 缺才开入口。
 *
 * <p>直接读写资金上下文的持久化事实（{@code payment_order} + {@code ledger_account}）——
 * 表是共享 schema 下的行，Java 类型依旧互不 import，因此<b>不依赖 money 模块的任何 Bean</b>
 * （交易竖切片先于资金装配上线也不会断）。查询口径：
 * <ul>
 *   <li>只有渠道侧已成功的支付才算事实（{@code state IN (PAID, REFUNDED_PARTIAL, REFUNDED_FULL)}
 *       且 paid_at 非空），CREATED/AUTHORIZED/FAILED/CLOSED 一律 Optional.empty——
 *       "预授权成功"不是"到账"，拿它推进担保状态机就是 V1 的履约老路；</li>
 *   <li>付款账户 = 付款人的 {@code USER_WALLET}（{@code uk_ledger_account(kind, owner_id, currency)}
 *       保证唯一）；担保持有账户 = 该租户的 {@code PLATFORM_ESCROW}。两者缺一不可，
 *       否则支付回执推进不了状态机（PaymentFacts 不接受 null 账户）。</li>
 * </ul>
 *
 * <p><b>唯一的写路径</b>是 {@link #ensureSettlementAccount}：全仓原有的开户调用都在付款方路径
 * （下单时给发布者开钱包、给平台开担保户），骑手收益/违约扣款、二手卖家放款这些<b>收款方</b>没有
 * 开户调用，第一笔完成必然 RESOURCE_NOT_FOUND 把整个完成事务回滚（P0-3）。这里补上"缺才开"：
 * 先按唯一键查，缺失才插一行，并发双开由唯一键挡下后加锁回读。开户随调用方事务提交或回滚，
 * 不会留下孤儿账户；列口径与 {@code JooqLedgerRepository#openAccount} 逐列对齐（含 version 域初始值
 * 与 opened_at 取 UUIDv7 创建毫秒），漂移时由 {@code JooqPaymentQueryTest} 的列值断言兜住。
 */
public final class JooqPaymentQuery implements PaymentQueryPort {

    private static final Table<?> PAYMENTS = table(name("payment_order"));
    private static final Table<?> LEDGER = table(name("ledger_account"));

    private static final Set<String> SUCCEEDED_STATES = Set.of("PAID", "REFUNDED_PARTIAL", "REFUNDED_FULL");
    private static final String KIND_USER_WALLET = "USER_WALLET";
    private static final String KIND_PLATFORM_ESCROW = "PLATFORM_ESCROW";
    private static final String KIND_RIDER_EARNING = "RIDER_EARNING";
    /** 账户性质：两种用户侧科目都是平台负债（V15 回填口径，与 LedgerAccountType#defaultNature 一致）。 */
    private static final String NATURE_LIABILITY = "LIABILITY";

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
    private static final Field<Long> BALANCE_MINOR = field(name("ledger_account", "balance_minor"), Long.class);
    private static final Field<Long> FROZEN_MINOR = field(name("ledger_account", "frozen_minor"), Long.class);
    private static final Field<Long> ACCOUNT_VERSION = field(name("ledger_account", "version"), Long.class);
    private static final Field<Boolean> FROZEN = field(name("ledger_account", "frozen"), boolean.class);
    private static final Field<String> ACCOUNT_NATURE =
            field(name("ledger_account", "account_nature"), String.class);
    private static final Field<LocalDateTime> OPENED_AT =
            field(name("ledger_account", "opened_at"), LocalDateTime.class);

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
    public boolean hasLiveSecondhandPayment(long tenantId, PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("支付意图查询缺少租户归属");
        }
        return dsl.fetchExists(dsl.selectOne().from(PAYMENTS)
                .where(TENANT_ID.eq(tenantId))
                .and(BIZ_TYPE.eq(PaymentBizType.SECONDHAND.name()))
                .and(BUSINESS_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(STATE.in("CREATED", "AUTHORIZED", "PAID", "REFUNDED_PARTIAL")));
    }

    @Override
    public PublicId settlementAccountOf(long tenantId, PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        return walletAccountOf(userId, Money.CNY, tenantId);
    }

    @Override
    public PublicId ensureSettlementAccount(long tenantId, PublicId userId, SettlementPurpose purpose,
                                            String currency) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(purpose, "purpose");
        if (currency == null || currency.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("结算账户开户缺少币种");
        }
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("结算账户开户缺少租户归属");
        }
        String kind = kindOf(purpose);
        PublicId existing = selectOwnedAccount(kind, userId, currency, false);
        if (existing != null) {
            return existing;
        }
        PublicId accountId = PublicId.random();
        // opened_at 没有对应的领域字段：UUIDv7 的创建毫秒即开户时刻，确定性可重放（同 JooqLedgerRepository）。
        try {
            dsl.insertInto(LEDGER)
                    .set(ACCOUNT_ID, UuidBytes.toBytes(accountId.uuid()))
                    .set(ACCOUNT_TENANT_ID, tenantId)
                    .set(ACCOUNT_KIND, kind)
                    .set(OWNER_ID, UuidBytes.toBytes(userId.uuid()))
                    .set(ACCOUNT_CURRENCY, currency)
                    .set(BALANCE_MINOR, 0L)
                    .set(FROZEN_MINOR, 0L)
                    .set(ACCOUNT_VERSION, 0L)
                    .set(FROZEN, false)
                    .set(ACCOUNT_NATURE, NATURE_LIABILITY)
                    .set(OPENED_AT, utc(Instant.ofEpochMilli(accountId.createdAtMillis())))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 并发双开：唯一键挡下后必须拿到"已存在那一行"的 id。加锁回读而不是普通回读——
            // RR 一致读视图建立于本事务第一条读，看不到对方刚提交的行，普通回读会误报冲突。
            PublicId racer = selectOwnedAccount(kind, userId, currency, true);
            if (racer == null) {
                throw ErrorCode.CONFLICT.of("结算账户开户冲突（唯一键挡下且回读不到既有行）: kind=" + kind
                        + " owner=" + userId + " currency=" + currency);
            }
            return racer;
        }
        return accountId;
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

    /** 用途 → 账本科目。映射必须与 {@code LedgerAccountType} 的词表逐字一致（DB 约束按名字校验）。 */
    private static String kindOf(SettlementPurpose purpose) {
        return switch (purpose) {
            case WALLET -> KIND_USER_WALLET;
            case RIDER_EARNING -> KIND_RIDER_EARNING;
        };
    }

    /**
     * 按 {@code uk_ledger_account(kind, owner_id, currency)} 取账户 id；无行返回 null。
     *
     * <p>多行（唯一键被绕过或历史脏数据）按缺账户拒绝而不是挑一行：猜一行会把资金记进
     * 随机账户。{@code forUpdate} 仅用于唯一键冲突后的回读（见 {@link #ensureSettlementAccount}）。
     */
    private PublicId selectOwnedAccount(String kind, PublicId ownerId, String currency, boolean forUpdate) {
        var query = dsl.select(ACCOUNT_ID)
                .from(LEDGER)
                .where(ACCOUNT_KIND.eq(kind))
                .and(OWNER_ID.eq(UuidBytes.toBytes(ownerId.uuid())))
                .and(ACCOUNT_CURRENCY.eq(currency))
                .limit(2);
        List<byte[]> found = forUpdate ? query.forUpdate().fetch(ACCOUNT_ID) : query.fetch(ACCOUNT_ID);
        if (found.isEmpty()) {
            return null;
        }
        if (found.size() > 1) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("用户 " + ownerId + " 存在多笔 " + kind + " 账户（" + currency
                    + "），无法确定唯一的结算账户");
        }
        return PublicId.of(UuidBytes.fromBytes(found.get(0)));
    }
}
