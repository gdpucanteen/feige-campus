package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.identity.domain.AdminRole;
import com.feige.v2.kernel.id.PublicId;

/**
 * 自定义角色与指派仓储端口（V72，实现在 feige-infrastructure）。
 *
 * <p>并发不变量：
 * <ul>
 *   <li>{@link #update}：CAS（{@code WHERE id = ? AND version = ?}），并发改名/停用不互相覆盖；</li>
 *   <li>{@link #replacePermissions}：整组替换（先删后插）必须与调用方的事务同界，留下半套权限集
 *       会让"刚收权的角色还在放行"这类事故静默发生；</li>
 *   <li>{@link #assign}：唯一键 {@code (tenant_id, account_id)} 冲突转 upsert 语义由实现收敛，
 *       调用方只见"指派成功"或显式冲突。</li>
 * </ul>
 */
public interface AdminRoleRepository {

    record Candidate(String id, String displayName) { }

    default List<Candidate> eligibleMembers(long school, String permission, List<String> builtIns,
            String query, PublicId after, PublicId exact, int limit) {
        throw new UnsupportedOperationException("eligibleMembers");
    }

    Optional<AdminRole> findById(PublicId roleId);

    /** 本租户的角色列表（自定义角色；内置角色不入库）。 */
    List<AdminRole> findByTenant(long tenantId);

    AdminRole insert(AdminRole role);

    AdminRole update(AdminRole next, long expectedVersion);

    /** 角色的权限键（读侧；键都来自目录）。 */
    List<String> permissionKeysOf(PublicId roleId);

    /** 整组替换权限键；必须包在调用方事务里。 */
    void replacePermissions(PublicId roleId, List<String> permissionKeys);

    /** 删除角色定义与权限子表；仍有指派时由应用层先拒（countMembers 判），这里不级联。 */
    void delete(PublicId roleId);

    /** 在册成员数（admin_account_role 计数；内置角色不查，调用方自行处理）。 */
    long countMembers(PublicId roleId);

    // ------------------------------------------------------------------ 指派

    /** 指派行视图：角色名一并带出（对话框回显免二次查询）。 */
    record Assignment(PublicId roleId, String roleName, Instant assignedAt) {
    }

    /** 成员行视图：昵称脱敏在交付面完成，仓储不截断事实。 */
    record RoleMember(PublicId accountId, String nickname, long tenantId, Instant assignedAt) {
    }

    /** 账号当前指派（含角色名）；无指派返回 empty（当前生效的是内置权限集）。 */
    Optional<Assignment> findAssignment(long tenantId, PublicId accountId);

    /** 角色在册成员分页：游标是上一页最后一条的 accountId，禁止 offset。 */
    com.feige.v2.kernel.pagination.CursorPage<RoleMember> findMembers(PublicId roleId,
                                                                      PublicId afterAccountId, int limit);

    /** 账号当前指派的角色 ID；无指派返回 empty（回退内置权限集）。 */
    Optional<PublicId> assignedRoleId(long tenantId, PublicId accountId);

    /**
     * 指派/改派（唯一键 {@code (tenant_id, account_id)}）。
     *
     * <p>jOOQ 实现是"删旧行 + 插新行"两条语句，调用方必须在 {@code UnitOfWork} 边界内调用：
     * 边界外两条语句各自 autocommit，插新行失败时旧指派已经消失。
     */
    void assign(long tenantId, PublicId accountId, PublicId roleId, PublicId assignedBy, Instant now);

    /** 解除指派（删行）。行不存在静默返回。 */
    void clearAssignment(long tenantId, PublicId accountId);

    /** 单实例/测试实现（生产使用 jOOQ 实现）。 */
    final class InMemory implements AdminRoleRepository {

        private final Map<PublicId, AdminRole> rows = new LinkedHashMap<>();
        private final Map<PublicId, LinkedHashSet<String>> permissions = new LinkedHashMap<>();
        private record AssignedRef(PublicId accountId, PublicId roleId) {
        }

        private final Map<String, AssignedRef> assignments = new LinkedHashMap<>();

        private static String assignmentKey(long tenantId, PublicId accountId) {
            return tenantId + ":" + accountId;
        }

        @Override
        public Optional<AdminRole> findById(PublicId roleId) {
            return Optional.ofNullable(rows.get(roleId));
        }

        @Override
        public List<AdminRole> findByTenant(long tenantId) {
            return rows.values().stream()
                    .filter(role -> role.tenantId() == tenantId)
                    .toList();
        }

        @Override
        public AdminRole insert(AdminRole role) {
            rows.put(role.roleId(), role);
            return role;
        }

        @Override
        public AdminRole update(AdminRole next, long expectedVersion) {
            AdminRole current = rows.get(next.roleId());
            if (current == null || current.version() != expectedVersion) {
                throw com.feige.v2.kernel.error.ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("角色已被其他操作修改");
            }
            rows.put(next.roleId(), next);
            return next;
        }

        @Override
        public List<String> permissionKeysOf(PublicId roleId) {
            return List.copyOf(permissions.getOrDefault(roleId, new LinkedHashSet<>()));
        }

        @Override
        public void replacePermissions(PublicId roleId, List<String> permissionKeys) {
            permissions.put(roleId, new LinkedHashSet<>(permissionKeys));
        }

        @Override
        public void delete(PublicId roleId) {
            rows.remove(roleId);
            permissions.remove(roleId);
        }

        @Override
        public long countMembers(PublicId roleId) {
            return assignments.values().stream().filter(ref -> ref.roleId().equals(roleId)).count();
        }

        @Override
        public Optional<PublicId> assignedRoleId(long tenantId, PublicId accountId) {
            AssignedRef ref = assignments.get(assignmentKey(tenantId, accountId));
            return Optional.ofNullable(ref == null ? null : ref.roleId());
        }

        @Override
        public Optional<Assignment> findAssignment(long tenantId, PublicId accountId) {
            AssignedRef ref = assignments.get(assignmentKey(tenantId, accountId));
            if (ref == null) {
                return Optional.empty();
            }
            AdminRole role = rows.get(ref.roleId());
            return Optional.of(new Assignment(ref.roleId(), role == null ? null : role.name(), Instant.now()));
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<RoleMember> findMembers(PublicId roleId,
                                                                                PublicId afterAccountId, int limit) {
            List<RoleMember> all = assignments.values().stream()
                    .filter(ref -> ref.roleId().equals(roleId))
                    .map(ref -> new RoleMember(ref.accountId(), null, 0L, Instant.now()))
                    .sorted(java.util.Comparator.comparing(member -> member.accountId().value()))
                    .toList();
            int pageSize = Math.max(1, limit);
            int from = 0;
            if (afterAccountId != null) {
                for (int index = 0; index < all.size(); index++) {
                    if (all.get(index).accountId().value().compareTo(afterAccountId.value()) > 0) {
                        from = index;
                        break;
                    }
                    if (index == all.size() - 1) {
                        from = all.size();
                    }
                }
            }
            List<RoleMember> page = all.subList(Math.min(from, all.size()), Math.min(from + pageSize + 1, all.size()));
            boolean hasMore = page.size() > pageSize;
            List<RoleMember> items = hasMore ? page.subList(0, pageSize) : page;
            String nextCursor = hasMore ? items.get(items.size() - 1).accountId().value() : null;
            return com.feige.v2.kernel.pagination.CursorPage.of(List.copyOf(items), nextCursor);
        }

        @Override
        public void assign(long tenantId, PublicId accountId, PublicId roleId, PublicId assignedBy, Instant now) {
            assignments.put(assignmentKey(tenantId, accountId), new AssignedRef(accountId, roleId));
        }

        @Override
        public void clearAssignment(long tenantId, PublicId accountId) {
            assignments.remove(assignmentKey(tenantId, accountId));
        }
    }
}
