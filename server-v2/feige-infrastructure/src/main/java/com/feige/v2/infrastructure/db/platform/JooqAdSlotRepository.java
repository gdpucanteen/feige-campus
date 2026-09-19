package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdSlot;
import com.feige.v2.platform.port.AdSlotRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code ad_slot} 的 jOOQ 仓储（V7）。
 *
 * <p>投放位曝光计数不在这里累加：端口契约把计数读模型划给 {@code stats_counter}
 * （经 {@code StatsCounterGateway}），本类只提供在投素材读取与状态 CAS，
 * 因此表上的 {@code impressions_cap} 只是配置事实，不存在"读改写曝光数"的路径。
 * 素材密文 {@code creative_ciphertext} 可空（纯跳转位可以没有素材图）。
 */
public final class JooqAdSlotRepository implements AdSlotRepository {

    private static final Table<?> AD_SLOT = table(name("ad_slot"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> PLACEMENT = field(name("placement"), String.class);
    private static final Field<byte[]> CREATIVE = field(name("creative_ciphertext"), byte[].class);
    private static final Field<String> TARGET_URL = field(name("target_url"), String.class);
    private static final Field<LocalDateTime> START_AT = field(name("start_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> END_AT = field(name("end_at"), LocalDateTime.class);
    private static final Field<Long> IMPRESSIONS_CAP = field(name("impressions_cap"), Long.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, PLACEMENT, CREATIVE, TARGET_URL,
            START_AT, END_AT, IMPRESSIONS_CAP, STATE, VERSION};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqAdSlotRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public boolean insert(AdSlot slot) {
        Objects.requireNonNull(slot, "slot");
        try {
            dsl.insertInto(AD_SLOT)
                    .set(ID, bytes(slot.id()))
                    .set(TENANT_ID, slot.tenantId())
                    .set(PLACEMENT, slot.placement())
                    .set(CREATIVE, slot.creative() == null ? null
                            : cipher.encrypt(slot.creative(), aad(slot.id())))
                    .set(TARGET_URL, slot.targetUrl())
                    .set(START_AT, utc(slot.startAt()))
                    .set(END_AT, utc(slot.endAt()))
                    .set(IMPRESSIONS_CAP, slot.impressionsCap())
                    .set(STATE, slot.state())
                    .set(VERSION, slot.version())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            throw ErrorCode.CONFLICT.of("投放位 id 冲突: " + duplicateKeyDetail(ex));
        }
        return true;
    }

    @Override
    public Optional<AdSlot> findById(PublicId id) {
        return dsl.select(COLUMNS)
                .from(AD_SLOT)
                .where(ID.eq(bytes(id)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public boolean update(AdSlot slot, long expectedVersion) {
        Objects.requireNonNull(slot, "slot");
        requireNextVersion(slot.version(), expectedVersion + 1, "AdSlot", slot.id());
        return dsl.update(AD_SLOT)
                .set(PLACEMENT, slot.placement())
                .set(CREATIVE, slot.creative() == null ? null
                        : cipher.encrypt(slot.creative(), aad(slot.id())))
                .set(TARGET_URL, slot.targetUrl())
                .set(START_AT, utc(slot.startAt()))
                .set(END_AT, utc(slot.endAt()))
                .set(IMPRESSIONS_CAP, slot.impressionsCap())
                .set(STATE, slot.state())
                .set(VERSION, slot.version())
                .where(ID.eq(bytes(slot.id())))
                .and(TENANT_ID.eq(slot.tenantId()))
                .and(VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public List<AdSlot> listLive(long tenantId, String placement, Instant now, int limit) {
        Objects.requireNonNull(now, "now");
        return dsl.select(COLUMNS)
                .from(AD_SLOT)
                .where(TENANT_ID.eq(tenantId))
                .and(PLACEMENT.eq(placement))
                .and(STATE.eq(AdSlot.ACTIVE))
                .and(START_AT.le(utc(now)))
                .and(END_AT.gt(utc(now)))
                .orderBy(START_AT)
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public Optional<AdSlot> findByPlacementAndId(long tenantId, String placement, PublicId id) {
        return dsl.select(COLUMNS)
                .from(AD_SLOT)
                .where(TENANT_ID.eq(tenantId))
                .and(PLACEMENT.eq(placement))
                .and(ID.eq(bytes(id)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private AdSlot map(Record row) {
        PublicId slotId = requireColumn(id(row.get(ID)), "id", "AdSlot", null);
        byte[] creative = row.get(CREATIVE);
        return new AdSlot(slotId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "AdSlot", slotId),
                requireColumn(row.get(PLACEMENT), "placement", "AdSlot", slotId),
                creative == null ? null
                        : new String(cipher.decrypt(creative, aad(slotId)), StandardCharsets.UTF_8),
                row.get(TARGET_URL),
                requireInstant(row.get(START_AT), "start_at", "AdSlot", slotId),
                requireInstant(row.get(END_AT), "end_at", "AdSlot", slotId),
                row.get(IMPRESSIONS_CAP),
                requireColumn(row.get(STATE), "state", "AdSlot", slotId),
                requireColumn(row.get(VERSION), "version", "AdSlot", slotId));
    }

    private static String aad(PublicId id) {
        return "ad_slot:" + id.value() + ":creative";
    }
}
