package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdSlot;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqAdSlotRepository} 的语句形状断言：CAS 落 id+tenant+version、PRIMARY 冲突翻译。
 * 读者侧"在投素材三段谓词"读取与曝光累加（V-12）已按休眠面删除，不在本测试范围。
 */
class JooqAdSlotRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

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
