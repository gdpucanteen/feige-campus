package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.bytes;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.id;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireColumn;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireInstant;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.truncate;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.MembershipStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code tenant_membership} 的 jOOQ 仓储：切校授权与 viewScope 的事实来源。
 *
 * <p>两个版本列分工明确，混用就是事故：
 * <ul>
 *   <li>{@code version}（V1）是行乐观锁，{@link #update(TenantMembership, long)} 的 CAS 谓词与
 *       {@code SET version = expected + 1} 只用它；</li>
 *   <li>{@code tenant_version}（V9）是业务版本，令牌 claim 与它比对来判定"切校后旧 token 是否还在流通"，
 *       由 {@link TenantMembership#enteredAt} 递增，本类只写不解释。</li>
 * </ul>
 *
 * <p>{@code tenant_id} 与 {@code school_id} 是同一件事的两种叫法（V1 用租户列名，聚合用学校语义），
 * 一律 BIGINT 明文——它是索引列，加密就无法做等值收窄；平台级关系用哨兵 0 落同一列。
 *
 * <p><b>与端口契约的偏差（已在 V1 侧成事实，需要 V10 收口）</b>：端口 javadoc 要求
 * {@code (account_id, school_id)} 唯一，实际索引是 {@code uk_membership (tenant_id, account_id, role)}，
 * 角色进了唯一键。后果是同一账号在同一学校可以并存两条不同角色的关系，而
 * {@link #find(PublicId, long)} 只有一条返回。这里按 {@code id} 升序取最早的一条（自注册时授的
 * {@code STUDENT} 关系），并在 javadoc 与单测里把这个选择固定下来，不做"随机命中一条"的暧昧实现。
 */
public final class JooqTenantMembershipRepository implements TenantMembershipRepository {

    private static final Table<?> MEMBERSHIP = table(name("tenant_membership"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> ROLE = field(name("role"), String.class);
    private static final Field<LocalDateTime> GRANTED_AT = field(name("granted_at"), LocalDateTime.class);
    private static final Field<byte[]> GRANTED_BY = field(name("granted_by"), byte[].class);
    private static final Field<LocalDateTime> REVOKED_AT = field(name("revoked_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<Long> TENANT_VERSION = field(name("tenant_version"), Long.class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<Boolean> PLATFORM_WIDE = field(name("platform_wide"), Boolean.class);
    private static final Field<String> STATUS_REASON = field(name("status_reason"), String.class);

    /** {@code status_reason} 列宽 VARCHAR(512)。 */
    static final int REASON_WIDTH = 512;

    /** 显式投影：内联表没有列元数据，{@code *} 读回的 DATETIME(6) 会变成 java.sql.Timestamp。 */
    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ACCOUNT_ID, ROLE, GRANTED_BY, GRANTED_AT, REVOKED_AT,
            VERSION, TENANT_VERSION, STATUS, PLATFORM_WIDE, STATUS_REASON};

    private final DSLContext dsl;

    public JooqTenantMembershipRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<TenantMembership> find(PublicId accountId, long schoolId) {
        Objects.requireNonNull(accountId, "accountId");
        // 唯一键含 role，同校可能并存多条角色关系：按 id 升序取最早一条，保证多次读取结果稳定。
        return dsl.select(COLUMNS).from(MEMBERSHIP)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .and(TENANT_ID.eq(schoolId))
                .orderBy(ID.asc())
                .limit(1)
                .fetch(JooqTenantMembershipRepository::map)
                .stream()
                .findFirst();
    }

    @Override
    public List<TenantMembership> listByAccount(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return dsl.select(COLUMNS).from(MEMBERSHIP)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .orderBy(ID.asc())
                .fetch(JooqTenantMembershipRepository::map);
    }

    @Override
    public List<TenantMembership> listBySchool(long schoolId, int limit) {
        return dsl.select(COLUMNS).from(MEMBERSHIP)
                .where(TENANT_ID.eq(schoolId))
                .orderBy(ID.asc())
                .limit(Math.max(1, limit))
                .fetch(JooqTenantMembershipRepository::map);
    }

    @Override
    public TenantMembership insert(TenantMembership membership) {
        Objects.requireNonNull(membership, "membership");
        requireFreshVersion(membership.version(), "账号-学校关系", membership.membershipId());
        try {
            dsl.insertInto(MEMBERSHIP)
                    .set(ID, UuidBytes.toBytes(membership.membershipId().uuid()))
                    .set(TENANT_ID, membership.schoolId())
                    .set(ACCOUNT_ID, UuidBytes.toBytes(membership.accountId().uuid()))
                    .set(ROLE, membership.role().name())
                    .set(GRANTED_BY, bytes(membership.grantedBy()))
                    .set(GRANTED_AT, utc(membership.grantedAt()))
                    .set(REVOKED_AT, utc(membership.revokedAt()))
                    .set(VERSION, membership.version())
                    .set(TENANT_VERSION, membership.tenantVersion())
                    .set(STATUS, membership.status().name())
                    .set(PLATFORM_WIDE, membership.platformWide())
                    .set(STATUS_REASON, truncate(membership.statusReason(), REASON_WIDTH))
                    .execute();
        } catch (RuntimeException ex) {
            // INSERT IGNORE 会把列宽溢出、非空违规这类真 bug 一起降级成 warning，
            // 表现出来就是"0 行受影响 → 已存在"。只有数据库明确判定的唯一键冲突才走下面的分类。
            if (!IdentityValues.isDuplicateKey(ex)) {
                throw ex;
            }
                // uk_membership 命中：并发重复授权（或同校多角色以外的重复），必须转成稳定的 409。
                throw ErrorCode.CONFLICT.of("账号 " + membership.accountId() + " 与学校 " + membership.schoolId()
                        + " 的关系已存在（uk_membership (tenant_id, account_id, role) 冲突）");
        }
        return membership;
    }

    @Override
    public TenantMembership update(TenantMembership next, long expectedVersion) {
        Objects.requireNonNull(next, "next");
        requireNextVersion(next.version(), expectedVersion + 1, "账号-学校关系", next.membershipId());
        int affected = dsl.update(MEMBERSHIP)
                .set(TENANT_ID, next.schoolId())
                .set(ACCOUNT_ID, UuidBytes.toBytes(next.accountId().uuid()))
                .set(ROLE, next.role().name())
                .set(GRANTED_BY, bytes(next.grantedBy()))
                .set(GRANTED_AT, utc(next.grantedAt()))
                .set(REVOKED_AT, utc(next.revokedAt()))
                .set(TENANT_VERSION, next.tenantVersion())
                .set(STATUS, next.status().name())
                .set(PLATFORM_WIDE, next.platformWide())
                .set(STATUS_REASON, truncate(next.statusReason(), REASON_WIDTH))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.membershipId().uuid())))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("账号-学校关系 " + next.membershipId()
                    + " 乐观锁冲突：期望 version=" + expectedVersion);
        }
        return next;
    }

    static TenantMembership map(Record row) {
        PublicId membershipId = requireColumn(id(row.get(ID)), "id", "账号-学校关系", null);
        Long schoolId = requireColumn(row.get(TENANT_ID), "tenant_id", "账号-学校关系", membershipId);
        PublicId accountId = requireColumn(id(row.get(ACCOUNT_ID)), "account_id", "账号-学校关系", membershipId);
        String role = requireColumn(row.get(ROLE), "role", "账号-学校关系", membershipId);
        String status = requireColumn(row.get(STATUS), "status", "账号-学校关系", membershipId);
        return new TenantMembership(membershipId, accountId, schoolId,
                ActorRole.valueOf(role.trim().toUpperCase(Locale.ROOT)),
                MembershipStatus.valueOf(status.trim().toUpperCase(Locale.ROOT)),
                requireColumn(row.get(TENANT_VERSION), "tenant_version", "账号-学校关系", membershipId),
                Boolean.TRUE.equals(row.get(PLATFORM_WIDE)),
                id(row.get(GRANTED_BY)),
                requireInstant(row.get(GRANTED_AT), "granted_at", "账号-学校关系", membershipId),
                IdentityValues.instant(row.get(REVOKED_AT)),
                row.get(STATUS_REASON),
                requireColumn(row.get(VERSION), "version", "账号-学校关系", membershipId));
    }
}
