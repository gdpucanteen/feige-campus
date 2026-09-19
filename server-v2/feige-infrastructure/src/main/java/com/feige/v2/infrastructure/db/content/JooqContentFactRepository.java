package com.feige.v2.infrastructure.db.content;

import static com.feige.v2.infrastructure.db.content.ContentValues.bytes;
import static com.feige.v2.infrastructure.db.content.ContentValues.id;
import static com.feige.v2.infrastructure.db.content.ContentValues.requireColumn;
import static com.feige.v2.infrastructure.db.content.ContentValues.requireInstant;
import static com.feige.v2.infrastructure.db.content.ContentValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.content.domain.ContentFact;
import com.feige.v2.content.domain.ContentFactKind;
import com.feige.v2.content.port.ContentFactRepository;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code content_fact}（V12）的 jOOQ 仓储：阅读/点赞/收藏/转发/评论/分享事实与被拒读取留痕。
 *
 * <p><b>幂等靠唯一索引，不靠"先查后插"</b>：{@link #insertIfAbsent} 用普通 INSERT + 捕获
 * {@code uk_content_fact_idempotency} 的 1062——"第二条返回 false"必须由数据库判定，
 * 并发下先查后插会让同一动作累加两次计数。同理禁用 {@code INSERT IGNORE}：
 * 列宽溢出/非空违规被降级成 0 行时，会把一次从未落库的读取当成"幂等重放"漏计。
 *
 * <p><b>计数</b>：{@link #tally} 只数 {@code counted = 1}——被策略拒绝的读取
 * （{@link ContentFact#notCounted}）留痕但不参与任何计数，否则副作用计数本身就成了
 * 内容存在性探针；{@code DENIED_READ} 恒为 counted=0，tally 恒 0，与
 * {@code countsTowardTally=false} 的枚举口径自洽。
 */
public final class JooqContentFactRepository implements ContentFactRepository {

    private static final Table<?> FACT = table(name("content_fact"));
    private static final Field<byte[]> FACT_ID = field(name("content_fact", "fact_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("content_fact", "tenant_id"), Long.class);
    private static final Field<byte[]> CONTENT_ID = field(name("content_fact", "content_id"), byte[].class);
    private static final Field<byte[]> ACTOR_ID = field(name("content_fact", "actor_id"), byte[].class);
    private static final Field<String> KIND = field(name("content_fact", "kind"), String.class);
    private static final Field<String> SCOPED_KEY =
            field(name("content_fact", "scoped_idempotency_key"), String.class);
    private static final Field<Boolean> COUNTED = field(name("content_fact", "counted"), Boolean.class);
    private static final Field<LocalDateTime> OCCURRED_AT =
            field(name("content_fact", "occurred_at"), LocalDateTime.class);

    static final int KEY_MAX_WIDTH = 160;

    private final DSLContext dsl;

    public JooqContentFactRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insertIfAbsent(ContentFact fact) {
        Objects.requireNonNull(fact, "fact");
        try {
            dsl.insertInto(FACT)
                    .set(FACT_ID, bytes(fact.factId()))
                    .set(TENANT_ID, fact.tenantId())
                    .set(CONTENT_ID, bytes(fact.contentId()))
                    .set(ACTOR_ID, bytes(fact.actorId()))
                    .set(KIND, fact.kind().name())
                    .set(SCOPED_KEY, requireKey(fact.scopedIdempotencyKey()))
                    .set(COUNTED, fact.counted())
                    .set(OCCURRED_AT, utc(fact.occurredAt()))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            // 只有数据库明确判定的唯一键冲突才是"幂等重放"；其余错误照抛。
            if (!ContentValues.isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
    }

    @Override
    public Optional<ContentFact> findByIdempotencyKey(String scopedIdempotencyKey) {
        Record row = dsl.select(FACT_ID, TENANT_ID, CONTENT_ID, ACTOR_ID, KIND, COUNTED, OCCURRED_AT)
                .from(FACT)
                .where(SCOPED_KEY.eq(requireKey(scopedIdempotencyKey)))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        PublicId factId = requireColumn(id(row.get(FACT_ID)), "fact_id", "内容事实", null);
        return Optional.of(new ContentFact(factId,
                requireColumn(id(row.get(CONTENT_ID)), "content_id", "内容事实", factId),
                requireColumn(row.get(TENANT_ID), "tenant_id", "内容事实", factId),
                requireColumn(id(row.get(ACTOR_ID)), "actor_id", "内容事实", factId),
                ContentValues.enumOf(ContentFactKind.class,
                        requireColumn(row.get(KIND), "kind", "内容事实", factId), "kind", factId),
                requireKey(scopedIdempotencyKey),
                Boolean.TRUE.equals(row.get(COUNTED)),
                requireInstant(row.get(OCCURRED_AT), "occurred_at", "内容事实", factId)));
    }

    @Override
    public long tally(PublicId contentId, ContentFactKind kind) {
        Objects.requireNonNull(contentId, "contentId");
        Objects.requireNonNull(kind, "kind");
        return dsl.selectCount()
                .from(FACT)
                .where(CONTENT_ID.eq(bytes(contentId)))
                .and(KIND.eq(kind.name()))
                .and(COUNTED.eq(Boolean.TRUE))
                .fetchOptional(0, Long.class)
                .orElse(0L);
    }

    private static String requireKey(String scopedIdempotencyKey) {
        if (scopedIdempotencyKey == null || scopedIdempotencyKey.isBlank()) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("事实幂等键不得为空");
        }
        if (scopedIdempotencyKey.length() > KEY_MAX_WIDTH) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("事实幂等键超过 "
                    + KEY_MAX_WIDTH + " 字符列宽");
        }
        return scopedIdempotencyKey;
    }
}
