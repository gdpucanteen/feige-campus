package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import com.feige.v2.commerce.port.SecondhandPayoutHoldRepository;
import com.feige.v2.commerce.port.SecondhandPayoutHoldRepository.HoldRecord;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code secondhand_payout_hold} 的 jOOQ 仓储（V173）：货款售后冻结核销。
 *
 * <p>三点必须守住：
 * <ul>
 *   <li>写入按 (tenant_id, order_id) 覆盖：放款重投只会刷新同一条，冻结额不会翻倍。</li>
 *   <li>汇总只算"还没解冻"（{@code released_at IS NULL}）：到了天数但因未结仲裁被继续冻着的，一样算冻着。</li>
 *   <li>解冻是幂等 UPDATE：只把到点且未解冻的行打上 released_at，返回影响行数当调度指标。</li>
 * </ul>
 */
public final class JooqSecondhandPayoutHoldRepository implements SecondhandPayoutHoldRepository {

    private static final Table<?> TERMS = table(name("secondhand_payout_hold"));

    private static final Field<Long> T_TENANT = field(name("secondhand_payout_hold", "tenant_id"), Long.class);
    private static final Field<byte[]> T_ORDER = field(name("secondhand_payout_hold", "order_id"), byte[].class);
    private static final Field<byte[]> T_SELLER = field(name("secondhand_payout_hold", "seller_id"), byte[].class);
    private static final Field<byte[]> T_WALLET = field(name("secondhand_payout_hold", "wallet_account_id"),
            byte[].class);
    private static final Field<Long> T_AMOUNT = field(name("secondhand_payout_hold", "amount_minor"), Long.class);
    private static final Field<LocalDateTime> T_UNTIL = field(name("secondhand_payout_hold", "hold_until"),
            LocalDateTime.class);
    private static final Field<LocalDateTime> T_RELEASED = field(name("secondhand_payout_hold", "released_at"),
            LocalDateTime.class);
    private static final Field<LocalDateTime> T_CREATED = field(name("secondhand_payout_hold", "created_at"),
            LocalDateTime.class);

    /** UTC 写入：MySQL DATETIME(6) 只存时间，时区在写入端统一。 */
    private static LocalDateTime utcOf(Instant instant) {
        return LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    private final DSLContext dsl;

    public JooqSecondhandPayoutHoldRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void record(HoldRecord record) {
        Objects.requireNonNull(record, "record");
        byte[] orderId = UuidBytes.toBytes(record.orderId().uuid());
        var locked = dsl.select(field(name("secondhand_order", "id"), byte[].class))
                .from(table(name("secondhand_order")))
                .where(field(name("secondhand_order", "tenant_id"), Long.class).eq(record.tenantId()))
                .and(field(name("secondhand_order", "id"), byte[].class).eq(orderId))
                .forUpdate()
                .fetchOne();
        if (locked == null) throw new IllegalStateException("payout hold order missing in tenant");
        LocalDateTime stamp = utcOf(record.createdAt());
        LocalDateTime until = utcOf(record.holdUntil());
        int updated = dsl.update(TERMS)
                .set(T_AMOUNT, record.amount().minor())
                .set(T_UNTIL, until)
                .set(T_CREATED, stamp)
                .where(T_TENANT.eq(record.tenantId()).and(T_ORDER.eq(orderId))
                        .and(T_RELEASED.isNull()))
                .execute();
        if (updated == 0) {
            dsl.insertInto(TERMS)
                    .set(T_TENANT, record.tenantId())
                    .set(T_ORDER, orderId)
                    .set(T_SELLER, UuidBytes.toBytes(record.sellerId().uuid()))
                    .set(T_WALLET, UuidBytes.toBytes(record.walletAccountId().uuid()))
                    .set(T_AMOUNT, record.amount().minor())
                    .set(T_UNTIL, until)
                    .set(T_CREATED, stamp)
                    .execute();
        }
    }

    @Override
    public Money heldFor(long tenantId, PublicId walletAccountId) {
        Long minor = dsl.select(org.jooq.impl.DSL.sum(T_AMOUNT)).from(TERMS)
                .where(T_TENANT.eq(tenantId)
                        .and(T_WALLET.eq(UuidBytes.toBytes(walletAccountId.uuid())))
                        .and(T_RELEASED.isNull()))
                .fetchOne(0, Long.class);
        return Money.ofCnyMinor(minor == null ? 0L : minor);
    }

    @Override
    public java.util.List<HoldRecord> dueOrders(Instant now) {
        LocalDateTime stamp = utcOf(now);
        return dsl.select(T_TENANT, T_ORDER, T_SELLER, T_WALLET, T_AMOUNT, T_UNTIL, T_CREATED).from(TERMS)
                .where(T_RELEASED.isNull().and(T_UNTIL.le(stamp)))
                .fetch(row -> new HoldRecord(
                        row.value1(),
                        PublicId.of(UuidBytes.fromBytes(row.value2())),
                        PublicId.of(UuidBytes.fromBytes(row.value3())),
                        PublicId.of(UuidBytes.fromBytes(row.value4())),
                        Money.ofCnyMinor(row.value5() == null ? 0L : row.value5()),
                        row.value6().toInstant(java.time.ZoneOffset.UTC),
                        row.value7() == null ? null : row.value7().toInstant(java.time.ZoneOffset.UTC)));
    }

    @Override
    public int releaseOne(long tenantId, PublicId orderId, Instant now) {
        return dsl.update(TERMS)
                .set(T_RELEASED, utcOf(now))
                .where(T_TENANT.eq(tenantId)
                        .and(T_ORDER.eq(UuidBytes.toBytes(orderId.uuid())))
                        .and(T_RELEASED.isNull())
                        .and(T_UNTIL.le(utcOf(now))))
                .execute();
    }

    @Override
    public java.util.Map<PublicId, Instant> holdUntilOf(long tenantId, java.util.Collection<PublicId> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.List<byte[]> keys = orderIds.stream().map(id -> UuidBytes.toBytes(id.uuid())).toList();
        java.util.Map<PublicId, Instant> out = new java.util.LinkedHashMap<>();
        dsl.select(T_ORDER, T_UNTIL).from(TERMS)
                .where(T_TENANT.eq(tenantId).and(T_ORDER.in(keys)).and(T_RELEASED.isNull()))
                .fetch(row -> {
                    out.put(PublicId.of(UuidBytes.fromBytes(row.value1())),
                            row.value2().toInstant(java.time.ZoneOffset.UTC));
                    return null;
                });
        return out;
    }

    @Override
    public java.util.Optional<HoldRecord> find(long tenantId, PublicId orderId) {
        // 不过滤 released_at：主键就是 (tenant_id, order_id)，一单最多一行。这一行即"这单放没放过款"
        // 的事实——窗口已经结束（released_at 非空）的单同样放过款，退款该回冲卖家钱包而不是空的担保户。
        return dsl.select(T_TENANT, T_ORDER, T_SELLER, T_WALLET, T_AMOUNT, T_UNTIL, T_CREATED).from(TERMS)
                .where(T_TENANT.eq(tenantId).and(T_ORDER.eq(UuidBytes.toBytes(orderId.uuid()))))
                .fetchOptional(row -> new HoldRecord(
                        row.value1(),
                        PublicId.of(UuidBytes.fromBytes(row.value2())),
                        PublicId.of(UuidBytes.fromBytes(row.value3())),
                        PublicId.of(UuidBytes.fromBytes(row.value4())),
                        Money.ofCnyMinor(row.value5() == null ? 0L : row.value5()),
                        row.value6().toInstant(java.time.ZoneOffset.UTC),
                        row.value7() == null ? null : row.value7().toInstant(java.time.ZoneOffset.UTC)));
    }
}
