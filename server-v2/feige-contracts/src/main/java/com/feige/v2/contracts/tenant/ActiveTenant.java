package com.feige.v2.contracts.tenant;

import com.feige.v2.kernel.id.PublicId;

/**
 * 服务端签发的安全租户上下文。
 *
 * <p>与普通请求体里的 {@code schoolId} 严格区分：后者只能出现在显式命名的跨校查询 DTO 上，
 * 且必须落在 {@link #viewScopeAllowed(long)} 内才可用于读取。任何写路径一律使用本对象的
 * {@link #tenantId()}。
 *
 * @param actorId        操作者
 * @param tenantId       当前安全租户（服务端签发，客户端不可覆盖）
 * @param homeSchoolId   账号归属学校，不等于当前浏览范围；未绑定学校时可为空
 * @param role           操作者角色
 * @param tenantVersion  账号-学校关系版本，用于检测切校后旧 token 仍在流通
 * @param viewScope      已显式授权的跨校读取集合（平台管理员为全量哨兵 {@link #PLATFORM_SCOPE}）
 */
public record ActiveTenant(
        PublicId actorId,
        long tenantId,
        Long homeSchoolId,
        ActorRole role,
        long tenantVersion,
        java.util.Set<Long> viewScope) {

    /** 平台级视图哨兵：表示不受学校集合限制。 */
    public static final long PLATFORM_SCOPE = 0L;

    /** 测试/IT 便捷工厂：本校学生身份。 */
    public static ActiveTenant of(long tenantId, PublicId actorId) {
        return new ActiveTenant(actorId, tenantId, tenantId, ActorRole.STUDENT, 1L, java.util.Set.of());
    }

    public ActiveTenant {
        viewScope = viewScope == null ? java.util.Set.of() : java.util.Set.copyOf(viewScope);
        if (tenantId < 0) {
            throw new IllegalArgumentException("租户 ID 非法: " + tenantId);
        }
    }

    public boolean isPlatformAdmin() {
        return role != null && role.platformWide();
    }

    public boolean viewScopeAllowed(long requestedSchoolId) {
        if (isPlatformAdmin() && viewScope.contains(PLATFORM_SCOPE)) {
            return true;
        }
        return requestedSchoolId == tenantId || viewScope.contains(requestedSchoolId);
    }

    public boolean isAdmin() {
        return role != null && role.administrative();
    }

    /** 用于写操作：只允许落在当前安全租户内。 */
    public void requireSameTenant(long targetTenantId) {
        if (targetTenantId != tenantId) {
            throw new com.feige.v2.kernel.error.V2Exception(
                    com.feige.v2.kernel.error.ErrorCode.TENANT_MISMATCH,
                    "目标记录租户 " + targetTenantId + " 与当前租户 " + tenantId + " 不一致");
        }
    }
}
