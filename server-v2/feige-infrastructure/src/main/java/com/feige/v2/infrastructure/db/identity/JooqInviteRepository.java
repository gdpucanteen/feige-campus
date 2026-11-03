package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.bytes;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.id;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.instant;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.utc;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.min;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.sum;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.InviteCode;
import com.feige.v2.identity.domain.InviteRedemption;
import com.feige.v2.identity.domain.InviteTierAward;
import com.feige.v2.identity.domain.InviterRank;
import com.feige.v2.identity.port.InviteRepository;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code invite_code} / {@code invite_redemption} / {@code invite_tier_award} 的 jOOQ 仓储（V133 + V136 + V140）。
 *
 * <p>三条裁决都在 SQL 上：次数自增是单行条件 UPDATE（{@link #claimUse}），
 * 一人一次由 {@code uk_invite_invitee} 的唯一键冲突裁决，一档一次由 {@code uk_tier_award} 裁决。
 * 应用层预读不算裁决，只用来生成错误消息与进度视图。
 *
 * <p>排行榜那三条（{@code rankInviters / inviterRankOf / countInvitersAbove}）是纯读聚合，
 * 全部先按 {@code tenant_id} 等值过滤再分组——跨校的行永远进不了同一个分组，租户轴由 SQL
 * 自己守住，不靠调用方记得传。
 */
public final class JooqInviteRepository implements InviteRepository {

    private static final Table<?> CODE = table(name("invite_code"));
    private static final Field<byte[]> C_ID = field(name("id"), byte[].class);
    private static final Field<Long> C_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> C_INVITER = field(name("inviter_id"), byte[].class);
    private static final Field<String> C_CODE = field(name("code"), String.class);
    private static final Field<String> C_STATE = field(name("state"), String.class);
    private static final Field<Integer> C_MAX_USES = field(name("max_uses"), Integer.class);
    private static final Field<Integer> C_USED = field(name("used_count"), Integer.class);
    private static final Field<LocalDateTime> C_EXPIRES = field(name("expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> C_CREATED = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> C_UPDATED = field(name("updated_at"), LocalDateTime.class);
    private static final Field<Long> C_VERSION = field(name("version"), Long.class);
    private static final Field<?>[] C_COLUMNS = {C_ID, C_TENANT, C_INVITER, C_CODE, C_STATE, C_MAX_USES, C_USED,
            C_EXPIRES, C_CREATED, C_UPDATED, C_VERSION};

    private static final Table<?> REDEMPTION = table(name("invite_redemption"));
    private static final Field<byte[]> R_ID = field(name("id"), byte[].class);
    private static final Field<Long> R_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> R_CODE = field(name("code_id"), byte[].class);
    private static final Field<byte[]> R_INVITER = field(name("inviter_id"), byte[].class);
    private static final Field<byte[]> R_INVITEE = field(name("invitee_id"), byte[].class);
    private static final Field<Integer> R_INVITER_POINTS = field(name("inviter_points"), Integer.class);
    private static final Field<Integer> R_INVITEE_POINTS = field(name("invitee_points"), Integer.class);
    private static final Field<LocalDateTime> R_CREATED = field(name("created_at"), LocalDateTime.class);
    private static final Field<?>[] R_COLUMNS = {R_ID, R_TENANT, R_CODE, R_INVITER, R_INVITEE,
            R_INVITER_POINTS, R_INVITEE_POINTS, R_CREATED};

    private static final Table<?> TIER_AWARD = table(name("invite_tier_award"));
    private static final Field<byte[]> A_ID = field(name("id"), byte[].class);
    private static final Field<Long> A_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> A_ACCOUNT = field(name("account_id"), byte[].class);
    private static final Field<Integer> A_TIER = field(name("tier"), Integer.class);
    private static final Field<Integer> A_THRESHOLD = field(name("threshold"), Integer.class);
    private static final Field<Integer> A_BONUS = field(name("bonus_points"), Integer.class);
    private static final Field<Integer> A_INVITED = field(name("invited_count"), Integer.class);
    private static final Field<LocalDateTime> A_CREATED = field(name("created_at"), LocalDateTime.class);
    private static final Field<?>[] A_COLUMNS = {A_ID, A_TENANT, A_ACCOUNT, A_TIER, A_THRESHOLD, A_BONUS,
            A_INVITED, A_CREATED};

    private final DSLContext dsl;

    public JooqInviteRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<InviteCode> findActiveByInviter(long tenantId, PublicId inviterId) {
        return dsl.select(C_COLUMNS)
                .from(CODE)
                .where(C_TENANT.eq(tenantId))
                .and(C_INVITER.eq(bytes(inviterId)))
                .and(C_STATE.eq(InviteCode.ACTIVE))
                .limit(1)
                .fetch(this::mapCode)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<InviteCode> findByCode(String code) {
        return dsl.select(C_COLUMNS)
                .from(CODE)
                .where(C_CODE.eq(code))
                .limit(1)
                .fetch(this::mapCode)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<InviteCode> lockByCode(String code) {
        // 唯一键等值 + FOR UPDATE：只锁命中的那一条记录，把同码并发兑换排在锁后面。
        // 这样事务里之后的普通读（邀请人数计数）用的是取锁之后建立的读视图，不会偏旧。
        return dsl.select(C_COLUMNS)
                .from(CODE)
                .where(C_CODE.eq(code))
                .limit(1)
                .forUpdate()
                .fetch(this::mapCode)
                .stream()
                .findFirst();
    }

    @Override
    public boolean insertCode(InviteCode code) {
        Objects.requireNonNull(code, "code");
        try {
            dsl.insertInto(CODE)
                    .set(C_ID, bytes(code.id()))
                    .set(C_TENANT, code.tenantId())
                    .set(C_INVITER, bytes(code.inviterId()))
                    .set(C_CODE, code.code())
                    .set(C_STATE, code.state())
                    .set(C_MAX_USES, code.maxUses())
                    .set(C_USED, code.usedCount())
                    .set(C_EXPIRES, utc(code.expiresAt()))
                    .set(C_CREATED, utc(code.createdAt()))
                    .set(C_UPDATED, utc(code.updatedAt()))
                    .set(C_VERSION, code.version())
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 撞 uk_invite_code = 随机码碰撞；撞 uk_invite_active_inviter = 并发建码。
            // 两种都让服务层回读/重试，不在这里猜是哪一种。
            return false;
        }
    }

    @Override
    public boolean updateCode(InviteCode code, long expectedVersion) {
        Objects.requireNonNull(code, "code");
        return dsl.update(CODE)
                .set(C_STATE, code.state())
                .set(C_USED, code.usedCount())
                .set(C_EXPIRES, utc(code.expiresAt()))
                .set(C_UPDATED, utc(code.updatedAt()))
                .set(C_VERSION, code.version())
                .where(C_ID.eq(bytes(code.id())))
                .and(C_TENANT.eq(code.tenantId()))
                .and(C_VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public boolean claimUse(PublicId codeId, long tenantId, Instant now) {
        Objects.requireNonNull(now, "now");
        return dsl.update(CODE)
                .set(C_USED, C_USED.plus(1))
                .set(C_UPDATED, utc(now))
                .set(C_VERSION, C_VERSION.plus(1))
                .where(C_ID.eq(bytes(codeId)))
                .and(C_TENANT.eq(tenantId))
                .and(C_STATE.eq(InviteCode.ACTIVE))
                .and(C_USED.lt(C_MAX_USES))
                .and(C_EXPIRES.isNull().or(C_EXPIRES.gt(utc(now))))
                .execute() == 1;
    }

    @Override
    public boolean insertRedemption(InviteRedemption redemption) {
        Objects.requireNonNull(redemption, "redemption");
        try {
            dsl.insertInto(REDEMPTION)
                    .set(R_ID, bytes(redemption.id()))
                    .set(R_TENANT, redemption.tenantId())
                    .set(R_CODE, bytes(redemption.codeId()))
                    .set(R_INVITER, bytes(redemption.inviterId()))
                    .set(R_INVITEE, bytes(redemption.inviteeId()))
                    .set(R_INVITER_POINTS, redemption.inviterPoints())
                    .set(R_INVITEE_POINTS, redemption.inviteePoints())
                    .set(R_CREATED, utc(redemption.createdAt()))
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
    public Optional<InviteRedemption> findRedemptionByInvitee(PublicId inviteeId) {
        return dsl.select(R_COLUMNS)
                .from(REDEMPTION)
                .where(R_INVITEE.eq(bytes(inviteeId)))
                .limit(1)
                .fetch(this::mapRedemption)
                .stream()
                .findFirst();
    }

    @Override
    public List<InviteRedemption> listRedemptionsByInviter(long tenantId, PublicId inviterId) {
        // 按兑换时间升序：视图按"邀请的先后"排被邀请人，早邀请的排前面。
        return dsl.select(R_COLUMNS)
                .from(REDEMPTION)
                .where(R_TENANT.eq(tenantId))
                .and(R_INVITER.eq(bytes(inviterId)))
                .orderBy(R_CREATED.asc())
                .fetch(this::mapRedemption);
    }

    private InviteRedemption mapRedemption(Record row) {
        return new InviteRedemption(
                IdentityValues.requireColumn(id(row.get(R_ID)), "id", "InviteRedemption", null),
                IdentityValues.requireColumn(row.get(R_TENANT), "tenant_id", "InviteRedemption", null),
                IdentityValues.requireColumn(id(row.get(R_CODE)), "code_id", "InviteRedemption", null),
                IdentityValues.requireColumn(id(row.get(R_INVITER)), "inviter_id", "InviteRedemption", null),
                IdentityValues.requireColumn(id(row.get(R_INVITEE)), "invitee_id", "InviteRedemption", null),
                IdentityValues.requireColumn(row.get(R_INVITER_POINTS), "inviter_points",
                        "InviteRedemption", null),
                IdentityValues.requireColumn(row.get(R_INVITEE_POINTS), "invitee_points",
                        "InviteRedemption", null),
                IdentityValues.requireInstant(row.get(R_CREATED), "created_at", "InviteRedemption", null));
    }

    @Override
    public long countRedemptions(long tenantId, PublicId inviterId) {
        Long total = dsl.select(count())
                .from(REDEMPTION)
                .where(R_TENANT.eq(tenantId))
                .and(R_INVITER.eq(bytes(inviterId)))
                .fetchOne(0, Long.class);
        return total == null ? 0L : total;
    }

    @Override
    public long sumInviterPoints(long tenantId, PublicId inviterId) {
        Long total = dsl.select(sum(R_INVITER_POINTS))
                .from(REDEMPTION)
                .where(R_TENANT.eq(tenantId))
                .and(R_INVITER.eq(bytes(inviterId)))
                .fetchOne(0, Long.class);
        return total == null ? 0L : total;
    }

    @Override
    public boolean insertTierAward(InviteTierAward award) {
        Objects.requireNonNull(award, "award");
        try {
            dsl.insertInto(TIER_AWARD)
                    .set(A_ID, bytes(award.id()))
                    .set(A_TENANT, award.tenantId())
                    .set(A_ACCOUNT, bytes(award.accountId()))
                    .set(A_TIER, award.tier())
                    .set(A_THRESHOLD, award.threshold())
                    .set(A_BONUS, award.bonusPoints())
                    .set(A_INVITED, Math.toIntExact(award.invitedCount()))
                    .set(A_CREATED, utc(award.createdAt()))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 撞 uk_tier_award：这一档在这个校内已经发过。调用方据此不发放积分。
            return false;
        }
    }

    @Override
    public List<InviteTierAward> listTierAwards(long tenantId, PublicId accountId) {
        return dsl.select(A_COLUMNS)
                .from(TIER_AWARD)
                .where(A_TENANT.eq(tenantId))
                .and(A_ACCOUNT.eq(bytes(accountId)))
                .orderBy(A_TIER.asc())
                .fetch(row -> new InviteTierAward(
                        IdentityValues.requireColumn(id(row.get(A_ID)), "id", "InviteTierAward", null),
                        IdentityValues.requireColumn(row.get(A_TENANT), "tenant_id", "InviteTierAward", null),
                        IdentityValues.requireColumn(id(row.get(A_ACCOUNT)), "account_id", "InviteTierAward", null),
                        IdentityValues.requireColumn(row.get(A_TIER), "tier", "InviteTierAward", null),
                        IdentityValues.requireColumn(row.get(A_THRESHOLD), "threshold", "InviteTierAward", null),
                        IdentityValues.requireColumn(row.get(A_BONUS), "bonus_points", "InviteTierAward", null),
                        IdentityValues.requireColumn(row.get(A_INVITED), "invited_count", "InviteTierAward", null),
                        IdentityValues.requireInstant(row.get(A_CREATED), "created_at", "InviteTierAward", null)));
    }

    @Override
    public List<InviterRank> rankInviters(long tenantId, Instant fromInclusive, int limit) {
        Objects.requireNonNull(fromInclusive, "fromInclusive");
        if (limit <= 0) {
            throw new IllegalArgumentException("排行榜行数上限必须为正数，得到 " + limit);
        }
        // ORDER BY 用聚合表达式本身而不是 select 别名：别名能不能在 ORDER BY 里引用是方言差异，
        // 而 count(*) / min(created_at) 在两条方言上都成立，不必赌 MySQL 的别名可见性。
        return dsl.select(R_INVITER, count().as("invited_count"), min(R_CREATED).as("first_invited_at"))
                .from(REDEMPTION)
                .where(R_TENANT.eq(tenantId))
                .and(R_CREATED.ge(utc(fromInclusive)))
                .groupBy(R_INVITER)
                .orderBy(count().desc(), min(R_CREATED).asc())
                .limit(limit)
                .fetch(JooqInviteRepository::mapRank);
    }

    @Override
    public Optional<InviterRank> inviterRankOf(long tenantId, PublicId inviterId, Instant fromInclusive) {
        Objects.requireNonNull(fromInclusive, "fromInclusive");
        // 分组后没有匹配行就是零行（不会回一条 count=0 的行），因此"窗口内没邀请过"天然是 empty。
        return dsl.select(R_INVITER, count().as("invited_count"), min(R_CREATED).as("first_invited_at"))
                .from(REDEMPTION)
                .where(R_TENANT.eq(tenantId))
                .and(R_INVITER.eq(bytes(inviterId)))
                .and(R_CREATED.ge(utc(fromInclusive)))
                .groupBy(R_INVITER)
                .limit(1)
                .fetch(JooqInviteRepository::mapRank)
                .stream()
                .findFirst();
    }

    @Override
    public long countInvitersAbove(long tenantId, long invitedCount, Instant fromInclusive) {
        Objects.requireNonNull(fromInclusive, "fromInclusive");
        if (invitedCount < 0) {
            throw new IllegalArgumentException("比较基准不能为负，得到 " + invitedCount);
        }
        // 派生表而不是 HAVING count(?) ：把"别人的分组成绩"当行来数，只在 SQL 里做一次分组，
        // 应用层不参与计数，也不会因为窗口内人多而把分数搬到内存。
        Table<?> ranked = dsl.select(R_INVITER.as("inviter"), count().as("invited_count"))
                .from(REDEMPTION)
                .where(R_TENANT.eq(tenantId))
                .and(R_CREATED.ge(utc(fromInclusive)))
                .groupBy(R_INVITER)
                .asTable("ranked");
        Long total = dsl.select(count())
                .from(ranked)
                .where(field(name("invited_count"), Long.class).gt(invitedCount))
                .fetchOne(0, Long.class);
        return total == null ? 0L : total;
    }

    private static InviterRank mapRank(Record row) {
        // 位置取值：这三列的"身份"由 select 列表的顺序定义，用名字再造一个 Field 去比等值，
        // 赌的是 count() 的 Number 与 Long.class 相等——那条判据不该靠类型协变的巧合。
        PublicId inviterId = IdentityValues.requireColumn(id(row.get(0, byte[].class)), "inviter_id",
                "InviterRank", null);
        Long invitedCount = IdentityValues.requireColumn(row.get(1, Long.class), "invited_count",
                "InviterRank", inviterId);
        return new InviterRank(inviterId, invitedCount,
                IdentityValues.requireInstant(row.get(2, LocalDateTime.class), "first_invited_at", "InviterRank",
                        inviterId));
    }

    private InviteCode mapCode(Record row) {
        PublicId codeId = IdentityValues.requireColumn(id(row.get(C_ID)), "id", "InviteCode", null);
        return new InviteCode(codeId,
                IdentityValues.requireColumn(row.get(C_TENANT), "tenant_id", "InviteCode", codeId),
                IdentityValues.requireColumn(id(row.get(C_INVITER)), "inviter_id", "InviteCode", codeId),
                IdentityValues.requireColumn(row.get(C_CODE), "code", "InviteCode", codeId),
                IdentityValues.requireColumn(row.get(C_STATE), "state", "InviteCode", codeId),
                IdentityValues.requireColumn(row.get(C_MAX_USES), "max_uses", "InviteCode", codeId),
                IdentityValues.requireColumn(row.get(C_USED), "used_count", "InviteCode", codeId),
                instant(row.get(C_EXPIRES)),
                IdentityValues.requireInstant(row.get(C_CREATED), "created_at", "InviteCode", codeId),
                IdentityValues.requireInstant(row.get(C_UPDATED), "updated_at", "InviteCode", codeId),
                IdentityValues.requireColumn(row.get(C_VERSION), "version", "InviteCode", codeId));
    }
}
