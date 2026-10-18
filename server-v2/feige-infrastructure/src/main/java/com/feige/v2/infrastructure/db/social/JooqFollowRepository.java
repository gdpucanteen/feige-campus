package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireInstant;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.FollowFact;
import com.feige.v2.social.port.FollowRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code follow_fact}（V1）的 jOOQ 仓储。
 *
 * <p>主键 {@code (follower_id, followee_id)} 天然是"每对一行"：重复关注与关注-取关-再关注
 * 都撞同一行，因此 {@link #insertIfNew} 在 1062 后重读——生效中返回 empty（幂等重放）；
 * 已解除则走 CAS 复活（{@code WHERE revoked_at IS NOT NULL}，按影响行数判定），
 * 使取关后的再关注在唯一键下仍然可行。
 *
 * <p>{@code followId} 与 {@code source} 在 V1 表中没有列：followId 按
 * {@link SocialValues#syntheticId(String, Instant)} 从 (follower, followee, createdAt) 确定性派生
 * （同一行永远同一个 ID）；source 不持久化，读取为 null（已登记进端口/表不匹配清单）。
 */
public final class JooqFollowRepository implements FollowRepository {

    private static final Table<?> FOLLOW = table(name("follow_fact"));

    private static final Field<Long> TENANT_ID = field(name("follow_fact", "tenant_id"), Long.class);
    private static final Field<byte[]> FOLLOWER_ID = field(name("follow_fact", "follower_id"), byte[].class);
    private static final Field<byte[]> FOLLOWEE_ID = field(name("follow_fact", "followee_id"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("follow_fact", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> REVOKED_AT =
            field(name("follow_fact", "revoked_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {TENANT_ID, FOLLOWER_ID, FOLLOWEE_ID, CREATED_AT, REVOKED_AT};

    static final int MAX_REACTIVATE_RETRIES = 2;

    private final DSLContext dsl;

    public JooqFollowRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<FollowFact> insertIfNew(FollowFact fact) {
        Objects.requireNonNull(fact, "fact");
        try {
            dsl.insertInto(FOLLOW)
                    .set(TENANT_ID, fact.tenantId())
                    .set(FOLLOWER_ID, bytes(fact.followerId()))
                    .set(FOLLOWEE_ID, bytes(fact.followeeId()))
                    .set(CREATED_AT, utc(fact.createdAt()))
                    .set(REVOKED_AT, utc(fact.revokedAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return reactivateOrReplay(fact, MAX_REACTIVATE_RETRIES);
        }
        return Optional.of(fact);
    }

    /** 命中 (follower, followee) 主键后：生效中 = 重放；已解除 = CAS 复活。 */
    private Optional<FollowFact> reactivateOrReplay(FollowFact fact, int remainingRetries) {
        Record existing = selectByKey(fact.followerId(), fact.followeeId());
        if (existing == null) {
            if (remainingRetries <= 0) {
                throw ErrorCode.INTERNAL_ERROR.of("关注事实 " + fact.followerId() + "->" + fact.followeeId()
                        + " 报唯一键冲突后重读不到行，数据库状态异常");
            }
            return reactivateOrReplay(fact, remainingRetries - 1);
        }
        Instant createdAt = requireInstant(existing.get(CREATED_AT), "created_at", "关注事实", fact.followerId());
        if (existing.get(REVOKED_AT) == null) {
            // 已有生效关系：按端口契约返回 empty，不重复计数、不重复通知。
            return Optional.empty();
        }
        int affected = dsl.update(FOLLOW)
                .set(REVOKED_AT, (LocalDateTime) null)
                .where(FOLLOWER_ID.eq(bytes(fact.followerId())))
                .and(FOLLOWEE_ID.eq(bytes(fact.followeeId())))
                .and(REVOKED_AT.isNotNull())
                .execute();
        if (affected == 0) {
            if (remainingRetries <= 0) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("关注事实 " + fact.followerId() + "->"
                        + fact.followeeId() + " 复活冲突：并发方先行变更");
            }
            return reactivateOrReplay(fact, remainingRetries - 1);
        }
        // 复活保持原始 createdAt（事实的历史起点），取关时间清空。
        return Optional.of(new FollowFact(syntheticFollowId(fact.followerId(), fact.followeeId(), createdAt),
                fact.followerId(), fact.followeeId(), fact.tenantId(), true, createdAt, null, fact.source()));
    }

    @Override
    public Optional<FollowFact> findActive(PublicId followerId, PublicId followeeId) {
        return fetchByKey(followerId, followeeId, REVOKED_AT.isNull());
    }

    @Override
    public void update(PublicId followId, FollowFact updated) {
        Objects.requireNonNull(updated, "updated");
        // 主键没有 followId 列：按事实自身的 (follower, followee) 定位；服务只在"生效 -> 取关"时调用，
        // 因此 CAS 谓词是 revoked_at IS NULL，0 行即并发方已解除或行不存在。
        int affected = dsl.update(FOLLOW)
                .set(REVOKED_AT, utc(updated.revokedAt()))
                .where(FOLLOWER_ID.eq(bytes(updated.followerId())))
                .and(FOLLOWEE_ID.eq(bytes(updated.followeeId())))
                .and(REVOKED_AT.isNull())
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("关注事实 " + updated.followerId() + "->"
                    + updated.followeeId() + " 取消冲突：关系不存在或已解除");
        }
    }

    @Override
    public boolean connected(PublicId left, PublicId right) {
        Objects.requireNonNull(left, "left");
        Objects.requireNonNull(right, "right");
        byte[] leftBytes = bytes(left);
        byte[] rightBytes = bytes(right);
        return dsl.fetchExists(dsl.selectOne().from(FOLLOW).where(
                REVOKED_AT.isNull()
                        .and(FOLLOWER_ID.eq(leftBytes).and(FOLLOWEE_ID.eq(rightBytes))
                                .or(FOLLOWER_ID.eq(rightBytes).and(FOLLOWEE_ID.eq(leftBytes))))));
    }

    @Override
    public CursorPage<FollowFact> followersOf(PublicId targetId, long tenantId, String cursor, int limit) {
        return pageOf(FOLLOWEE_ID, targetId, FOLLOWER_ID, tenantId, cursor, limit);
    }

    @Override
    public CursorPage<FollowFact> followingOf(PublicId targetId, long tenantId, String cursor, int limit) {
        return pageOf(FOLLOWER_ID, targetId, FOLLOWEE_ID, tenantId, cursor, limit);
    }

    @Override
    public List<PublicId> followerIdsOf(PublicId targetId, int limit) {
        Objects.requireNonNull(targetId, "targetId");
        // 扇出批次有界：调用方传多大就取多少，绝不无界扫描。
        return dsl.select(FOLLOWER_ID).from(FOLLOW)
                .where(FOLLOWEE_ID.eq(bytes(targetId)))
                .and(REVOKED_AT.isNull())
                .orderBy(FOLLOWER_ID.asc())
                .limit(Math.max(1, limit))
                .fetch(FOLLOWER_ID)
                .stream()
                .map(SocialValues::id)
                .toList();
    }

    @Override
    public java.util.Set<PublicId> followingAmong(PublicId followerId, List<PublicId> candidateIds, long tenantId) {
        Objects.requireNonNull(followerId, "followerId");
        Objects.requireNonNull(candidateIds, "candidateIds");
        if (candidateIds.isEmpty()) {
            return java.util.Set.of();
        }
        List<byte[]> candidates = candidateIds.stream().distinct().map(SocialValues::bytes).toList();
        return dsl.select(FOLLOWEE_ID).from(FOLLOW)
                .where(FOLLOWER_ID.eq(bytes(followerId)))
                .and(FOLLOWEE_ID.in(candidates))
                .and(TENANT_ID.eq(tenantId))
                .and(REVOKED_AT.isNull())
                .fetch(FOLLOWEE_ID)
                .stream()
                .map(SocialValues::id)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    @Override
    public long countActiveFollowers(PublicId targetId, long tenantId) {
        Objects.requireNonNull(targetId, "targetId");
        Long count = dsl.selectCount().from(FOLLOW)
                .where(FOLLOWEE_ID.eq(bytes(targetId)))
                .and(TENANT_ID.eq(tenantId))
                .and(REVOKED_AT.isNull())
                .fetchOne(0, Long.class);
        return count == null ? 0L : count;
    }

    /**
     * 目标真实关注的人数（生效关系计数）。
     *
     * <p>与 {@link #countActiveFollowers} 同口径、同谓词，只把归属列从 {@code followee_id} 换成
     * {@code follower_id}。契约 {@code FollowListResponse.total} 依赖它（FOLLOWING 分支）：
     * 此前列表响应不带总数，主页"关注数"只能按一页 items 长度近似（论坛审查 2026-10-12 P3-8）。
     */
    @Override
    public long countActiveFollowing(PublicId targetId, long tenantId) {
        Objects.requireNonNull(targetId, "targetId");
        Long count = dsl.selectCount().from(FOLLOW)
                .where(FOLLOWER_ID.eq(bytes(targetId)))
                .and(TENANT_ID.eq(tenantId))
                .and(REVOKED_AT.isNull())
                .fetchOne(0, Long.class);
        return count == null ? 0L : count;
    }

    private CursorPage<FollowFact> pageOf(Field<byte[]> ownerColumn, PublicId ownerId, Field<byte[]> otherColumn,
                                          long tenantId, String cursor, int limit) {
        Condition condition = ownerColumn.eq(bytes(ownerId))
                .and(TENANT_ID.eq(tenantId))
                .and(REVOKED_AT.isNull());
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(otherColumn.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        int bounded = Math.max(1, limit);
        List<FollowFact> fetched = dsl.select(COLUMNS).from(FOLLOW)
                .where(condition)
                .orderBy(otherColumn.asc())
                .limit(bounded + 1)
                .fetch(JooqFollowRepository::map);
        return SocialValues.pageOf(fetched, bounded, fact -> otherOf(fact, ownerColumn, ownerId).value());
    }

    private static PublicId otherOf(FollowFact fact, Field<byte[]> ownerColumn, PublicId ownerId) {
        // followersOf 的游标是 follower，followingOf 的游标是 followee；列对象即排序键的来源。
        return ownerColumn == FOLLOWEE_ID ? fact.followerId() : fact.followeeId();
    }

    static FollowFact map(Record row) {
        PublicId followerId = requireColumn(id(row.get(FOLLOWER_ID)), "follower_id", "关注事实", null);
        PublicId followeeId = requireColumn(id(row.get(FOLLOWEE_ID)), "followee_id", "关注事实", followerId);
        Instant createdAt = requireInstant(row.get(CREATED_AT), "created_at", "关注事实", followerId);
        Instant revokedAt = SocialValues.instant(row.get(REVOKED_AT));
        return new FollowFact(syntheticFollowId(followerId, followeeId, createdAt),
                followerId,
                followeeId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "关注事实", followerId),
                revokedAt == null,
                createdAt,
                revokedAt,
                null);
    }

    private Record selectByKey(PublicId followerId, PublicId followeeId) {
        return dsl.select(COLUMNS).from(FOLLOW)
                .where(FOLLOWER_ID.eq(bytes(followerId)))
                .and(FOLLOWEE_ID.eq(bytes(followeeId)))
                .limit(1)
                .fetchOne();
    }

    private Optional<FollowFact> fetchByKey(PublicId followerId, PublicId followeeId, Condition extra) {
        Record row = dsl.select(COLUMNS).from(FOLLOW)
                .where(FOLLOWER_ID.eq(bytes(followerId)))
                .and(FOLLOWEE_ID.eq(bytes(followeeId)))
                .and(extra)
                .limit(1)
                .fetchOne();
        return Optional.ofNullable(row).map(JooqFollowRepository::map);
    }

    static PublicId syntheticFollowId(PublicId followerId, PublicId followeeId, Instant createdAt) {
        return SocialValues.syntheticId("social-follow:" + followerId.value() + ":" + followeeId.value(), createdAt);
    }
}
