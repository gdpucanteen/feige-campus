package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.WeightPriceTier;
import com.feige.v2.commerce.port.SecondhandErrandPricingRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_secondhand_pricing_settings} + {@code errand_secondhand_weight_tier} 的 jOOQ 仓储（V164）。
 *
 * <p>写路径是"整份覆盖"：删掉该租户全部档位再按新表插入，避免出现删两档、留旧档的半新半旧状态；
 * 两次写在同一事务里，中途失败整体回滚（调用方负责事务边界）。
 *
 * <p>设置行缺失但档位表有行（手工改库的脏数据）按"有档位即生效"读，缺的开关取缺省值：
 * 宁可让价目表生效，也不要因为一行设置缺失把整张表静默忽略掉。
 */
public final class JooqSecondhandErrandPricingRepository implements SecondhandErrandPricingRepository {

    private static final Table<?> SETTINGS = table(name("errand_secondhand_pricing_settings"));
    private static final Table<?> TIERS = table(name("errand_secondhand_weight_tier"));

    private static final Field<Long> S_TENANT = field(name("errand_secondhand_pricing_settings", "tenant_id"), Long.class);
    private static final Field<Boolean> S_ENABLED =
            field(name("errand_secondhand_pricing_settings", "enabled"), Boolean.class);
    private static final Field<String> S_DEFAULT_BEARER =
            field(name("errand_secondhand_pricing_settings", "default_fee_bearer"), String.class);
    private static final Field<Integer> S_REVISION =
            field(name("errand_secondhand_pricing_settings", "revision"), Integer.class);
    private static final Field<LocalDateTime> S_UPDATED_AT =
            field(name("errand_secondhand_pricing_settings", "updated_at"), LocalDateTime.class);
    private static final Field<byte[]> S_UPDATED_BY =
            field(name("errand_secondhand_pricing_settings", "updated_by"), byte[].class);

    private static final Field<Long> T_TENANT = field(name("errand_secondhand_weight_tier", "tenant_id"), Long.class);
    private static final Field<Integer> T_NO = field(name("errand_secondhand_weight_tier", "tier_no"), Integer.class);
    private static final Field<Integer> T_MAX_WEIGHT =
            field(name("errand_secondhand_weight_tier", "max_weight_grams"), Integer.class);
    private static final Field<Long> T_FEE =
            field(name("errand_secondhand_weight_tier", "fee_minor"), Long.class);
    private static final Field<LocalDateTime> T_UPDATED_AT =
            field(name("errand_secondhand_weight_tier", "updated_at"), LocalDateTime.class);
    private static final Field<byte[]> T_UPDATED_BY =
            field(name("errand_secondhand_weight_tier", "updated_by"), byte[].class);

    private final DSLContext dsl;

    public JooqSecondhandErrandPricingRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<Stored> find(long tenantId) {
        if (tenantId <= 0) {
            return Optional.empty();
        }
        List<WeightPriceTier> tiers = dsl.select(T_NO, T_MAX_WEIGHT, T_FEE)
                .from(TIERS)
                .where(T_TENANT.eq(tenantId))
                .orderBy(T_NO.asc())
                .fetch(record -> new WeightPriceTier(
                        record.get(T_NO) == null ? 0 : record.get(T_NO),
                        record.get(T_MAX_WEIGHT) == null ? 0 : record.get(T_MAX_WEIGHT),
                        Money.ofCnyMinor(record.get(T_FEE) == null ? 0L : record.get(T_FEE))));
        Optional<? extends Record> settings = dsl.select(S_ENABLED, S_DEFAULT_BEARER, S_REVISION,
                        S_UPDATED_AT, S_UPDATED_BY)
                .from(SETTINGS)
                .where(S_TENANT.eq(tenantId))
                .fetchOptional();
        if (tiers.isEmpty() && settings.isEmpty()) {
            return Optional.empty();
        }
        boolean enabled = settings.map(row -> Boolean.TRUE.equals(row.get(S_ENABLED))).orElse(
                SecondhandErrandPricing.DEFAULTS.enabled());
        FeeBearer bearer = settings
                .map(row -> FeeBearer.parseOrThrow(row.get(S_DEFAULT_BEARER),
                        SecondhandErrandPricing.DEFAULTS.defaultFeeBearer()))
                .orElse(SecondhandErrandPricing.DEFAULTS.defaultFeeBearer());
        int revision = settings.map(row -> row.get(S_REVISION) == null ? 1 : row.get(S_REVISION)).orElse(-1);
        Instant updatedAt = settings.map(row -> instantOf(row.get(S_UPDATED_AT))).orElse(Instant.EPOCH);
        PublicId updatedBy = settings
                .map(row -> row.get(S_UPDATED_BY) == null
                        ? null
                        : PublicId.of(UuidBytes.fromBytes(row.get(S_UPDATED_BY))))
                .orElse(null);
        return Optional.of(new Stored(
                new SecondhandErrandPricing(tiers, enabled, bearer),
                revision, updatedAt, updatedBy));
    }

    @Override
    public boolean upsertVersioned(long tenantId, Stored stored, long expectedVersion) {
        Objects.requireNonNull(stored, "stored");
        return dsl.transactionResult(configuration -> {
            DSLContext tx = configuration.dsl();
            int updated;
            if (expectedVersion == 0) {
                try {
                    tx.insertInto(SETTINGS).set(S_TENANT, tenantId).set(S_ENABLED, stored.pricing().enabled())
                            .set(S_DEFAULT_BEARER, stored.pricing().defaultFeeBearer().name()).set(S_REVISION, 1)
                            .set(S_UPDATED_AT, utc(stored.updatedAt()))
                            .set(S_UPDATED_BY, UuidBytes.toBytes(stored.updatedBy().uuid())).execute();
                    updated = 1;
                } catch (RuntimeException ex) {
                    if (!CommerceValues.isDuplicateKey(ex)) { throw ex; }
                    return false;
                }
            } else {
                updated = tx.update(SETTINGS).set(S_ENABLED, stored.pricing().enabled())
                        .set(S_DEFAULT_BEARER, stored.pricing().defaultFeeBearer().name())
                        .set(S_REVISION, Math.toIntExact(expectedVersion) + 1)
                        .set(S_UPDATED_AT, utc(stored.updatedAt()))
                        .set(S_UPDATED_BY, UuidBytes.toBytes(stored.updatedBy().uuid()))
                        .where(S_TENANT.eq(tenantId)).and(S_REVISION.eq(Math.toIntExact(expectedVersion))).execute();
                if (updated == 0) { return false; }
            }
            tx.deleteFrom(TIERS).where(T_TENANT.eq(tenantId)).execute();
            for (WeightPriceTier tier : stored.pricing().tiers()) {
                tx.insertInto(TIERS).set(T_TENANT, tenantId).set(T_NO, tier.tierNo())
                        .set(T_MAX_WEIGHT, tier.maxWeightGrams()).set(T_FEE, tier.fee().minor())
                        .set(T_UPDATED_AT, utc(stored.updatedAt()))
                        .set(T_UPDATED_BY, UuidBytes.toBytes(stored.updatedBy().uuid())).execute();
            }
            return true;
        });
    }

    @Override
    public void upsert(long tenantId, Stored stored) {
        Objects.requireNonNull(stored, "stored");
        if (tenantId <= 0) {
            throw com.feige.v2.kernel.error.ErrorCode.TENANT_CONTEXT_MISSING.of("跑腿计价行缺少租户归属");
        }
        SecondhandErrandPricing pricing = stored.pricing();
        LocalDateTime at = utc(stored.updatedAt());
        byte[] actor = stored.updatedBy() == null ? null : UuidBytes.toBytes(stored.updatedBy().uuid());

        int updated = dsl.update(SETTINGS)
                .set(S_ENABLED, pricing.enabled())
                .set(S_DEFAULT_BEARER, pricing.defaultFeeBearer().name())
                .set(S_REVISION, stored.revision())
                .set(S_UPDATED_AT, at)
                .set(S_UPDATED_BY, actor)
                .where(S_TENANT.eq(tenantId))
                .execute();
        if (updated == 0) {
            dsl.insertInto(SETTINGS)
                    .set(S_TENANT, tenantId)
                    .set(S_ENABLED, pricing.enabled())
                    .set(S_DEFAULT_BEARER, pricing.defaultFeeBearer().name())
                        .set(S_REVISION, stored.revision())
                    .set(S_UPDATED_AT, at)
                    .set(S_UPDATED_BY, actor)
                    .execute();
        }

        // 档位整份替换：先清空，再按新表插入（同事务，失败整体回滚）。
        dsl.deleteFrom(TIERS).where(T_TENANT.eq(tenantId)).execute();
        List<WeightPriceTier> tiers = new ArrayList<>(pricing.tiers());
        for (WeightPriceTier tier : tiers) {
            dsl.insertInto(TIERS)
                    .set(T_TENANT, tenantId)
                    .set(T_NO, tier.tierNo())
                    .set(T_MAX_WEIGHT, tier.maxWeightGrams())
                    .set(T_FEE, tier.fee().minor())
                    .set(T_UPDATED_AT, at)
                    .set(T_UPDATED_BY, actor)
                    .execute();
        }
    }

    private static Instant instantOf(LocalDateTime value) {
        return value == null ? Instant.EPOCH : value.toInstant(ZoneOffset.UTC);
    }
}
