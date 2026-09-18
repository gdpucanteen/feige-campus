package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.MembershipStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqTenantMembershipRepository} 的 SQL 与映射断言。
 *
 * <p>重点锁三件事：{@code version}（行锁）与 {@code tenant_version}（业务版本）不得混用、
 * 平台级哨兵关系（tenant_id = 0）能原样往返、以及同校多角色时列表读取保持
 * {@code ORDER BY id ASC} 的确定性次序（唯一键 {@code (tenant_id, account_id, role)} 允许并存，
 * 生效选择由应用层 MembershipSelection 统一回答，HANDOFF §2.3）。
 */
class JooqTenantMembershipRepositoryTest {

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> ROLE = field(name("role"), String.class);
    private static final Field<byte[]> GRANTED_BY = field(name("granted_by"), byte[].class);
    private static final Field<LocalDateTime> GRANTED_AT = field(name("granted_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> REVOKED_AT = field(name("revoked_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<Long> TENANT_VERSION = field(name("tenant_version"), Long.class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<Boolean> PLATFORM_WIDE = field(name("platform_wide"), Boolean.class);
    private static final Field<String> STATUS_REASON = field(name("status_reason"), String.class);
    private static final Field<?>[] ROW = {ID, TENANT_ID, ACCOUNT_ID, ROLE, GRANTED_BY, GRANTED_AT, REVOKED_AT,
            VERSION, TENANT_VERSION, STATUS, PLATFORM_WIDE, STATUS_REASON};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqTenantMembershipRepository repository = new JooqTenantMembershipRepository(db.dsl());

    @Test
    @DisplayName("关系行按两个版本列分别还原：切校版本与行版本互不替换")
    void mapsBothVersions() {
        PublicId membershipId = PublicId.random();
        PublicId accountId = PublicId.random();
        PublicId granter = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(membershipId.uuid()), 7L,
                UuidBytes.toBytes(accountId.uuid()), "SCHOOL_ADMIN", UuidBytes.toBytes(granter.uuid()), UTC_T0,
                null, 4L, 9L, "ACTIVE", false, null});

        TenantMembership loaded = repository.findAllByAccountAndTenant(accountId, 7L).stream().findFirst()
                .orElseThrow();

        assertThat(loaded.membershipId()).isEqualTo(membershipId);
        assertThat(loaded.accountId()).isEqualTo(accountId);
        assertThat(loaded.schoolId()).isEqualTo(7L);
        assertThat(loaded.role()).isEqualTo(ActorRole.SCHOOL_ADMIN);
        assertThat(loaded.status()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(loaded.tenantVersion()).isEqualTo(9L);
        assertThat(loaded.version()).isEqualTo(4L);
        assertThat(loaded.platformWide()).isFalse();
        assertThat(loaded.grantedBy()).isEqualTo(granter);
        assertThat(loaded.grantedAt()).isEqualTo(T0);
        assertThat(loaded.revokedAt()).isNull();
        assertThat(loaded.canSwitchInto()).isTrue();
    }

    @Test
    @DisplayName("平台级哨兵关系（tenant_id = 0）原样往返，且不被当成可切入的学校")
    void platformWideSentinelRoundTrips() {
        PublicId membershipId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(membershipId.uuid()), 0L,
                UuidBytes.toBytes(accountId.uuid()), "PLATFORM_ADMIN", UuidBytes.toBytes(accountId.uuid()), UTC_T0,
                null, 1L, 1L, "ACTIVE", true, "跨校只读"});

        TenantMembership loaded = repository.findAllByAccountAndTenant(accountId, 0L).stream().findFirst()
                .orElseThrow();

        assertThat(loaded.platformWide()).isTrue();
        assertThat(loaded.schoolId()).isZero();
        assertThat(loaded.role().platformWide()).as("服务层靠这个角色把哨兵折成 PLATFORM_SCOPE").isTrue();
        assertThat(loaded.canSwitchInto()).isFalse();
        // 原来这里断言 contributesToViewScope() 为 true，与租户聚合的定义相反：
        // TenantMembership#contributesToViewScope() 明确排除 platformWide 行，因为平台级关系
        // 授予的是"全量哨兵"而不是把学校 0 计入显式列表——TenantApplicationService#assemble 就是
        // if (platformWide()) 加哨兵 / else if (contributesToViewScope()) 加 schoolId 两支。
        // 断言 true 等于要求第二条分支为死代码，也会让 viewScope 同时收下 0 与"学校 0"。
        assertThat(loaded.contributesToViewScope()).as("哨兵关系不走显式学校集合那一支").isFalse();
    }

    @Test
    @DisplayName("唯一键含 role，同校可能并存多条：findAll 全量返回且按 id 升序，不替调用方做选择")
    void findAllReturnsEveryRoleInIdOrder() {
        PublicId accountId = PublicId.random();
        PublicId earliest = PublicId.random();
        PublicId later = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(earliest.uuid()), 8L,
                UuidBytes.toBytes(accountId.uuid()), "STUDENT", null, UTC_T0, null, 1L, 1L, "ACTIVE", false, null},
                new Object[] {UuidBytes.toBytes(later.uuid()), 8L, UuidBytes.toBytes(accountId.uuid()),
                        "MODERATOR", null, UTC_T0, null, 1L, 1L, "ACTIVE", false, null});

        List<TenantMembership> loaded = repository.findAllByAccountAndTenant(accountId, 8L);

        assertThat(loaded).as("同校两条角色关系必须都被返回，丢弃任何一条都会让授权凭空消失").hasSize(2);
        assertThat(loaded).extracting(TenantMembership::membershipId)
                .as("读取次序固定为 id 升序，给 MembershipSelection 稳定输入")
                .containsExactly(earliest, later);
        assertThat(loaded).extracting(TenantMembership::role).containsExactly(ActorRole.STUDENT,
                ActorRole.MODERATOR);
        assertThat(db.wherePart()).contains("`account_id` = ?").contains("`tenant_id` = ?");
        assertThat(db.lastSql()).containsIgnoringCase("order by `id` asc");
        assertThat(db.lastSql()).as("不再由仓储 tie-break，禁止 limit 1").doesNotContainIgnoringCase("limit");
    }

    @Test
    @DisplayName("find/list 的谓词与排序：按 account_id 收窄并按 id（UUIDv7 时间序）排")
    void queriesUseIdOrdering() {
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW);
        repository.listByAccount(accountId);
        assertThat(db.wherePart()).contains("`account_id` = ?");
        assertThat(db.lastSql()).containsIgnoringCase("order by `id` asc");

        db.enqueueRows(ROW);
        repository.listBySchool(9L, 20);
        assertThat(db.wherePart()).contains("`tenant_id` = ?");
        assertThat(db.lastBindings()).containsExactly(9L, 20L);
    }

    @Test
    @DisplayName("findAll 的谓词同时绑账号与学校，全量返回不带 limit")
    void findAllBindsBothKeys() {
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW);

        repository.findAllByAccountAndTenant(accountId, 11L);

        assertThat(db.wherePart()).contains("`account_id` = ?").contains("`tenant_id` = ?");
        assertThat(db.lastBindings()).containsExactly(UuidBytes.toBytes(accountId.uuid()), 11L);
    }

    @Test
    @DisplayName("insert 写满 12 列且只插不改")
    void insertWritesFullRow() {
        PublicId membershipId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueUpdateCount(1);

        repository.insert(TenantMembership.grant(membershipId, accountId, 12L, ActorRole.STUDENT, accountId, T0));

        assertThat(db.lastSql()).containsIgnoringCase("insert into `tenant_membership`");
        assertThat(db.lastBindings()).containsExactly(
                UuidBytes.toBytes(membershipId.uuid()), 12L, UuidBytes.toBytes(accountId.uuid()), "STUDENT",
                UuidBytes.toBytes(accountId.uuid()), UTC_T0, null, 1L, 1L, "ACTIVE", false, null);
    }

    @Test
    @DisplayName("uk_membership 命中：0 行转 CONFLICT 并点名三元组")
    void insertSurfacesUniqueKey() {
        PublicId membershipId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueDuplicateKey("uk_membership");

        assertRejected(ErrorCode.CONFLICT, "uk_membership",
                () -> repository.insert(
                        TenantMembership.grant(membershipId, accountId, 13L, ActorRole.STUDENT, accountId, T0)));
    }

    @Test
    @DisplayName("update：CAS 只认行 version，tenant_version 作为业务事实一起写")
    void updateSeparatesTheTwoVersions() {
        PublicId membershipId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueUpdateCount(1);
        TenantMembership granted = TenantMembership.grant(membershipId, accountId, 14L, ActorRole.STUDENT,
                accountId, T0);

        repository.update(granted.enteredAt(T0), granted.version());

        assertThat(db.setPart()).contains("`tenant_version` = ?").contains("`version` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`version` = ?");
        // tenant_version 1→2（业务），version 1→2（CAS）：两者同值但语义不同，谓词只认后者。
        assertThat(db.lastBindings()).containsExactly(14L, UuidBytes.toBytes(accountId.uuid()), "STUDENT",
                UuidBytes.toBytes(accountId.uuid()), UTC_T0, null, 2L, "ACTIVE", false, null, 2L,
                UuidBytes.toBytes(membershipId.uuid()), 1L);
    }

    @Test
    @DisplayName("撤权写回 revoked_at 与原因；零影响行数报乐观锁冲突")
    void updateThrowsOnCasConflict() {
        PublicId membershipId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueUpdateCount(0);
        TenantMembership granted = TenantMembership.grant(membershipId, accountId, 15L, ActorRole.MODERATOR,
                accountId, T0);
        TenantMembership revoked = granted.changeStatus(MembershipStatus.REVOKED, accountId, "离岗", T0);

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "账号-学校关系",
                () -> repository.update(revoked, granted.version()));
    }

    @Test
    @DisplayName("撤销状态必须有 revoked_at：映射回的行保留该事实")
    void revokedMembershipKeepsRevokedAt() {
        PublicId membershipId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(membershipId.uuid()), 16L,
                UuidBytes.toBytes(accountId.uuid()), "MODERATOR", UuidBytes.toBytes(accountId.uuid()), UTC_T0,
                UTC_T0, 3L, 2L, "REVOKED", false, "离岗"});

        TenantMembership loaded = repository.findAllByAccountAndTenant(accountId, 16L).stream().findFirst()
                .orElseThrow();

        assertThat(loaded.status()).isEqualTo(MembershipStatus.REVOKED);
        assertThat(loaded.revokedAt()).isEqualTo(T0);
        assertThat(loaded.canSwitchInto()).isFalse();
        assertThat(loaded.statusReason()).isEqualTo("离岗");
    }

    @Test
    @DisplayName("V9 新增列没回填时（tenant_version / status 为 NULL）报可定位错误")
    void nullV9ColumnFailsLoudly() {
        PublicId membershipId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(membershipId.uuid()), 17L,
                UuidBytes.toBytes(accountId.uuid()), "STUDENT", null, UTC_T0, null, 1L, null, "ACTIVE", false, null});

        assertRejected(ErrorCode.INTERNAL_ERROR, "tenant_version",
                () -> repository.findAllByAccountAndTenant(accountId, 17L));
    }

    @Test
    @DisplayName("listByAccount 不受 limit 影响：整账号的关系一次取完")
    void listByAccountReturnsAll() {
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW,
                new Object[] {UuidBytes.toBytes(PublicId.random().uuid()), 21L, UuidBytes.toBytes(accountId.uuid()),
                        "STUDENT", null, UTC_T0, null, 1L, 1L, "ACTIVE", false, null},
                new Object[] {UuidBytes.toBytes(PublicId.random().uuid()), 0L, UuidBytes.toBytes(accountId.uuid()),
                        "PLATFORM_ADMIN", null, UTC_T0, null, 1L, 1L, "ACTIVE", true, null});

        List<TenantMembership> loaded = repository.listByAccount(accountId);

        assertThat(loaded).hasSize(2);
        assertThat(loaded).extracting(TenantMembership::platformWide).containsExactly(false, true);
        assertThat(db.lastBindings()).containsExactly(UuidBytes.toBytes(accountId.uuid()));
    }
}
