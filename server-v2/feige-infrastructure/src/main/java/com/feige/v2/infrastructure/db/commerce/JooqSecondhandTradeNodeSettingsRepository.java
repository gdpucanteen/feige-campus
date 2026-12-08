package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;
import com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings;
import com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code secondhand_trade_node_setting} 的 jOOQ 仓储（V183）：兜底放款等待与仲裁举证窗，运营后台自助配置。
 *
 * <p>没配过就是没有行，返回空让调用方回落 {@link SecondhandTradeNodeSettings#DEFAULTS}（7 天 / 48 小时）；
 * 读失败必须抛，不能吞成默认值，否则配置故障会悄悄把运营设过的节点时限改回代码常量。
 */
public final class JooqSecondhandTradeNodeSettingsRepository implements SecondhandTradeNodeSettingsRepository {

    private static final Table<?> TERMS = table(name("secondhand_trade_node_setting"));

    private static final Field<Long> T_TENANT =
            field(name("secondhand_trade_node_setting", "tenant_id"), Long.class);
    private static final Field<Integer> T_GRACE =
            field(name("secondhand_trade_node_setting", "auto_release_grace_days"), Integer.class);
    private static final Field<Integer> T_EVIDENCE =
            field(name("secondhand_trade_node_setting", "evidence_hours"), Integer.class);
    private static final Field<Integer> T_GIFT_CLAIM =
            field(name("secondhand_trade_node_setting", "gift_claim_hours"), Integer.class);
    private static final Field<Integer> T_CHECKOUT_QUOTE =
            field(name("secondhand_trade_node_setting", "checkout_quote_minutes"), Integer.class);
    private static final Field<Integer> T_REVISION =
            field(name("secondhand_trade_node_setting", "revision"), Integer.class);
    private static final Field<LocalDateTime> T_UPDATED =
            field(name("secondhand_trade_node_setting", "updated_at"), LocalDateTime.class);
    private static final Field<byte[]> T_UPDATED_BY =
            field(name("secondhand_trade_node_setting", "updated_by"), byte[].class);

    /** UTC 写入：MySQL DATETIME(6) 只存时间，时区在写入端统一。 */
    private static LocalDateTime utcOf(Instant instant) {
        return LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    private final DSLContext dsl;

    public JooqSecondhandTradeNodeSettingsRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<SecondhandTradeNodeSettings> find(long tenantId) {
        return dsl.select(T_GRACE, T_EVIDENCE, T_GIFT_CLAIM, T_CHECKOUT_QUOTE).from(TERMS).where(T_TENANT.eq(tenantId))
                .fetchOptional(record ->
                        new SecondhandTradeNodeSettings(record.get(T_GRACE), record.get(T_EVIDENCE),
                                record.get(T_GIFT_CLAIM), record.get(T_CHECKOUT_QUOTE)));
    }

    @Override
    public Optional<Snapshot> findVersioned(long tenantId) {
        return dsl.select(T_GRACE, T_EVIDENCE, T_GIFT_CLAIM, T_CHECKOUT_QUOTE, T_REVISION)
                .from(TERMS).where(T_TENANT.eq(tenantId))
                .fetchOptional(record -> new Snapshot(new SecondhandTradeNodeSettings(record.get(T_GRACE),
                        record.get(T_EVIDENCE), record.get(T_GIFT_CLAIM), record.get(T_CHECKOUT_QUOTE)),
                        record.get(T_REVISION)));
    }

    @Override
    public boolean saveVersioned(long tenantId, SecondhandTradeNodeSettings settings, PublicId updatedBy,
                                 Instant at, long expectedVersion) {
        Objects.requireNonNull(settings, "settings");
        if (expectedVersion == 0) {
            try {
                dsl.insertInto(TERMS).set(T_TENANT, tenantId).set(T_GRACE, settings.autoReleaseGraceDays())
                        .set(T_EVIDENCE, settings.evidenceHours()).set(T_GIFT_CLAIM, settings.giftClaimHours())
                        .set(T_CHECKOUT_QUOTE, settings.checkoutQuoteMinutes())
                        .set(T_REVISION, 1)
                        .set(T_UPDATED, utcOf(at)).set(T_UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid())).execute();
                return true;
            } catch (RuntimeException ex) {
                if (!CommerceValues.isDuplicateKey(ex)) { throw ex; }
                return false;
            }
        }
        return dsl.update(TERMS).set(T_GRACE, settings.autoReleaseGraceDays())
                .set(T_EVIDENCE, settings.evidenceHours()).set(T_GIFT_CLAIM, settings.giftClaimHours())
                .set(T_CHECKOUT_QUOTE, settings.checkoutQuoteMinutes())
                .set(T_REVISION, Math.toIntExact(expectedVersion) + 1)
                .set(T_UPDATED, utcOf(at)).set(T_UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                .where(T_TENANT.eq(tenantId)).and(T_REVISION.eq(Math.toIntExact(expectedVersion))).execute() > 0;
    }

    @Override
    public void save(long tenantId, SecondhandTradeNodeSettings settings, PublicId updatedBy, Instant at) {
        Objects.requireNonNull(settings, "settings");
        LocalDateTime stamp = utcOf(at);
        // 一条原子 upsert：首次保存时两个管理员同时按下，update-then-insert 会有一方撞主键变 500。
        dsl.insertInto(TERMS)
                .set(T_TENANT, tenantId)
                .set(T_GRACE, settings.autoReleaseGraceDays())
                .set(T_EVIDENCE, settings.evidenceHours())
                .set(T_GIFT_CLAIM, settings.giftClaimHours())
                .set(T_CHECKOUT_QUOTE, settings.checkoutQuoteMinutes())
                .set(T_UPDATED, stamp)
                .set(T_UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                .onDuplicateKeyUpdate()
                .set(T_GRACE, settings.autoReleaseGraceDays())
                .set(T_EVIDENCE, settings.evidenceHours())
                .set(T_GIFT_CLAIM, settings.giftClaimHours())
                .set(T_CHECKOUT_QUOTE, settings.checkoutQuoteMinutes())
                .set(T_UPDATED, stamp)
                .set(T_UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                .execute();
    }
}
