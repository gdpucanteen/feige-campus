package com.feige.v2.infrastructure.db.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.port.IdempotentCommandRepository.State;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * {@link JooqContentIdempotentCommandRepository} 的状态机断言（照 identity 已真库验证的
 * tryReserve 语义）：start 靠唯一索引判定 PROCEED/IN_FLIGHT/REPLAY、complete 只写一次、
 * abandon 只释放未完成占位。
 */
class JooqContentIdempotentCommandRepositoryTest {

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-09-18T08:00:00Z");
    private static final Duration RETENTION = Duration.ofDays(1);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    private final JooqContentIdempotentCommandRepository repository =
            new JooqContentIdempotentCommandRepository(db.dsl(), cipher, TimeProvider.fixed(T0), RETENTION);

    @Test
    @DisplayName("start 首次：PROCEED，普通 INSERT 绑 scoped_key/request_hash/空快照/时刻")
    void startProceedsOnFirstInsert() {
        State state = repository.start("7:publish:abc", PublicId.random(), "publish");

        assertThat(state).isEqualTo(State.PROCEED);
        RecordingDatabase.Executed insert = db.last();
        assertThat(insert.sql()).containsIgnoringCase("insert into `idempotency_record`");
        assertThat(insert.sql()).doesNotContainIgnoringCase("ignore").doesNotContainIgnoringCase("duplicate");
        assertThat(insert.bindings()[0]).isEqualTo("7:publish:abc");
        String hash = (String) insert.bindings()[1];
        assertThat(hash).hasSize(64).matches("[0-9a-f]+");
        assertThat(insert.bindings()[2]).isNull();
        assertThat(insert.bindings()[3]).isEqualTo(java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC));
        assertThat(insert.bindings()[4]).isEqualTo(java.time.LocalDateTime.ofInstant(T0.plus(RETENTION),
                java.time.ZoneOffset.UTC));
    }

    @Test
    @DisplayName("start 冲突 + 快照为空 → IN_FLIGHT（同键仍在执行，客户端退避）")
    void startConflictingInFlight() {
        db.enqueueDuplicateKey("PRIMARY");

        assertThat(repository.start("7:publish:abc", PublicId.random(), "publish")).isEqualTo(State.IN_FLIGHT);

        assertThat(db.lastSql()).containsIgnoringCase("select").containsIgnoringCase("response_snapshot_ciphertext");
    }

    @Test
    @DisplayName("start 冲突 + 快照非空 → REPLAY（同键已完成）")
    void startConflictingReplay() {
        db.enqueueDuplicateKey("PRIMARY");
        Field<byte[]> snapshot = DSL.field(DSL.name("idempotency_record", "response_snapshot_ciphertext"),
                byte[].class);
        db.enqueueRows(new Field<?>[] {snapshot}, new Object[] {"done".getBytes(StandardCharsets.UTF_8)});

        assertThat(repository.start("7:publish:abc", PublicId.random(), "publish")).isEqualTo(State.REPLAY);
    }

    @Test
    @DisplayName("start 的非唯一键失败照抛：连接断掉不能被当成幂等重放或 IN_FLIGHT")
    void startRethrowsNonDuplicateFailures() {
        RuntimeException realBug = new IllegalStateException("connection closed");
        db.enqueueFailure(realBug);

        RuntimeException propagated = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.start("7:publish:abc", PublicId.random(), "publish"),
                IllegalStateException.class);

        assertThat(propagated).isSameAs(realBug);
    }

    @Test
    @DisplayName("complete：CAS 落在 response_snapshot_ciphertext IS NULL，结果密文按 scoped key 的 AAD 绑定")
    void completeWritesSnapshotOnce() {
        db.enqueueUpdateCount(1);

        repository.complete("7:publish:abc", "content/01991306-7c39-7000-8000-0000000000a1");

        assertThat(db.wherePart()).contains("`scoped_key` = ?")
                .contains("`response_snapshot_ciphertext` is null");
        byte[] snapshot = (byte[]) db.lastBindings()[0];
        assertThat(cipher.decryptToText(snapshot, "idempotency:7:publish:abc"))
                .isEqualTo("content/01991306-7c39-7000-8000-0000000000a1");
    }

    @Test
    @DisplayName("complete 0 行：占位在 → CONFLICT（首次结果不可覆盖）；占位不在 → RESOURCE_NOT_FOUND")
    void completeZeroRowsClassified() {
        db.enqueueUpdateCount(0);
        db.enqueueExists(true);
        V2Exception conflict = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.complete("7:publish:abc", "ref"), V2Exception.class);
        assertThat(conflict).isNotNull();
        assertThat(conflict.errorCode()).isEqualTo(ErrorCode.CONFLICT);

        db.enqueueUpdateCount(0);
        db.enqueueExists(false);
        V2Exception missing = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.complete("7:publish:abc", "ref"), V2Exception.class);
        assertThat(missing).isNotNull();
        assertThat(missing.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("abandon：只删除快照仍为 NULL 的占位，已完成结果不可被释放")
    void abandonReleasesOnlyUnfinished() {
        repository.abandon("7:publish:abc");

        assertThat(db.lastSql()).containsIgnoringCase("delete from `idempotency_record`");
        assertThat(db.wherePart()).contains("`scoped_key` = ?")
                .contains("`response_snapshot_ciphertext` is null");
    }

    @Test
    @DisplayName("existingResult：快照密文按 AAD 解回首次结果；无快照 → empty")
    void existingResultRoundTrip() {
        Field<byte[]> snapshot = DSL.field(DSL.name("idempotency_record", "response_snapshot_ciphertext"),
                byte[].class);
        db.enqueueRows(new Field<?>[] {snapshot},
                new Object[] {cipher.encrypt("first-result", "idempotency:7:publish:abc")});

        Optional<String> result = repository.existingResult("7:publish:abc");

        assertThat(result).contains("first-result");

        db.enqueueRows(new Field<?>[] {snapshot}, new Object[] {null});
        assertThat(repository.existingResult("7:publish:abc")).isEmpty();
    }

    @Test
    @DisplayName("purgeExpired：按 expires_at < now 清理，供 worker 回收保留期")
    void purgeExpiredByThreshold() {
        db.enqueueUpdateCount(2);

        assertThat(repository.purgeExpired(T0)).isEqualTo(2);
        assertThat(db.wherePart()).contains("`expires_at` < ?");
    }

    @Test
    @DisplayName("start 的 actorId 参与请求指纹：同键不同操作者不共享 request_hash")
    void requestHashBindsActorAndAction() {
        repository.start("7:publish:abc", PublicId.random(), "publish");
        String firstHash = (String) db.lastBindings()[1];

        repository.start("7:publish:abc", PublicId.random(), "review");
        String secondHash = (String) db.lastBindings()[1];

        assertThat(firstHash).isNotEqualTo(secondHash);
    }
}
