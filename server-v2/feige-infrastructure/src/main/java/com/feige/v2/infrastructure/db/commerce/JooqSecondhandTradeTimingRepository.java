package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;
import com.feige.v2.commerce.domain.policy.SecondhandTradeTiming;
import com.feige.v2.commerce.port.SecondhandTradeTimingRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code secondhand_trade_timing} 的 jOOQ 仓储（V182）：二手议价的两个小时数，运营后台自助配置。
 *
 * <p>没配过就是没有行，返回空让调用方回落 {@link SecondhandTradeTiming#DEFAULTS}（24/2）；
 * 读失败必须抛，不能吞成默认值，否则配置故障会悄悄把运营设过的窗口改回代码常量。
 */
public final class JooqSecondhandTradeTimingRepository implements SecondhandTradeTimingRepository {

    private static final Table<?> TERMS = table(name("secondhand_trade_timing"));

    private static final Field<Long> T_TENANT = field(name("secondhand_trade_timing", "tenant_id"), Long.class);
    private static final Field<Integer> T_OFFER =
            field(name("secondhand_trade_timing", "offer_ttl_hours"), Integer.class);
    private static final Field<Integer> T_ACCEPTED =
            field(name("secondhand_trade_timing", "accepted_ttl_hours"), Integer.class);
    private static final Field<Integer> T_REVISION =
            field(name("secondhand_trade_timing", "revision"), Integer.class);
    private static final Field<LocalDateTime> T_UPDATED =
            field(name("secondhand_trade_timing", "updated_at"), LocalDateTime.class);
    private static final Field<byte[]> T_UPDATED_BY =
            field(name("secondhand_trade_timing", "updated_by"), byte[].class);

    /** UTC 写入：MySQL DATETIME(6) 只存时间，时区在写入端统一。 */
    private static LocalDateTime utcOf(Instant instant) {
        return LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    private final DSLContext dsl;

    public JooqSecondhandTradeTimingRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<SecondhandTradeTiming> find(long tenantId) {
        return dsl.select(T_OFFER, T_ACCEPTED).from(TERMS).where(T_TENANT.eq(tenantId))
                .fetchOptional(record -> SecondhandTradeTiming.of(record.get(T_OFFER), record.get(T_ACCEPTED)));
    }

    @Override
    public Optional<Snapshot> findVersioned(long tenantId) {
        return dsl.select(T_OFFER, T_ACCEPTED, T_REVISION).from(TERMS).where(T_TENANT.eq(tenantId))
                .fetchOptional(record -> new Snapshot(SecondhandTradeTiming.of(record.get(T_OFFER), record.get(T_ACCEPTED)),
                        record.get(T_REVISION)));
    }

    @Override
    public boolean saveVersioned(long tenantId, SecondhandTradeTiming timing, PublicId updatedBy,
                                 Instant at, long expectedVersion) {
        Objects.requireNonNull(timing, "timing");
        if (expectedVersion == 0) {
            try {
                dsl.insertInto(TERMS).set(T_TENANT, tenantId).set(T_OFFER, timing.offerTtlHours())
                        .set(T_ACCEPTED, timing.acceptedTtlHours()).set(T_REVISION, 1)
                        .set(T_UPDATED, utcOf(at)).set(T_UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid())).execute();
                return true;
            } catch (RuntimeException ex) {
                if (!CommerceValues.isDuplicateKey(ex)) { throw ex; }
                return false;
            }
        }
        return dsl.update(TERMS).set(T_OFFER, timing.offerTtlHours()).set(T_ACCEPTED, timing.acceptedTtlHours())
                .set(T_REVISION, ((Number) expectedVersion).intValue() + 1)
                .set(T_UPDATED, utcOf(at)).set(T_UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                .where(T_TENANT.eq(tenantId)).and(T_REVISION.eq(((Number) expectedVersion).intValue())).execute() > 0;
    }

    @Override
    public void save(long tenantId, SecondhandTradeTiming timing, PublicId updatedBy, Instant at) {
        Objects.requireNonNull(timing, "timing");
        LocalDateTime stamp = utcOf(at);
        // 一条原子 upsert：首次保存时两个管理员同时按下，update-then-insert 会有一方撞主键变 500。
        dsl.insertInto(TERMS)
                .set(T_TENANT, tenantId)
                .set(T_OFFER, timing.offerTtlHours())
                .set(T_ACCEPTED, timing.acceptedTtlHours())
                .set(T_UPDATED, stamp)
                .set(T_UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                .onDuplicateKeyUpdate()
                .set(T_OFFER, timing.offerTtlHours())
                .set(T_ACCEPTED, timing.acceptedTtlHours())
                .set(T_UPDATED, stamp)
                .set(T_UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                .execute();
    }
}

