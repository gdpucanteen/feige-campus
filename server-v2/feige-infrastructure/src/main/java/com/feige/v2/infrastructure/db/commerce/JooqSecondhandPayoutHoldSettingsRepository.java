package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;
import com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings;
import com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code secondhand_payout_hold_settings} 的 jOOQ 仓储（V173）：售后冻结天数，运营后台自助配置。
 *
 * <p>没配过就是没有行，返回空让调用方回落 {@link SecondhandPayoutHoldSettings#DEFAULTS}（1 天）；
 * 读失败必须抛，不能吞成默认值，否则配置故障会悄悄把冻结窗口改成 1 天。
 */
public final class JooqSecondhandPayoutHoldSettingsRepository implements SecondhandPayoutHoldSettingsRepository {

    private static final Table<?> TERMS = table(name("secondhand_payout_hold_settings"));

    private static final Field<Long> T_TENANT = field(name("secondhand_payout_hold_settings", "tenant_id"),
            Long.class);
    private static final Field<Integer> T_DAYS = field(name("secondhand_payout_hold_settings", "hold_days"),
            Integer.class);
    private static final Field<Integer> T_REVISION =
            field(name("secondhand_payout_hold_settings", "revision"), Integer.class);
    private static final Field<LocalDateTime> T_UPDATED = field(name("secondhand_payout_hold_settings", "updated_at"),
            LocalDateTime.class);
    private static final Field<byte[]> T_UPDATED_BY = field(name("secondhand_payout_hold_settings", "updated_by"),
            byte[].class);

    /** UTC 写入：MySQL DATETIME(6) 只存时间，时区在写入端统一。 */
    private static LocalDateTime utcOf(Instant instant) {
        return LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    private final DSLContext dsl;

    public JooqSecondhandPayoutHoldSettingsRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<SecondhandPayoutHoldSettings> find(long tenantId) {
        return dsl.select(T_DAYS).from(TERMS).where(T_TENANT.eq(tenantId))
                .fetchOptional(record -> SecondhandPayoutHoldSettings.of(record.get(T_DAYS)));
    }

    @Override
    public Optional<Snapshot> findVersioned(long tenantId) {
        return dsl.select(T_DAYS, T_REVISION).from(TERMS).where(T_TENANT.eq(tenantId))
                .fetchOptional(record -> new Snapshot(SecondhandPayoutHoldSettings.of(record.get(T_DAYS)), record.get(T_REVISION)));
    }

    @Override
    public boolean saveVersioned(long tenantId, SecondhandPayoutHoldSettings settings, PublicId updatedBy,
                                 Instant at, long expectedVersion) {
        Objects.requireNonNull(settings, "settings");
        if (expectedVersion == 0) {
            try {
                dsl.insertInto(TERMS).set(T_TENANT, tenantId).set(T_DAYS, settings.holdDays()).set(T_REVISION, 1)
                        .set(T_UPDATED, utcOf(at)).set(T_UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid())).execute();
                return true;
            } catch (RuntimeException ex) {
                if (!CommerceValues.isDuplicateKey(ex)) { throw ex; }
                return false;
            }
        }
        return dsl.update(TERMS).set(T_DAYS, settings.holdDays()).set(T_REVISION, Math.toIntExact(expectedVersion) + 1)
                .set(T_UPDATED, utcOf(at)).set(T_UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                .where(T_TENANT.eq(tenantId)).and(T_REVISION.eq(Math.toIntExact(expectedVersion))).execute() > 0;
    }

    @Override
    public void save(long tenantId, SecondhandPayoutHoldSettings settings, PublicId updatedBy, Instant at) {
        Objects.requireNonNull(settings, "settings");
        LocalDateTime stamp = utcOf(at);
        // 一条原子 upsert：首次保存时两个管理员同时按下，update-then-insert 会有一方撞主键变 500。
        dsl.insertInto(TERMS)
                .set(T_TENANT, tenantId)
                .set(T_DAYS, settings.holdDays())
                .set(T_UPDATED, stamp)
                .set(T_UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                .onDuplicateKeyUpdate()
                .set(T_DAYS, settings.holdDays())
                .set(T_UPDATED, stamp)
                .set(T_UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                .execute();
    }
}
