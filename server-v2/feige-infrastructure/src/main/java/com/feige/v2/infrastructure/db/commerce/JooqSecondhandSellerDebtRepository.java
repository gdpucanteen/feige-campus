package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.SecondhandSellerDebtRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code secondhand_seller_debt} 的 jOOQ 仓储（V177）：二手售后回冲欠款台账。
 *
 * <p>三条必须守住的约束：
 * <ul>
 *   <li><b>幂等</b>：写入按 {@code (tenant_id, order_id)} 取既有再落库，同一单的队列重投只抬金额、
 *       不抹已冲销额——否则失败重排会把欠款翻倍，提现闸门永久卡死卖家。</li>
 *   <li><b>汇总只算未清偿</b>：只有 {@code amount_minor > recovered_minor} 的行才计入闸门。</li>
 *   <li><b>冲销单调</b>：{@code recovered_minor} 只增不减，并且封顶在本金上。</li>
 * </ul>
 */
// V181：`secondhand_risk_reserve_settings` 已随风险准备金整体拆除并 DROP；本仓储只留欠款台账（历史行冲销与两道闸门）。
public final class JooqSecondhandSellerDebtRepository implements SecondhandSellerDebtRepository {

    private static final Table<?> DEBT = table(name("secondhand_seller_debt"));

    private static final Field<Long> T_TENANT = field(name("secondhand_seller_debt", "tenant_id"), Long.class);
    private static final Field<byte[]> T_ORDER = field(name("secondhand_seller_debt", "order_id"), byte[].class);
    private static final Field<byte[]> T_SELLER = field(name("secondhand_seller_debt", "seller_id"), byte[].class);
    private static final Field<byte[]> T_WALLET = field(name("secondhand_seller_debt", "wallet_account_id"),
            byte[].class);
    private static final Field<Long> T_AMOUNT = field(name("secondhand_seller_debt", "amount_minor"), Long.class);
    private static final Field<Long> T_RECOVERED = field(name("secondhand_seller_debt", "recovered_minor"),
            Long.class);
    private static final Field<String> T_CURRENCY = field(name("secondhand_seller_debt", "currency"), String.class);
    private static final Field<byte[]> T_REFUND_TICKET = field(name("secondhand_seller_debt", "refund_ticket_id"),
            byte[].class);
    private static final Field<LocalDateTime> T_CREATED = field(name("secondhand_seller_debt", "created_at"),
            LocalDateTime.class);
    private static final Field<LocalDateTime> T_UPDATED = field(name("secondhand_seller_debt", "updated_at"),
            LocalDateTime.class);

    /** UTC 写入：MySQL DATETIME(6) 只存时间，时区在写入端统一。 */
    private static LocalDateTime utcOf(Instant instant) {
        return LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    private final DSLContext dsl;

    public JooqSecondhandSellerDebtRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public DebtRecord record(DebtRecord debt) {
        Objects.requireNonNull(debt, "debt");
        Optional<DebtRecord> existing = find(debt.tenantId(), debt.orderId());
        LocalDateTime stamp = utcOf(debt.updatedAt());
        if (existing.isEmpty()) {
            dsl.insertInto(DEBT)
                    .set(T_TENANT, debt.tenantId())
                    .set(T_ORDER, UuidBytes.toBytes(debt.orderId().uuid()))
                    .set(T_SELLER, UuidBytes.toBytes(debt.sellerId().uuid()))
                    .set(T_WALLET, UuidBytes.toBytes(debt.walletAccountId().uuid()))
                    .set(T_AMOUNT, debt.amount().minor())
                    .set(T_RECOVERED, debt.recovered().minor())
                    .set(T_CURRENCY, debt.amount().currency())
                    .set(T_REFUND_TICKET, debt.refundTicketId() == null ? null
                            : UuidBytes.toBytes(debt.refundTicketId().uuid()))
                    .set(T_CREATED, utcOf(debt.createdAt()))
                    .set(T_UPDATED, stamp)
                    .execute();
            return debt;
        }
        // 已存在：金额取大、已冲销额保留（不是"再加一笔"）。
        DebtRecord merged = existing.get().maxOf(debt.amount(), debt.updatedAt());
        dsl.update(DEBT)
                .set(T_AMOUNT, merged.amount().minor())
                .set(T_UPDATED, stamp)
                .where(tenantOrder(merged.tenantId(), merged.orderId()))
                .execute();
        return merged;
    }

    @Override
    public Optional<DebtRecord> find(long tenantId, PublicId orderId) {
        return dsl.select(T_SELLER, T_WALLET, T_AMOUNT, T_RECOVERED, T_CURRENCY,
                        T_REFUND_TICKET, T_CREATED, T_UPDATED)
                .from(DEBT)
                .where(tenantOrder(tenantId, orderId))
                .fetchOptional(row -> new DebtRecord(tenantId, orderId,
                        PublicId.of(UuidBytes.fromBytes(row.value1())),
                        PublicId.of(UuidBytes.fromBytes(row.value2())),
                        Money.ofMinor(row.value3(), row.value5()),
                        Money.ofMinor(row.value4(), row.value5()),
                        row.value6() == null ? null : PublicId.of(UuidBytes.fromBytes(row.value6())),
                        row.value7().toInstant(java.time.ZoneOffset.UTC),
                        row.value8().toInstant(java.time.ZoneOffset.UTC)));
    }

    @Override
    public Money outstandingByWallet(long tenantId, PublicId walletAccountId, String currency) {
        Long minor = dsl.select(org.jooq.impl.DSL.sum(T_AMOUNT.minus(T_RECOVERED))).from(DEBT)
                .where(T_TENANT.eq(tenantId)
                        .and(T_WALLET.eq(UuidBytes.toBytes(walletAccountId.uuid())))
                        .and(T_CURRENCY.eq(currency)))
                .fetchOne(0, Long.class);
        return Money.ofMinor(minor == null ? 0L : minor, currency);
    }

    @Override
    public Money outstandingBySeller(long tenantId, PublicId sellerId, String currency) {
        Long minor = dsl.select(org.jooq.impl.DSL.sum(T_AMOUNT.minus(T_RECOVERED))).from(DEBT)
                .where(T_TENANT.eq(tenantId)
                        .and(T_SELLER.eq(UuidBytes.toBytes(sellerId.uuid())))
                        .and(T_CURRENCY.eq(currency)))
                .fetchOne(0, Long.class);
        return Money.ofMinor(minor == null ? 0L : minor, currency);
    }

    @Override
    public DebtRecord settle(long tenantId, PublicId orderId, Money amount, Instant at) {
        DebtRecord existing = find(tenantId, orderId).orElseThrow(() -> com.feige.v2.kernel.error.ErrorCode
                .RESOURCE_NOT_FOUND.of("订单 " + orderId + " 没有欠款台账行"));
        DebtRecord settled = existing.withRecovered(existing.recovered().add(amount), at);
        dsl.update(DEBT)
                .set(T_RECOVERED, settled.recovered().minor())
                .set(T_UPDATED, utcOf(at))
                .where(tenantOrder(tenantId, orderId))
                .execute();
        return settled;
    }


    private static org.jooq.Condition tenantOrder(long tenantId, PublicId orderId) {
        return T_TENANT.eq(tenantId).and(T_ORDER.eq(UuidBytes.toBytes(orderId.uuid())));
    }
}
