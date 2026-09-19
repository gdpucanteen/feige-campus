package com.feige.v2.infrastructure.db.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@link JooqIdempotentCommandRepository} 的关键断言：同键同请求体重放返回首次记录、
 * 同键不同请求体必须 IDEMPOTENT_KEY_REUSED、abandon 只撤销未完成的占有。
 */
class JooqIdempotentCommandRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Field<?>[] COLUMNS = columns("scoped_key", "request_hash", "actor_id",
            "request_digest_ciphertext", "response_snapshot_ciphertext", "created_at", "completed_at",
            "expires_at");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    private final JooqIdempotentCommandRepository repository =
            new JooqIdempotentCommandRepository(db.dsl(), cipher, Duration.ofDays(7));

    private static final String SCOPED = "01234567-89ab-cdef-0123-456789abcdef:create-refund:key-12345678";

    @Test
    @DisplayName("reserve 首次：写 request_hash（SHA-256）+ 指纹原文密文，返回 createdThisCall=true")
    void reserveFirstCallClaimsSlot() {
        PublicId actorId = PublicId.random();

        var record = repository.reserve(SCOPED, actorId, "order-1|CNY:100|null", T0);

        assertThat(record.createdThisCall()).isTrue();
        assertThat(db.lastBindings()).as("指纹原文不得明文落列").doesNotContain("order-1|CNY:100|null");
        byte[] sealed = (byte[]) db.lastBindings()[3];
        assertThat(cipher.decryptToText(sealed, "money:idempotency:" + SCOPED + ":digest"))
                .isEqualTo("order-1|CNY:100|null");
    }

    @Test
    @DisplayName("reserve 重放：同请求体回读既有记录（createdThisCall=false），指纹可原样还原")
    void reserveReplayReturnsStoredRecord() {
        byte[] sealed = cipher.encrypt("order-1|CNY:100|null", "money:idempotency:" + SCOPED + ":digest");
        db.enqueueDuplicateKey("PRIMARY");
        db.enqueueRows(COLUMNS, new Object[] {SCOPED, JooqIdempotentCommandRepository.sha256Hex(
                "order-1|CNY:100|null"), UuidBytes.toBytes(PublicId.random().uuid()), sealed, null,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), null,
                java.time.LocalDateTime.ofInstant(T0.plus(Duration.ofDays(7)), java.time.ZoneOffset.UTC)});

        var record = repository.reserve(SCOPED, PublicId.random(), "order-1|CNY:100|null", T0);

        assertThat(record.createdThisCall()).isFalse();
        assertThat(record.requestDigest()).as("重放记录必须能参与 requireSameRequest 一致性校验")
                .isEqualTo("order-1|CNY:100|null");
        assertThat(record.completed()).isFalse();
    }

    @Test
    @DisplayName("reserve 复用：同键不同请求体必须 IDEMPOTENT_KEY_REUSED（防换金额攻击）")
    void reserveWithDifferentDigestIsRejected() {
        db.enqueueDuplicateKey("PRIMARY");
        db.enqueueRows(COLUMNS, new Object[] {SCOPED, JooqIdempotentCommandRepository.sha256Hex(
                "order-1|CNY:100|null"), null, null, null,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), null,
                java.time.LocalDateTime.ofInstant(T0.plus(Duration.ofDays(7)), java.time.ZoneOffset.UTC)});

        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.reserve(SCOPED, PublicId.random(), "order-1|CNY:1|null", T0), V2Exception.class);

        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED);
    }

    @Test
    @DisplayName("complete：结果引用以密文落 snapshot 列 + completed_at，更新限定未完成行")
    void completeWritesResultReferenceOnce() {
        PublicId refundId = PublicId.random();
        db.enqueueRows(COLUMNS, inFlightRow());
        db.enqueueUpdateCount(1);
        db.enqueueRows(COLUMNS, completedRow(refundId));

        var record = repository.complete(SCOPED, refundId.value(), T0.plusSeconds(30));

        assertThat(record.completed()).isTrue();
        RecordingDatabase.Executed update = db.executed().stream()
                .filter(statement -> statement.normalised().startsWith("update"))
                .findFirst().orElseThrow();
        assertThat(update.sql()).containsIgnoringCase("`completed_at` = ?");
        assertThat(update.wherePart()).as("并发完成只有一次生效").contains("`completed_at` is null");
    }

    @Test
    @DisplayName("abandon 的 WHERE 必须限定 completed_at IS NULL：已落资金事实的占位绝不撤销")
    void abandonOnlyClearsIncompleteSlot() {
        repository.abandon(SCOPED);

        assertThat(db.lastSql()).containsIgnoringCase("delete from `idempotency_record`");
        assertThat(db.wherePart()).contains("`completed_at` is null");
    }

    @Test
    @DisplayName("过期接管：占有未完成且 expires_at 已过 → 删除重占，本次调用成为占有者而不是永远 REPLAY")
    void expiredUncompletedRowIsTakenOver() {
        String digest = "order-1|CNY:100|null";
        db.enqueueDuplicateKey("PRIMARY");
        // 判重的 FOR UPDATE 回读：未完成、保留期（7 天）已过的遗留行。
        db.enqueueRows(COLUMNS, inFlightRow(digest, java.time.LocalDateTime.ofInstant(T0.minusSeconds(1),
                java.time.ZoneOffset.UTC)));

        var record = repository.reserve(SCOPED, PublicId.random(), digest, T0);

        assertThat(record.createdThisCall()).as("接管后本次调用就是占有者").isTrue();
        RecordingDatabase.Executed delete = db.executed().stream()
                .filter(statement -> statement.normalised().startsWith("delete"))
                .findFirst().orElseThrow();
        assertThat(delete.wherePart()).as("接管只清除未完成的占有").contains("`completed_at` is null");
    }

    private Object[] inFlightRow() {
        return inFlightRow("d", java.time.LocalDateTime.ofInstant(T0.plus(Duration.ofDays(7)),
                java.time.ZoneOffset.UTC));
    }

    private Object[] inFlightRow(String digest, java.time.LocalDateTime expiresAt) {
        return new Object[] {SCOPED, JooqIdempotentCommandRepository.sha256Hex(digest), null, null, null,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), null, expiresAt};
    }

    private Object[] completedRow(PublicId refundId) {
        byte[] snapshot = cipher.encrypt(refundId.value(), "money:idempotency:" + SCOPED + ":result");
        return new Object[] {SCOPED, JooqIdempotentCommandRepository.sha256Hex("d"), null, null, snapshot,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC),
                java.time.LocalDateTime.ofInstant(T0.plusSeconds(30), java.time.ZoneOffset.UTC),
                java.time.LocalDateTime.ofInstant(T0.plus(Duration.ofDays(7)), java.time.ZoneOffset.UTC)};
    }

    private static Field<?>[] columns(String... names) {
        return Arrays.stream(names).map(name -> field(name(name), Object.class)).toArray(Field<?>[]::new);
    }
}
