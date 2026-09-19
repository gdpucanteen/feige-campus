package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.social.port.IdempotentCommandRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * {@link JooqSocialIdempotentCommandRepository}：PROCEED/IN_FLIGHT/REPLAY 三态、
 * 同键不同体拒绝、complete 的 CAS 与 abandon 的"只释放未完成占位"。
 */
class JooqSocialIdempotentCommandRepositoryTest {

    private static final Field<String> SCOPED_KEY = field(name("scoped_key"), String.class);
    private static final Field<String> REQUEST_HASH = field(name("request_hash"), String.class);
    private static final Field<byte[]> SNAPSHOT = field(name("response_snapshot_ciphertext"), byte[].class);

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final AesGcmCipher CIPHER = new AesGcmCipher(new byte[32]);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSocialIdempotentCommandRepository repository =
            new JooqSocialIdempotentCommandRepository(db.dsl(), CIPHER, TimeProvider.fixed(T0), Duration.ofDays(1));

    @Test
    @DisplayName("start 首插成功返回 PROCEED：键加 social-cmd: 前缀，指纹绑定 操作者|动作")
    void startInsertsReservationAndReturnsProceed() {
        PublicId actor = PublicId.random();

        assertThat(repository.start("actor:comment:key-1", actor, "comment.post")).isEqualTo(
                IdempotentCommandRepository.State.PROCEED);

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("insert into `idempotency_record`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings[0]).isEqualTo("social-cmd:actor:comment:key-1");
        String expectedFingerprint = AesGcmCipher.sha256Hex(
                (actor.value() + "|comment.post").getBytes(StandardCharsets.UTF_8));
        assertThat(bindings[1]).isEqualTo(expectedFingerprint);
        assertThat(bindings[2]).as("占位阶段无结果快照").isNull();
        assertThat(bindings[4]).isEqualTo(LocalDateTime.ofInstant(T0.plus(java.time.Duration.ofDays(1)), ZoneOffset.UTC));
    }

    @Test
    @DisplayName("撞键且无快照 = IN_FLIGHT；有快照 = REPLAY")
    void duplicateKeyClassifiesInFlightAndReplay() {
        PublicId actor = PublicId.random();
        db.enqueueDuplicateKey("PRIMARY");
        db.enqueueRows(new Field<?>[] {REQUEST_HASH, SNAPSHOT},
                new Object[] {fingerprint(actor, "comment.post"), null});
        assertThat(repository.start("k", actor, "comment.post"))
                .isEqualTo(IdempotentCommandRepository.State.IN_FLIGHT);

        byte[] snapshot = CIPHER.encrypt("first-result", "idempotency:social-cmd:k");
        db.enqueueDuplicateKey("PRIMARY");
        db.enqueueRows(new Field<?>[] {REQUEST_HASH, SNAPSHOT},
                new Object[] {fingerprint(actor, "comment.post"), snapshot});
        assertThat(repository.start("k", actor, "comment.post"))
                .isEqualTo(IdempotentCommandRepository.State.REPLAY);
    }

    @Test
    @DisplayName("同键不同体（操作者或动作不同）：IDEMPOTENT_KEY_REUSED，绝不当成重放")
    void sameKeyDifferentFingerprintIsRejected() {
        PublicId actor = PublicId.random();
        db.enqueueDuplicateKey("PRIMARY");
        db.enqueueRows(new Field<?>[] {REQUEST_HASH, SNAPSHOT},
                new Object[] {fingerprint(PublicId.random(), "comment.post"), null});

        try {
            repository.start("k", actor, "comment.post");
            org.assertj.core.api.Assertions.fail("应当拒绝");
        } catch (V2Exception error) {
            assertThat(error.errorCode()).isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED);
        }
    }

    @Test
    @DisplayName("complete：CAS 写首次结果（snapshot IS NULL 谓词），二次 complete 可见失败")
    void completeIsCasOnEmptySnapshot() {
        db.enqueueUpdateCount(1);
        repository.complete("k", "comment:123");
        assertThat(db.wherePart()).contains("`response_snapshot_ciphertext` is null");
        assertThat(db.setPart()).contains("`response_snapshot_ciphertext` = ?");

        db.enqueueUpdateCount(0);
        db.enqueueRows(new Field<?>[] {SNAPSHOT}, new Object[] {new byte[] {1}});
        try {
            repository.complete("k", "comment:123");
            org.assertj.core.api.Assertions.fail("二次 complete 应当拒绝");
        } catch (V2Exception error) {
            assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT);
        }

        db.enqueueUpdateCount(0);
        db.enqueueEmptySelect();
        try {
            repository.complete("k", "comment:123");
            org.assertj.core.api.Assertions.fail("占位不存在应当拒绝");
        } catch (V2Exception error) {
            assertThat(error.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        }
    }

    @Test
    @DisplayName("abandon：只删除未写结果的占位（DELETE WHERE snapshot IS NULL）")
    void abandonOnlyReleasesUnfinishedPlaceholders() {
        repository.abandon("k");
        assertThat(db.last().normalised()).startsWith("delete from `idempotency_record`");
        assertThat(db.wherePart()).contains("`response_snapshot_ciphertext` is null");
    }

    @Test
    @DisplayName("existingResult：解密首次结果；无行或未完成返回 empty")
    void existingResultDecryptsSnapshot() {
        db.enqueueRows(new Field<?>[] {SNAPSHOT},
                new Object[] {CIPHER.encrypt("comment:123", "idempotency:social-cmd:k")});
        assertThat(repository.existingResult("k")).contains("comment:123");

        db.enqueueEmptySelect();
        assertThat(repository.existingResult("k")).isEmpty();
    }

    private static String fingerprint(PublicId actor, String action) {
        return AesGcmCipher.sha256Hex((actor.value() + "|" + action).getBytes(StandardCharsets.UTF_8));
    }
}
