package com.feige.v2.identity.domain;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 显式跨校读取范围：只有命名明确的跨校查询 DTO 才会被解析成它。
 *
 * <p>普通请求体里的 {@code schoolId} 不参与安全判定，也不进入本对象；它只能出现在
 * {@link #fromActiveTenant(ActiveTenant)} 之后的 {@link #resolve(Set)} 输入里，
 * 且必须逐个通过 {@link ActiveTenant#viewScopeAllowed(long)}。
 */
public record AuthorizedViewScope(long activeTenantId, Set<Long> grantedSchoolIds, boolean platformWide) {

    public AuthorizedViewScope {
        grantedSchoolIds = grantedSchoolIds == null
                ? Set.of()
                : Set.copyOf(new LinkedHashSet<>(grantedSchoolIds));
    }

    public static AuthorizedViewScope fromActiveTenant(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        return new AuthorizedViewScope(actor.tenantId(), actor.viewScope(), actor.isPlatformAdmin());
    }

    /**
     * @param requestedSchoolIds 跨校查询 DTO 声明的学校集合
     * @return 去重后的授权学校（当前租户始终包含在内）
     */
    public Set<Long> resolve(Set<Long> requestedSchoolIds) {
        Objects.requireNonNull(requestedSchoolIds, "requestedSchoolIds");
        if (requestedSchoolIds.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("跨校查询必须显式声明学校集合");
        }
        LinkedHashSet<Long> resolved = new LinkedHashSet<>();
        for (Long schoolId : requestedSchoolIds) {
            // 裸 if 而非 DomainGuard：跨校读取范围是授权判定，"元素可能为 null"必须当场可证，
            // 不能留给静态分析去猜（它看不见 requireState 会抛，会把下面的解引用报成 NPE）。
            if (schoolId == null || schoolId <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("跨校查询学校 ID 非法");
            }
            long granted = schoolId;
            if (!allows(granted)) {
                throw ErrorCode.ACCESS_DENIED.of("学校 " + granted + " 不在已授权的跨校读取范围内");
            }
            resolved.add(granted);
        }
        resolved.add(activeTenantId);
        return Set.copyOf(resolved);
    }

    private boolean allows(long schoolId) {
        return (platformWide && grantedSchoolIds.contains(ActiveTenant.PLATFORM_SCOPE))
                || schoolId == activeTenantId
                || grantedSchoolIds.contains(schoolId);
    }
}
