package com.feige.v2.infrastructure.db.content;

import static com.feige.v2.infrastructure.db.content.ContentRejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.domain.ContentFact;
import com.feige.v2.content.domain.ContentFactKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.infrastructure.db.UuidBytes;

/**
 * {@link JooqContentFactRepository} 的 SQL 断言：幂等必须由唯一索引判定、
 * tally 只数 counted=1、被拒读取留痕不计数。
 */
class JooqContentFactRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-18T08:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqContentFactRepository repository = new JooqContentFactRepository(db.dsl());

    private ContentFact fact(ContentFactKind kind, boolean counted) {
        return new ContentFact(PublicId.random(), PublicId.random(), 7L, PublicId.random(),
                kind, "7:LIKE:" + PublicId.random().value(), counted, T0);
    }

    @Test
    @DisplayName("首次落库：普通 INSERT 绑全列（factId/tenant/content/actor/kind/key/counted/occurred）")
    void insertBindsAllColumns() {
        ContentFact like = fact(ContentFactKind.LIKE, true);

        assertThat(repository.insertIfAbsent(like)).isTrue();

        RecordingDatabase.Executed insert = db.last();
        assertThat(insert.sql()).containsIgnoringCase("insert into `content_fact`");
        assertThat(insert.sql()).doesNotContainIgnoringCase("ignore").doesNotContainIgnoringCase("duplicate");
        assertThat(ContentRows.bindingsContainId(insert.bindings(), like.factId())).isTrue();
        assertThat(ContentRows.bindingsContainId(insert.bindings(), like.contentId())).isTrue();
        assertThat(ContentRows.bindingsContainId(insert.bindings(), like.actorId())).isTrue();
        assertThat(insert.bindings()).contains("LIKE", like.scopedIdempotencyKey(), Boolean.TRUE, 7L);
    }

    @Test
    @DisplayName("并发重放：唯一索引 1062 → false（幂等），列宽溢出等真错误照抛")
    void duplicateKeyIsReplayOtherFailuresRethrow() {
        db.enqueueDuplicateKey("uk_content_fact_idempotency");
        assertThat(repository.insertIfAbsent(fact(ContentFactKind.VIEW, true))).isFalse();

        RuntimeException realBug = new IllegalStateException("column too wide");
        db.enqueueFailure(realBug);
        assertThat(org.assertj.core.api.Assertions.catchThrowableOfType(
                        () -> repository.insertIfAbsent(fact(ContentFactKind.VIEW, true)),
                        IllegalStateException.class))
                .isSameAs(realBug);
    }

    @Test
    @DisplayName("tally 谓词：content_id + kind + counted=1，被拒读取的留痕不进计数")
    void tallyCountsOnlyCountedFacts() {
        Field<Long> countField = field(name("content_fact", "counted"), Long.class);
        db.enqueueRows(new Field<?>[] {countField}, new Object[] {12L});

        long tally = repository.tally(PublicId.random(), ContentFactKind.LIKE);

        assertThat(tally).isEqualTo(12L);
        assertThat(db.wherePart()).contains("`content_id` = ?").contains("`kind` = ?")
                .contains("`counted` = ?");
        assertThat(db.lastBindings()).contains("LIKE", Boolean.TRUE);
    }

    @Test
    @DisplayName("按幂等键回查：返回与首插一致的事实（含 counted 标志与发生时刻）")
    void findByIdempotencyKeyRoundTrip() {
        ContentFact denied = fact(ContentFactKind.DENIED_READ, false);
        Field<byte[]> factId = field(name("content_fact", "fact_id"), byte[].class);
        Field<Long> tenantId = field(name("content_fact", "tenant_id"), Long.class);
        Field<byte[]> contentId = field(name("content_fact", "content_id"), byte[].class);
        Field<byte[]> actorId = field(name("content_fact", "actor_id"), byte[].class);
        Field<String> kind = field(name("content_fact", "kind"), String.class);
        Field<Boolean> counted = field(name("content_fact", "counted"), Boolean.class);
        Field<java.time.LocalDateTime> occurredAt =
                field(name("content_fact", "occurred_at"), java.time.LocalDateTime.class);
        db.enqueueRows(new Field<?>[] {factId, tenantId, contentId, actorId, kind, counted, occurredAt},
                new Object[] {UuidBytes.toBytes(denied.factId().uuid()), 7L,
                        UuidBytes.toBytes(denied.contentId().uuid()),
                        UuidBytes.toBytes(denied.actorId().uuid()), "DENIED_READ", Boolean.FALSE,
                        java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC)});

        var loaded = repository.findByIdempotencyKey(denied.scopedIdempotencyKey());

        assertThat(loaded).isPresent();
        assertThat(loaded.get().factId()).isEqualTo(denied.factId());
        assertThat(loaded.get().kind()).isEqualTo(ContentFactKind.DENIED_READ);
        assertThat(loaded.get().counted()).isFalse();
        assertThat(loaded.get().occurredAt()).isEqualTo(T0);
        assertThat(db.wherePart()).contains("`scoped_idempotency_key` = ?");
    }

    @Test
    @DisplayName("仓储守门：超宽幂等键在入库前 VALIDATION_FAILED（列宽 160），不产生 SQL")
    void oversizedKeyRejected() {
        String wideKey = "k".repeat(161);
        ContentFact fact = new ContentFact(PublicId.random(), PublicId.random(), 7L, PublicId.random(),
                ContentFactKind.LIKE, wideKey, true, T0);

        assertRejected(ErrorCode.VALIDATION_FAILED, "列宽", () -> repository.insertIfAbsent(fact));

        assertThat(db.statementCount()).isZero();
    }
}
