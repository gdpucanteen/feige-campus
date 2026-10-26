package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Optional;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqIdempotentCommandRepository} 的 SQL 与映射断言：
 * tryClaim 只有真 1062 才算被抢占；abandon 与 complete 靠谓词互斥。
 */
class JooqIdempotentCommandRepositoryTest {

    private static final Field<?>[] ROW = {
            field(name("actor_id"), byte[].class),
            field(name("tenant_id"), Long.class),
            field(name("action"), String.class),
            field(name("result_id"), byte[].class),
            field(name("claimed_at"), LocalDateTime.class),
            field(name("completed_at"), LocalDateTime.class),
            field(name("request_fingerprint"), String.class)};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqIdempotentCommandRepository repository = new JooqIdempotentCommandRepository(db.dsl());

    @Test
    @DisplayName("tryClaim 普通插入即抢占成功，completed_at 绑 NULL")
    void tryClaimInserts() {
        IdempotentCommandRepository.Claim claim = claim(null);

        assertThat(repository.tryClaim(claim)).isTrue();

        assertThat(db.lastSql().toLowerCase(java.util.Locale.ROOT))
                .startsWith("insert into `commerce_command_claim`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(8);
        assertThat(bindings[0]).isEqualTo("account-1:secondhand.place:key-1");
        assertThat(bindings[3]).isEqualTo("secondhand.place");
        assertThat(bindings[6]).isNull();
        // 过渡构造器不写指纹：这一列必须是 NULL，重放时才不会误判"同键不同体"
        assertThat(bindings[7]).isNull();
    }

    @Test
    @DisplayName("tryClaim 只认数据库判定的唯一键冲突：1062 → false，其余失败原样上抛")
    void tryClaimClassifiesOnlyRealDuplicates() {
        db.enqueueDuplicateKey("PRIMARY");
        assertThat(repository.tryClaim(claim(null))).isFalse();

        db.enqueueFailure(new IllegalStateException("connection reset"));
        assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> repository.tryClaim(claim(null)));
    }

    @Test
    @DisplayName("lookup 还原 Claim：已完成记录带 completedAt，重放方据此返回首次结果")
    void lookupMapsClaim() {
        PublicId actorId = PublicId.random();
        PublicId resultId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(actorId.uuid()), 1001L, "secondhand.place",
                UuidBytes.toBytes(resultId.uuid()), LocalDateTime.ofInstant(T0, ZoneOffset.UTC),
                LocalDateTime.ofInstant(T0.plusSeconds(5), ZoneOffset.UTC), "fp-abc"});

        Optional<IdempotentCommandRepository.Claim> found = repository.lookup("account-1:secondhand.place:key-1");

        assertThat(found).isPresent();
        assertThat(found.get().actorId()).isEqualTo(actorId);
        assertThat(found.get().resultId()).isEqualTo(resultId);
        assertThat(found.get().completed()).isTrue();
        assertThat(found.get().completedAt()).isEqualTo(T0.plusSeconds(5));
        assertThat(found.get().requestFingerprint()).as("指纹必须随行读回").isEqualTo("fp-abc");

        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(actorId.uuid()), 1001L, "secondhand.place",
                UuidBytes.toBytes(resultId.uuid()), LocalDateTime.ofInstant(T0, ZoneOffset.UTC), null, null});
        assertThat(repository.lookup("account-1:secondhand.place:key-1").orElseThrow().completed()).isFalse();
    }

    @Test
    @DisplayName("complete 固化结果 ID 与完成时刻；abandon 只删未完成行（与 complete 谓词互斥）")
    void completeAndAbandonArePredicateGuarded() {
        PublicId resultId = PublicId.random();
        repository.complete("account-1:secondhand.place:key-1", resultId, T0.plusSeconds(5));

        assertThat(db.lastSql().toLowerCase(java.util.Locale.ROOT)).startsWith("update `commerce_command_claim`");
        assertThat(db.wherePart()).contains("`scoped_key` = ?").doesNotContain("completed_at is null");
        assertThat(db.lastBindings()[0]).isEqualTo(UuidBytes.toBytes(resultId.uuid()));
        assertThat(db.lastBindings()[1]).isEqualTo(LocalDateTime.ofInstant(T0.plusSeconds(5), ZoneOffset.UTC));

        repository.abandon("account-1:secondhand.place:key-1");
        assertThat(db.lastSql().toLowerCase(java.util.Locale.ROOT)).startsWith("delete from");
        assertThat(db.wherePart()).contains("`scoped_key` = ?").contains("`completed_at` is null");
    }

    @Test
    @DisplayName("空键与超宽键显式拒绝")
    void keysAreValidated() {
        assertRejected(ErrorCode.VALIDATION_FAILED, "不得为空", () -> repository.lookup(" "));
        assertRejected(ErrorCode.VALIDATION_FAILED, "列宽", () -> repository.lookup("k".repeat(321)));
    }

    private static IdempotentCommandRepository.Claim claim(Instant completedAt) {
        return new IdempotentCommandRepository.Claim("account-1:secondhand.place:key-1", PublicId.random(), 1001L,
                "secondhand.place", PublicId.random(), T0, completedAt);
    }

    @Test
    @DisplayName("completed() 必须保留请求指纹：结算时丢掉它，重放就无法判断同键换体")
    void completedKeepsFingerprint() {
        IdempotentCommandRepository.Claim claim = new IdempotentCommandRepository.Claim(
                "account-1:secondhand.place:key-1", PublicId.random(), 1001L, "secondhand.place",
                PublicId.random(), T0, null, "fp-keep");

        assertThat(claim.completed(T0.plusSeconds(1)).requestFingerprint()).isEqualTo("fp-keep");
        assertThat(new IdempotentCommandRepository.Claim("k", PublicId.random(), 1001L, "a",
                PublicId.random(), T0, null, "  ").requestFingerprint()).as("空白指纹归一为 null")
                .isNull();
    }
}
