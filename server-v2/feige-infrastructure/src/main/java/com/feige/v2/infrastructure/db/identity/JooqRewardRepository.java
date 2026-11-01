package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.bytes;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.id;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.instant;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.pageOf;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.utc;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.GrowthReward;
import com.feige.v2.identity.domain.RewardRedemption;
import com.feige.v2.identity.port.RewardRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code growth_reward} / {@code reward_redemption} 的 jOOQ 仓储（V135）。
 *
 * <p>三条裁决都在 SQL 上，应用层预读只用来生成错误消息：
 * <ul>
 *   <li>{@link #lockForRedeem} —— {@code SELECT ... FOR UPDATE} 把同一奖励的并发兑换串起来；</li>
 *   <li>{@link #claimStock} —— 单行条件 UPDATE（在售窗口 + {@code stock_used < stock_total}）；</li>
 *   <li>重放与核销码碰撞 —— {@code uk_redemption_idem} / {@code uk_redemption_claim} 的唯一键冲突。</li>
 * </ul>
 */
public final class JooqRewardRepository implements RewardRepository {

    private static final Table<?> REWARD = table(name("growth_reward"));
    private static final Field<byte[]> W_ID = field(name("id"), byte[].class);
    private static final Field<Long> W_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> W_CODE = field(name("code"), String.class);
    private static final Field<String> W_NAME = field(name("name"), String.class);
    private static final Field<String> W_DESCRIPTION = field(name("description"), String.class);
    private static final Field<Integer> W_COST = field(name("cost_points"), Integer.class);
    private static final Field<Integer> W_STOCK_TOTAL = field(name("stock_total"), Integer.class);
    private static final Field<Integer> W_STOCK_USED = field(name("stock_used"), Integer.class);
    private static final Field<Integer> W_LIMIT = field(name("per_account_limit"), Integer.class);
    private static final Field<LocalDateTime> W_STARTS = field(name("starts_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> W_EXPIRES = field(name("expires_at"), LocalDateTime.class);
    private static final Field<String> W_STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> W_CREATED = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> W_UPDATED = field(name("updated_at"), LocalDateTime.class);
    private static final Field<Long> W_VERSION = field(name("version"), Long.class);
    private static final Field<?>[] W_COLUMNS = {W_ID, W_TENANT, W_CODE, W_NAME, W_DESCRIPTION, W_COST,
            W_STOCK_TOTAL, W_STOCK_USED, W_LIMIT, W_STARTS, W_EXPIRES, W_STATE, W_CREATED, W_UPDATED, W_VERSION};

    private static final Table<?> REDEMPTION = table(name("reward_redemption"));
    private static final Field<byte[]> D_ID = field(name("id"), byte[].class);
    private static final Field<Long> D_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> D_ACCOUNT = field(name("account_id"), byte[].class);
    private static final Field<byte[]> D_REWARD = field(name("reward_id"), byte[].class);
    private static final Field<String> D_REWARD_CODE = field(name("reward_code"), String.class);
    private static final Field<String> D_REWARD_NAME = field(name("reward_name"), String.class);
    private static final Field<Integer> D_COST = field(name("cost_points"), Integer.class);
    private static final Field<String> D_CLAIM = field(name("claim_code"), String.class);
    private static final Field<String> D_IDEM = field(name("idem_key"), String.class);
    private static final Field<String> D_STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> D_CREATED = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> D_FULFILLED = field(name("fulfilled_at"), LocalDateTime.class);
    private static final Field<byte[]> D_FULFILLED_BY = field(name("fulfilled_by"), byte[].class);
    private static final Field<Long> D_VERSION = field(name("version"), Long.class);
    private static final Field<?>[] D_COLUMNS = {D_ID, D_TENANT, D_ACCOUNT, D_REWARD, D_REWARD_CODE, D_REWARD_NAME,
            D_COST, D_CLAIM, D_IDEM, D_STATE, D_CREATED, D_FULFILLED, D_FULFILLED_BY, D_VERSION};

    private final DSLContext dsl;

    public JooqRewardRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<GrowthReward> findByCode(long tenantId, String code) {
        return dsl.select(W_COLUMNS)
                .from(REWARD)
                .where(W_TENANT.eq(tenantId))
                .and(W_CODE.eq(code))
                .limit(1)
                .fetch(this::mapReward)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<GrowthReward> findById(long tenantId, PublicId id) {
        return dsl.select(W_COLUMNS)
                .from(REWARD)
                .where(W_TENANT.eq(tenantId))
                .and(W_ID.eq(bytes(id)))
                .limit(1)
                .fetch(this::mapReward)
                .stream()
                .findFirst();
    }

    @Override
    public List<GrowthReward> listOpenFor(long tenantId, Instant now, int limit) {
        LocalDateTime ts = utc(now);
        return dsl.select(W_COLUMNS)
                .from(REWARD)
                .where(W_TENANT.eq(tenantId))
                .and(W_STATE.eq(GrowthReward.ACTIVE))
                .and(W_STARTS.isNull().or(W_STARTS.le(ts)))
                .and(W_EXPIRES.isNull().or(W_EXPIRES.gt(ts)))
                .orderBy(W_ID.asc())
                .limit(Math.max(1, limit))
                .fetch(this::mapReward);
    }

    @Override
    public CursorPage<GrowthReward> pageCatalog(long tenantId, String state, PublicId cursor, int limit) {
        List<Condition> conditions = new java.util.ArrayList<>();
        conditions.add(W_TENANT.eq(tenantId));
        if (state != null) {
            conditions.add(W_STATE.eq(state));
        }
        if (cursor != null) {
            // UUIDv7 时间有序：id < cursor 即更早的行（倒序翻页）。
            conditions.add(W_ID.lt(bytes(cursor)));
        }
        int safeLimit = Math.max(1, limit);
        return pageOf(dsl.select(W_COLUMNS).from(REWARD).where(conditions)
                .orderBy(W_ID.desc()).limit(safeLimit + 1).fetch(this::mapReward),
                safeLimit, row -> row.id().toString());
    }

    @Override
    public boolean insertReward(GrowthReward reward) {
        Objects.requireNonNull(reward, "reward");
        try {
            dsl.insertInto(REWARD)
                    .set(W_ID, bytes(reward.id()))
                    .set(W_TENANT, reward.tenantId())
                    .set(W_CODE, reward.code())
                    .set(W_NAME, reward.name())
                    .set(W_DESCRIPTION, reward.description())
                    .set(W_COST, reward.costPoints())
                    .set(W_STOCK_TOTAL, reward.stockTotal())
                    .set(W_STOCK_USED, reward.stockUsed())
                    .set(W_LIMIT, reward.perAccountLimit())
                    .set(W_STARTS, utc(reward.startsAt()))
                    .set(W_EXPIRES, utc(reward.expiresAt()))
                    .set(W_STATE, reward.state())
                    .set(W_CREATED, utc(reward.createdAt()))
                    .set(W_UPDATED, utc(reward.updatedAt()))
                    .set(W_VERSION, reward.version())
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
    }

    @Override
    public boolean updateReward(GrowthReward reward, long expectedVersion) {
        Objects.requireNonNull(reward, "reward");
        return dsl.update(REWARD)
                .set(W_NAME, reward.name())
                .set(W_DESCRIPTION, reward.description())
                .set(W_COST, reward.costPoints())
                .set(W_STOCK_TOTAL, reward.stockTotal())
                .set(W_LIMIT, reward.perAccountLimit())
                .set(W_STARTS, utc(reward.startsAt()))
                .set(W_EXPIRES, utc(reward.expiresAt()))
                .set(W_STATE, reward.state())
                .set(W_UPDATED, utc(reward.updatedAt()))
                .set(W_VERSION, reward.version())
                .where(W_ID.eq(bytes(reward.id())))
                .and(W_TENANT.eq(reward.tenantId()))
                .and(W_VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public boolean lockForRedeem(long tenantId, PublicId rewardId) {
        Record row = dsl.select(W_ID)
                .from(REWARD)
                .where(W_ID.eq(bytes(rewardId)))
                .and(W_TENANT.eq(tenantId))
                .forUpdate()
                .fetchOne();
        return row != null;
    }

    @Override
    public int countQuotaUsed(long tenantId, PublicId accountId, PublicId rewardId) {
        Long total = dsl.select(count())
                .from(REDEMPTION)
                .where(D_TENANT.eq(tenantId))
                .and(D_ACCOUNT.eq(bytes(accountId)))
                .and(D_REWARD.eq(bytes(rewardId)))
                .and(D_STATE.ne(RewardRedemption.CANCELLED))
                .fetchOne(0, Long.class);
        return total == null ? 0 : total.intValue();
    }

    @Override
    public boolean claimStock(PublicId rewardId, long tenantId, Instant now) {
        Objects.requireNonNull(now, "now");
        LocalDateTime ts = utc(now);
        return dsl.update(REWARD)
                .set(W_STOCK_USED, W_STOCK_USED.plus(1))
                .set(W_UPDATED, ts)
                .set(W_VERSION, W_VERSION.plus(1))
                .where(W_ID.eq(bytes(rewardId)))
                .and(W_TENANT.eq(tenantId))
                .and(W_STATE.eq(GrowthReward.ACTIVE))
                .and(W_STARTS.isNull().or(W_STARTS.le(ts)))
                .and(W_EXPIRES.isNull().or(W_EXPIRES.gt(ts)))
                .and(W_STOCK_TOTAL.isNull().or(W_STOCK_USED.lt(W_STOCK_TOTAL)))
                .execute() == 1;
    }

    @Override
    public boolean releaseStock(PublicId rewardId, long tenantId, Instant now) {
        Objects.requireNonNull(now, "now");
        return dsl.update(REWARD)
                .set(W_STOCK_USED, W_STOCK_USED.minus(1))
                .set(W_UPDATED, utc(now))
                .set(W_VERSION, W_VERSION.plus(1))
                .where(W_ID.eq(bytes(rewardId)))
                .and(W_TENANT.eq(tenantId))
                .and(W_STOCK_USED.gt(0))
                .execute() == 1;
    }

    @Override
    public boolean insertRedemption(RewardRedemption redemption) {
        Objects.requireNonNull(redemption, "redemption");
        try {
            dsl.insertInto(REDEMPTION)
                    .set(D_ID, bytes(redemption.id()))
                    .set(D_TENANT, redemption.tenantId())
                    .set(D_ACCOUNT, bytes(redemption.accountId()))
                    .set(D_REWARD, bytes(redemption.rewardId()))
                    .set(D_REWARD_CODE, redemption.rewardCode())
                    .set(D_REWARD_NAME, redemption.rewardName())
                    .set(D_COST, redemption.costPoints())
                    .set(D_CLAIM, redemption.claimCode())
                    .set(D_IDEM, redemption.idemKey())
                    .set(D_STATE, redemption.state())
                    .set(D_CREATED, utc(redemption.createdAt()))
                    .set(D_FULFILLED, utc(redemption.fulfilledAt()))
                    .set(D_FULFILLED_BY, redemption.fulfilledBy() == null ? null : bytes(redemption.fulfilledBy()))
                    .set(D_VERSION, redemption.version())
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 撞 uk_redemption_idem = 同键重放；撞 uk_redemption_claim = 核销码碰撞。都由服务层回读/重试。
            return false;
        }
    }

    @Override
    public boolean updateRedemption(RewardRedemption redemption, long expectedVersion) {
        Objects.requireNonNull(redemption, "redemption");
        return dsl.update(REDEMPTION)
                .set(D_STATE, redemption.state())
                .set(D_FULFILLED, utc(redemption.fulfilledAt()))
                .set(D_FULFILLED_BY, redemption.fulfilledBy() == null ? null : bytes(redemption.fulfilledBy()))
                .set(D_VERSION, redemption.version())
                .where(D_ID.eq(bytes(redemption.id())))
                .and(D_TENANT.eq(redemption.tenantId()))
                .and(D_VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public Optional<RewardRedemption> findRedemptionByIdem(long tenantId, PublicId accountId, String idemKey) {
        return dsl.select(D_COLUMNS)
                .from(REDEMPTION)
                .where(D_TENANT.eq(tenantId))
                .and(D_ACCOUNT.eq(bytes(accountId)))
                .and(D_IDEM.eq(idemKey))
                .limit(1)
                .fetch(this::mapRedemption)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<RewardRedemption> findRedemptionById(long tenantId, PublicId id) {
        return dsl.select(D_COLUMNS)
                .from(REDEMPTION)
                .where(D_TENANT.eq(tenantId))
                .and(D_ID.eq(bytes(id)))
                .limit(1)
                .fetch(this::mapRedemption)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<RewardRedemption> findRedemptionByClaimCode(long tenantId, String claimCode) {
        return dsl.select(D_COLUMNS)
                .from(REDEMPTION)
                .where(D_TENANT.eq(tenantId))
                .and(D_CLAIM.eq(claimCode))
                .limit(1)
                .fetch(this::mapRedemption)
                .stream()
                .findFirst();
    }

    @Override
    public CursorPage<RewardRedemption> pageRedemptions(long tenantId, PublicId accountId, String state,
                                                        PublicId cursor, int limit) {
        List<Condition> conditions = new java.util.ArrayList<>();
        conditions.add(D_TENANT.eq(tenantId));
        if (accountId != null) {
            conditions.add(D_ACCOUNT.eq(bytes(accountId)));
        }
        if (state != null) {
            conditions.add(D_STATE.eq(state));
        }
        if (cursor != null) {
            conditions.add(D_ID.lt(bytes(cursor)));
        }
        int safeLimit = Math.max(1, limit);
        return pageOf(dsl.select(D_COLUMNS).from(REDEMPTION).where(conditions)
                .orderBy(D_ID.desc()).limit(safeLimit + 1).fetch(this::mapRedemption),
                safeLimit, row -> row.id().toString());
    }

    @Override
    public Map<PublicId, Integer> quotaUsedBy(long tenantId, PublicId accountId) {
        Map<PublicId, Integer> used = new LinkedHashMap<>();
        dsl.select(D_REWARD, count())
                .from(REDEMPTION)
                .where(D_TENANT.eq(tenantId))
                .and(D_ACCOUNT.eq(bytes(accountId)))
                .and(D_STATE.ne(RewardRedemption.CANCELLED))
                .groupBy(D_REWARD)
                .fetch()
                .forEach(row -> used.put(id(row.get(D_REWARD)), row.get(1, Integer.class)));
        return used;
    }

    private GrowthReward mapReward(Record row) {
        PublicId rewardId = IdentityValues.requireColumn(id(row.get(W_ID)), "id", "GrowthReward", null);
        return new GrowthReward(rewardId,
                IdentityValues.requireColumn(row.get(W_TENANT), "tenant_id", "GrowthReward", rewardId),
                IdentityValues.requireColumn(row.get(W_CODE), "code", "GrowthReward", rewardId),
                IdentityValues.requireColumn(row.get(W_NAME), "name", "GrowthReward", rewardId),
                row.get(W_DESCRIPTION),
                IdentityValues.requireColumn(row.get(W_COST), "cost_points", "GrowthReward", rewardId),
                row.get(W_STOCK_TOTAL),
                IdentityValues.requireColumn(row.get(W_STOCK_USED), "stock_used", "GrowthReward", rewardId),
                IdentityValues.requireColumn(row.get(W_LIMIT), "per_account_limit", "GrowthReward", rewardId),
                instant(row.get(W_STARTS)),
                instant(row.get(W_EXPIRES)),
                IdentityValues.requireColumn(row.get(W_STATE), "state", "GrowthReward", rewardId),
                IdentityValues.requireInstant(row.get(W_CREATED), "created_at", "GrowthReward", rewardId),
                IdentityValues.requireInstant(row.get(W_UPDATED), "updated_at", "GrowthReward", rewardId),
                IdentityValues.requireColumn(row.get(W_VERSION), "version", "GrowthReward", rewardId));
    }

    private RewardRedemption mapRedemption(Record row) {
        PublicId redemptionId = IdentityValues.requireColumn(id(row.get(D_ID)), "id", "RewardRedemption", null);
        byte[] operator = row.get(D_FULFILLED_BY);
        return new RewardRedemption(redemptionId,
                IdentityValues.requireColumn(row.get(D_TENANT), "tenant_id", "RewardRedemption", redemptionId),
                IdentityValues.requireColumn(id(row.get(D_ACCOUNT)), "account_id", "RewardRedemption", redemptionId),
                IdentityValues.requireColumn(id(row.get(D_REWARD)), "reward_id", "RewardRedemption", redemptionId),
                IdentityValues.requireColumn(row.get(D_REWARD_CODE), "reward_code", "RewardRedemption", redemptionId),
                IdentityValues.requireColumn(row.get(D_REWARD_NAME), "reward_name", "RewardRedemption", redemptionId),
                IdentityValues.requireColumn(row.get(D_COST), "cost_points", "RewardRedemption", redemptionId),
                IdentityValues.requireColumn(row.get(D_CLAIM), "claim_code", "RewardRedemption", redemptionId),
                IdentityValues.requireColumn(row.get(D_IDEM), "idem_key", "RewardRedemption", redemptionId),
                IdentityValues.requireColumn(row.get(D_STATE), "state", "RewardRedemption", redemptionId),
                IdentityValues.requireInstant(row.get(D_CREATED), "created_at", "RewardRedemption", redemptionId),
                instant(row.get(D_FULFILLED)),
                operator == null ? null : id(operator),
                IdentityValues.requireColumn(row.get(D_VERSION), "version", "RewardRedemption", redemptionId));
    }
}
