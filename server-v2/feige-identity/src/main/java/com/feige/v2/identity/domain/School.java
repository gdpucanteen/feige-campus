package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 学校（租户）。
 *
 * <p>{@code schoolId} 沿用 contracts 里 {@code ActiveTenant.tenantId} 的 long 形态；
 * 对外暴露的其余标识（管理员、账号、认证记录）仍走 {@link PublicId}。
 */
public record School(
        long schoolId,
        PublicId aggregateId,
        String name,
        SchoolStatus status,
        String encryptedDomainSuffix,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public School {
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        DomainGuard.requireMaxLength(name, 64, ErrorCode.VALIDATION_FAILED, "学校名称");
        if (schoolId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("学校 ID 必须为正: " + schoolId);
        }
        if (version < 1) {
            throw new IllegalStateException("School version 必须 >= 1");
        }
    }

    public static School open(long schoolId, PublicId aggregateId, String name, String domainSuffix, Instant now) {
        Objects.requireNonNull(now, "now");
        return new School(schoolId, aggregateId, name.trim(), SchoolStatus.ACTIVE, domainSuffix, now, now, 1L);
    }

    public School changeStatus(SchoolStatus next, PublicId operatorId, String reason, Instant now) {
        DomainGuard.requireNotNull(next, ErrorCode.VALIDATION_FAILED, "学校状态");
        DomainGuard.requireNotNull(operatorId, ErrorCode.VALIDATION_FAILED, "操作者");
        DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "状态变更原因");
        return new School(schoolId, aggregateId, name, next, encryptedDomainSuffix, createdAt, now, version + 1);
    }

    public void requireAcceptsWrites() {
        DomainGuard.requireState(status.acceptsWrites(), ErrorCode.TENANT_DISABLED,
                "学校 " + schoolId + " 当前状态 " + status + " 不接受写入");
    }

    public boolean active() {
        return status == SchoolStatus.ACTIVE;
    }
}
