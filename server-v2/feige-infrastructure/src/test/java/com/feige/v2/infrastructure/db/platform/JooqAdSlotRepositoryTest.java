package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Function;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdSlot;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqAdSlotRepository} 的语句形状断言：在投素材三段谓词（时间窗 + 状态 + 投放位）、
 * CAS 落 id+tenant+version、素材密文 roundtrip。曝光累加不在本仓储（端口划给 stats_counter）。
 */
class JooqAdSlotRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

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

    private static final Field<?>[] ROW = {ID, TENANT_ID, PLACEMENT, CREATIVE, TARGET_URL, START_AT,
            END_AT, IMPRESSIONS_CAP, STATE, VERSION};

    private static final Function<String, byte[]> BYTES =
            text -> text == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(text);

    private RecordingDatabase db;
    private AesGcmCipher cipher;
    private JooqAdSlotRepository repository;
    private PublicId slotId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        cipher = new AesGcmCipher(key);
        repository = new JooqAdSlotRepository(db.dsl(), cipher);
        slotId = PublicId.random();
    }

    private AdSlot active() {
        return AdSlot.draft(slotId, 7L, "HOME_BANNER", "素材文案", "https://campus.example.com/promo",
                T0, T0.plusSeconds(3600), 1000L).activate();
    }

    private Object[] row(AdSlot slot) {
        return new Object[] {BYTES.apply(slot.id().value()), slot.tenantId(), slot.placement(),
                slot.creative() == null ? null
                        : cipher.encrypt(slot.creative(), "ad_slot:" + slotId.value() + ":creative"),
                slot.targetUrl(), UTC_T0,
                LocalDateTime.ofInstant(slot.endAt(), ZoneOffset.UTC), slot.impressionsCap(),
                slot.state(), slot.version()};
    }

    @Test
    @DisplayName("listLive：tenant + placement + ACTIVE + start_at ≤ now < end_at；素材密文解回")
    void listLivePredicates() {
        db.enqueueRows(ROW, row(active()));

        var slots = repository.listLive(7L, "HOME_BANNER", T0.plusSeconds(60), 5);

        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`placement` = ?")
                .contains("`state` = ?").contains("`start_at`").contains("`end_at`");
        assertThat(slots).hasSize(1);
        assertThat(slots.get(0).creative()).isEqualTo("素材文案");
    }

    @Test
    @DisplayName("update：CAS 在 id+tenant+version；0 行 = 并发修改失败重读")
    void updateCas() {
        // 版本链：draft=1 → activate=2 → pause=3；CAS 期望值是载人时的 2。
        AdSlot paused = active().pause();

        assertThat(repository.update(paused, 2L)).isTrue();
        assertThat(db.setPart()).contains("`state` = ?").contains("`version` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?")
                .contains("`version` = ?");

        db.enqueueUpdateCount(0);
        assertThat(repository.update(paused, 2L)).isFalse();
    }

    @Test
    @DisplayName("findByPlacementAndId：租户 + 投放位 + id 三段谓词")
    void findByPlacementAndId() {
        db.enqueueRows(ROW, row(active()));

        assertThat(repository.findByPlacementAndId(7L, "HOME_BANNER", slotId)).isPresent();
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`placement` = ?")
                .contains("`id` = ?");
    }

    @Test
    @DisplayName("insert：PRIMARY 冲突照抛 CONFLICT 而不是翻译成已存在")
    void insertConflict() {
        assertThat(repository.insert(active())).isTrue();
        assertThat(db.lastBindings()).contains("HOME_BANNER", "ACTIVE");

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.insert(active()))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }
}
