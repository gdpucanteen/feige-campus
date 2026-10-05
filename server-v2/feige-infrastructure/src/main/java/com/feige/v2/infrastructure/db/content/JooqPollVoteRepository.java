package com.feige.v2.infrastructure.db.content;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;

import com.feige.v2.content.port.PollVoteRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@code content_poll_vote}（V57）的 jOOQ 仓储。
 *
 * <p>一人一票由 {@code uk_poll_vote_voter (tenant_id, content_id, voter_id)} 保证：
 * 首票 INSERT，改票走 UPDATE（带"选项确实不同"的谓词，同票重复提交影响行数为 0 → 幂等空操作），
 * 不用 INSERT IGNORE 掩盖其他冲突。
 */
public final class JooqPollVoteRepository implements PollVoteRepository {

    private static final Field<byte[]> ID = field(name("content_poll_vote", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("content_poll_vote", "tenant_id"), Long.class);
    private static final Field<byte[]> CONTENT_ID = field(name("content_poll_vote", "content_id"), byte[].class);
    private static final Field<byte[]> OPTION_ID = field(name("content_poll_vote", "option_id"), byte[].class);
    private static final Field<byte[]> VOTER_ID = field(name("content_poll_vote", "voter_id"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("content_poll_vote", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("content_poll_vote", "updated_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqPollVoteRepository(DSLContext dsl) {
        this.dsl = java.util.Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean vote(long tenantId, PublicId contentId, PublicId voterId, PublicId optionId) {
        byte[] content = UuidBytes.toBytes(contentId.uuid());
        byte[] voter = UuidBytes.toBytes(voterId.uuid());
        byte[] option = UuidBytes.toBytes(optionId.uuid());
        LocalDateTime now = LocalDateTime.now(java.time.ZoneOffset.UTC);
        try {
            dsl.insertInto(DSL.table(name("content_poll_vote")))
                    // 主键一律 UUIDv7：PublicId 只认 v7（v4 会在读回时炸 IllegalArgumentException）
                    .set(ID, UuidBytes.toBytes(PublicId.random().uuid()))
                    .set(TENANT_ID, tenantId)
                    .set(CONTENT_ID, content)
                    .set(OPTION_ID, option)
                    .set(VOTER_ID, voter)
                    .set(CREATED_AT, now)
                    .set(UPDATED_AT, now)
                    .execute();
            return true; // 首票落库（撞 uk_poll_vote_voter 时 jOOQ 抛异常而非返回 0，见下方 catch）
        } catch (RuntimeException ex) {
            // 已有票：撞唯一键才进改票分支。与 JooqUserBlockRepository 同口径：
            // 1062 显式分类，不用 INSERT IGNORE 掩盖其他冲突。
            if (!com.feige.v2.infrastructure.db.DuplicateKeys.isDuplicateKey(ex)) {
                throw ex;
            }
        }
        // 改票：仅当选项确实不同才更新（同选项重复提交影响行数 0 → 幂等空操作返回 false）
        int updated = dsl.update(DSL.table(name("content_poll_vote")))
                .set(OPTION_ID, option)
                .set(UPDATED_AT, now)
                .where(TENANT_ID.eq(tenantId))
                .and(CONTENT_ID.eq(content))
                .and(VOTER_ID.eq(voter))
                .and(OPTION_ID.ne(option))
                .execute();
        return updated > 0;
    }

    @Override
    public Map<PublicId, Long> countsByOption(long tenantId, PublicId contentId) {
        Map<PublicId, Long> counts = new HashMap<>();
        dsl.select(OPTION_ID, DSL.count().as("votes"))
                .from(DSL.table(name("content_poll_vote")))
                .where(TENANT_ID.eq(tenantId))
                .and(CONTENT_ID.eq(UuidBytes.toBytes(contentId.uuid())))
                .groupBy(OPTION_ID)
                .fetch(row -> counts.put(
                        PublicId.parse(UuidBytes.toString(java.util.Objects.requireNonNull(
                                row.get(OPTION_ID), "option_id"))),
                        row.get("votes", Long.class)));
        return counts;
    }

    @Override
    public Optional<PublicId> findMyOption(long tenantId, PublicId contentId, PublicId voterId) {
        return dsl.select(OPTION_ID).from(DSL.table(name("content_poll_vote")))
                .where(TENANT_ID.eq(tenantId))
                .and(CONTENT_ID.eq(UuidBytes.toBytes(contentId.uuid())))
                .and(VOTER_ID.eq(UuidBytes.toBytes(voterId.uuid())))
                .limit(1)
                .fetchOptional(row -> PublicId.parse(UuidBytes.toString(java.util.Objects.requireNonNull(
                        row.get(OPTION_ID), "option_id"))));
    }

    @Override
    public long totalVoters(long tenantId, PublicId contentId) {
        Long total = dsl.select(DSL.count())
                .from(DSL.table(name("content_poll_vote")))
                .where(TENANT_ID.eq(tenantId))
                .and(CONTENT_ID.eq(UuidBytes.toBytes(contentId.uuid())))
                .fetchOne(record -> record.get(0, Long.class));
        return total == null ? 0L : total;
    }
}
