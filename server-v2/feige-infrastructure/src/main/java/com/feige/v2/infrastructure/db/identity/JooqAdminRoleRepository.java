package com.feige.v2.infrastructure.db.identity;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.AdminRole;
import com.feige.v2.identity.port.AdminRoleRepository;
import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code admin_role} / {@code admin_role_permission} / {@code admin_account_role} 的 jOOQ 实现（V72）。
 *
 * <p>三条易错点：
 * <ul>
 *   <li>{@link #update} 是 CAS：{@code WHERE id = ? AND version = ?}，0 行即
 *       {@code OPTIMISTIC_LOCK_CONFLICT}——并发改名/停用不许后写覆盖先写；</li>
 *   <li>{@link #replacePermissions} 先删后插（调用方事务同界）；批量插入单语句多 values；</li>
 *   <li>{@link #assign} 命中唯一键 {@code (tenant_id, account_id)} 时转改派（先删后插同语句批次），
 *       而不是把唯一键冲突伪装成成功。</li>
 * </ul>
 */
public final class JooqAdminRoleRepository implements AdminRoleRepository {

    private static final Table<?> ROLE = table(name("admin_role"));
    private static final Table<?> ROLE_PERMISSION = table(name("admin_role_permission"));
    private static final Table<?> ACCOUNT_ROLE = table(name("admin_account_role"));

    private static final Field<byte[]> ROLE_ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> NAME = field(name("name"), String.class);
    private static final Field<String> DESCRIPTION = field(name("description"), String.class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<byte[]> CREATED_BY = field(name("created_by"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private static final Field<String> PERMISSION_KEY = field(name("permission_key"), String.class);

    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<byte[]> ASSIGNED_BY = field(name("assigned_by"), byte[].class);
    private static final Field<LocalDateTime> ASSIGNED_AT = field(name("assigned_at"), LocalDateTime.class);

    private final DSLContext dsl;

    @Override
    public List<Candidate> eligibleMembers(long school, String permission, List<String> builtIns,
            String query, PublicId after, PublicId exact, int limit) {
        var account = field(name("a", "id"), byte[].class);
        var display = field(name("a", "display_name"), String.class);
        var membershipRole = field(name("m", "role"), String.class);
        var customRole = field(name("r", "id"), byte[].class);
        var condition = field(name("a", "home_school_id"), Long.class).eq(school)
                .and(field(name("a", "status"), String.class).eq("ACTIVE"))
                .and(field(name("m", "tenant_id"), Long.class).eq(school))
                .and(field(name("m", "id"), byte[].class).eq(org.jooq.impl.DSL.select(field(name("chosen", "id"), byte[].class))
                        .from(table(name("tenant_membership")).as("chosen"))
                        .where(field(name("chosen", "account_id"), byte[].class).eq(account))
                        .and(field(name("chosen", "tenant_id"), Long.class).eq(school))
                        .and(field(name("chosen", "status"), String.class).eq("ACTIVE"))
                        .and(field(name("chosen", "platform_wide"), Boolean.class).eq(false))
                        .orderBy(field(name("chosen", "role"), String.class).eq("STUDENT").desc(),
                                field(name("chosen", "id"), byte[].class).asc()).limit(1)))
                .and(customRole.isNull().and(membershipRole.in(builtIns))
                        .or(field(name("p", "permission_key"), String.class).eq(permission)));
        if (after != null) condition = condition.and(account.gt(UuidBytes.toBytes(after.uuid())));
        if (exact != null) condition = condition.and(account.eq(UuidBytes.toBytes(exact.uuid())));
        if (!query.isEmpty()) condition = condition.and(display.contains(query));
        return dsl.selectDistinct(account, display).from(table(name("account")).as("a"))
                .join(table(name("tenant_membership")).as("m")).on(field(name("m", "account_id"), byte[].class).eq(account))
                .leftJoin(ACCOUNT_ROLE.as("ar")).on(field(name("ar", "account_id"), byte[].class).eq(account))
                .and(field(name("ar", "tenant_id"), Long.class).eq(school))
                .leftJoin(ROLE.as("r")).on(customRole.eq(field(name("ar", "role_id"), byte[].class)))
                .and(field(name("r", "tenant_id"), Long.class).eq(school)).and(field(name("r", "status"), String.class).eq("ACTIVE"))
                .leftJoin(ROLE_PERMISSION.as("p")).on(field(name("p", "role_id"), byte[].class).eq(customRole))
                .and(field(name("p", "permission_key"), String.class).eq(permission))
                .where(condition).orderBy(account.asc()).limit(limit)
                .fetch(row -> new Candidate(UuidBytes.toString(row.value1()), row.value2()));
    }

    public JooqAdminRoleRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<AdminRole> findById(PublicId roleId) {
        Record row = dsl.select(TENANT_ID, NAME, DESCRIPTION, STATUS, CREATED_BY, CREATED_AT, UPDATED_AT, VERSION)
                .from(ROLE)
                .where(ROLE_ID.eq(UuidBytes.toBytes(roleId.uuid())))
                .fetchOne();
        return row == null ? Optional.empty() : Optional.of(map(roleId, row));
    }

    @Override
    public List<AdminRole> findByTenant(long tenantId) {
        List<AdminRole> rows = new ArrayList<>();
        dsl.select(ROLE_ID, TENANT_ID, NAME, DESCRIPTION, STATUS, CREATED_BY, CREATED_AT, UPDATED_AT, VERSION)
                .from(ROLE)
                .where(TENANT_ID.eq(tenantId))
                .orderBy(CREATED_AT.asc())
                .fetch(record -> rows.add(map(new PublicId(UuidBytes.fromBytes(record.get(ROLE_ID))), record)));
        return List.copyOf(rows);
    }

    @Override
    public AdminRole insert(AdminRole role) {
        try {
            dsl.insertInto(ROLE)
                    .set(ROLE_ID, UuidBytes.toBytes(role.roleId().uuid()))
                    .set(TENANT_ID, role.tenantId())
                    .set(NAME, role.name())
                    .set(DESCRIPTION, role.description())
                    .set(STATUS, role.status())
                    .set(CREATED_BY, UuidBytes.toBytes(role.createdBy().uuid()))
                    .set(CREATED_AT, utc(role.createdAt()))
                    .set(UPDATED_AT, utc(role.updatedAt()))
                    .set(VERSION, role.version())
                    .execute();
        } catch (RuntimeException ex) {
            if (!DuplicateKeys.isDuplicateKey(ex)) {
                throw ex;
            }
            throw ErrorCode.CONFLICT.of("角色名已存在: " + role.name());
        }
        return role;
    }

    @Override
    public AdminRole update(AdminRole next, long expectedVersion) {
        int updated = dsl.update(ROLE)
                .set(NAME, next.name())
                .set(DESCRIPTION, next.description())
                .set(STATUS, next.status())
                .set(UPDATED_AT, utc(next.updatedAt()))
                .set(VERSION, next.version())
                .where(ROLE_ID.eq(UuidBytes.toBytes(next.roleId().uuid())))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (updated == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("角色已被其他操作修改，请刷新后重试");
        }
        return next;
    }

    @Override
    public List<String> permissionKeysOf(PublicId roleId) {
        return List.copyOf(dsl.select(PERMISSION_KEY)
                .from(ROLE_PERMISSION)
                .where(field(name("role_id"), byte[].class).eq(UuidBytes.toBytes(roleId.uuid())))
                .orderBy(PERMISSION_KEY.asc())
                .fetch(record -> record.get(PERMISSION_KEY)));
    }

    @Override
    public void replacePermissions(PublicId roleId, List<String> permissionKeys) {
        dsl.deleteFrom(ROLE_PERMISSION)
                .where(field(name("role_id"), byte[].class).eq(UuidBytes.toBytes(roleId.uuid())))
                .execute();
        if (permissionKeys.isEmpty()) {
            return;
        }
        var step = dsl.insertInto(ROLE_PERMISSION,
                field(name("role_id"), byte[].class), PERMISSION_KEY);
        for (String key : permissionKeys) {
            step = step.values(UuidBytes.toBytes(roleId.uuid()), key);
        }
        step.execute();
    }

    @Override
    public void delete(PublicId roleId) {
        dsl.deleteFrom(ROLE_PERMISSION)
                .where(field(name("role_id"), byte[].class).eq(UuidBytes.toBytes(roleId.uuid())))
                .execute();
        dsl.deleteFrom(ROLE)
                .where(ROLE_ID.eq(UuidBytes.toBytes(roleId.uuid())))
                .execute();
    }

    @Override
    public long countMembers(PublicId roleId) {
        Long count = dsl.selectCount()
                .from(ACCOUNT_ROLE)
                .where(field(name("role_id"), byte[].class).eq(UuidBytes.toBytes(roleId.uuid())))
                .fetchOne(0, Long.class);
        return count == null ? 0L : count;
    }

    @Override
    public Optional<PublicId> assignedRoleId(long tenantId, PublicId accountId) {
        Record row = dsl.select(field(name("role_id"), byte[].class))
                .from(ACCOUNT_ROLE)
                .where(TENANT_ID.eq(tenantId))
                .and(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new PublicId(UuidBytes.fromBytes(row.get(field(name("role_id"), byte[].class)))));
    }

    @Override
    public Optional<Assignment> findAssignment(long tenantId, PublicId accountId) {
        // join 角色名：对话框回显一次拿齐，不为一个名字再打一发。
        Record row = dsl.select(
                        field(name("ar", "role_id"), byte[].class),
                        field(name("r", "name"), String.class),
                        field(name("ar", "assigned_at"), LocalDateTime.class))
                .from(ACCOUNT_ROLE.as("ar"))
                .leftJoin(ROLE.as("r")).on(field(name("r", "id"), byte[].class)
                        .eq(field(name("ar", "role_id"), byte[].class)))
                .where(field(name("ar", "tenant_id"), Long.class).eq(tenantId))
                .and(field(name("ar", "account_id"), byte[].class).eq(UuidBytes.toBytes(accountId.uuid())))
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new Assignment(
                new PublicId(UuidBytes.fromBytes(row.get(field(name("ar", "role_id"), byte[].class)))),
                row.get(field(name("r", "name"), String.class)),
                utc(row.get(field(name("ar", "assigned_at"), LocalDateTime.class)))));
    }

    @Override
    public com.feige.v2.kernel.pagination.CursorPage<RoleMember> findMembers(PublicId roleId,
                                                                            PublicId afterAccountId, int limit) {
        int pageSize = Math.max(1, limit);
        org.jooq.Condition cursor = afterAccountId == null
                ? org.jooq.impl.DSL.noCondition()
                : field(name("ar", "account_id"), byte[].class)
                        .gt(UuidBytes.toBytes(afterAccountId.uuid()));
        List<RoleMember> fetched = dsl.select(
                        field(name("ar", "account_id"), byte[].class),
                        field(name("a", "display_name"), String.class),
                        field(name("ar", "tenant_id"), Long.class),
                        field(name("ar", "assigned_at"), LocalDateTime.class))
                .from(ACCOUNT_ROLE.as("ar"))
                .leftJoin(table(name("account")).as("a"))
                .on(field(name("a", "id"), byte[].class).eq(field(name("ar", "account_id"), byte[].class)))
                .where(field(name("ar", "role_id"), byte[].class).eq(UuidBytes.toBytes(roleId.uuid())))
                .and(cursor)
                .orderBy(field(name("ar", "account_id")).asc())
                .limit(pageSize + 1)
                .fetch(row -> new RoleMember(
                        new PublicId(UuidBytes.fromBytes(row.get(field(name("ar", "account_id"), byte[].class)))),
                        row.get(field(name("a", "display_name"), String.class)),
                        row.get(field(name("ar", "tenant_id"), Long.class)),
                        utc(row.get(field(name("ar", "assigned_at"), LocalDateTime.class)))));
        return com.feige.v2.infrastructure.db.identity.IdentityValues.pageOf(fetched, pageSize,
                member -> member.accountId().value());
    }

    @Override
    public void assign(long tenantId, PublicId accountId, PublicId roleId, PublicId assignedBy, Instant now) {
        // 一人一角色：先清旧行再插新行（调用方事务同界时原子）。
        clearAssignment(tenantId, accountId);
        dsl.insertInto(ACCOUNT_ROLE)
                .set(field(name("id"), byte[].class), UuidBytes.toBytes(PublicId.random().uuid()))
                .set(TENANT_ID, tenantId)
                .set(ACCOUNT_ID, UuidBytes.toBytes(accountId.uuid()))
                .set(field(name("role_id"), byte[].class), UuidBytes.toBytes(roleId.uuid()))
                .set(ASSIGNED_BY, UuidBytes.toBytes(assignedBy.uuid()))
                .set(ASSIGNED_AT, utc(now))
                .execute();
    }

    @Override
    public void clearAssignment(long tenantId, PublicId accountId) {
        dsl.deleteFrom(ACCOUNT_ROLE)
                .where(TENANT_ID.eq(tenantId))
                .and(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .execute();
    }

    private AdminRole map(PublicId roleId, Record row) {
        return new AdminRole(roleId, row.get(TENANT_ID), row.get(NAME), row.get(DESCRIPTION),
                row.get(STATUS), new PublicId(UuidBytes.fromBytes(row.get(CREATED_BY))),
                utc(row.get(CREATED_AT)), utc(row.get(UPDATED_AT)), row.get(VERSION));
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant utc(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }
}
