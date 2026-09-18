package com.feige.v2.identity.application;

import java.util.Set;

import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 显式跨校查询 DTO：整个身份上下文里唯一允许携带 {@code schoolId} 的入参。
 *
 * <p>命名即约束——写路径一律使用 {@code ActiveTenant.tenantId()}，只有读取且明确需要跨校时
 * 才构造本对象，并且必须经 {@code TenantApplicationService#requireViewScope} 解析。
 *
 * @param schoolIds        请求的学校集合
 * @param purpose          读取用途，进审计；空用途的跨校查询无法追责
 */
public record CrossSchoolQuery(Set<Long> schoolIds, String purpose) {

    public CrossSchoolQuery {
        DomainGuard.requireText(purpose, ErrorCode.VALIDATION_FAILED, "跨校查询用途");
        schoolIds = schoolIds == null ? Set.of() : Set.copyOf(schoolIds);
    }
}
