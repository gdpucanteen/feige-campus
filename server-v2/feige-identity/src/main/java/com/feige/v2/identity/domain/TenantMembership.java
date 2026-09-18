package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 账号-学校关系：切校授权与 viewScope 的唯一事实来源。
 *
 * <p>{@code tenantVersion} 在每次"进入该校"时递增。判定规则：令牌 claim 的 {@code tenantVersion}
 * 必须等于该关系的当前值，否则视为旧 token 在流通并直接失效。这样
 * "离开学校 A → 再回到 A"会把 A 上所有更早签发的 token 一并作废，被窃取的旧 token 不会在
 * 用户重新进入同一学校后继续有效。
 *
 * <p>{@code platformWide} 关系用哨兵学校 {@link ActiveTenant#PLATFORM_SCOPE} 表达，
 * 它授予的是跨校读取范围，不是一个可切入的租户。
 */
public record TenantMembership(
        PublicId membershipId,
        PublicId accountId,
        long schoolId,
        ActorRole role,
        MembershipStatus status,
        long tenantVersion,
        boolean platformWide,
        PublicId grantedBy,
        Instant grantedAt,
        Instant revokedAt,
        String statusReason,
        long version) {

    public TenantMembership {
        Objects.requireNonNull(membershipId, "membershipId");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(grantedAt, "grantedAt");
        if (tenantVersion < 1) {
            throw new IllegalStateException("tenantVersion 必须 >= 1");
        }
        if (schoolId == ActiveTenant.PLATFORM_SCOPE && !platformWide) {
            throw ErrorCode.VALIDATION_FAILED.of("哨兵学校 0 只能用于平台级授权");
        }
        if (platformWide && (schoolId != ActiveTenant.PLATFORM_SCOPE || !role.platformWide())) {
            throw ErrorCode.VALIDATION_FAILED.of("平台级授权必须是 PLATFORM_ADMIN 且落在哨兵学校 0");
        }
        if (status == MembershipStatus.REVOKED && revokedAt == null) {
            throw new IllegalStateException("撤销关系必须记录撤销时间");
        }
        if (version < 1) {
            throw new IllegalStateException("TenantMembership version 必须 >= 1");
        }
    }

    public static TenantMembership grant(PublicId membershipId,
                                         PublicId accountId,
                                         long schoolId,
                                         ActorRole role,
                                         PublicId grantedBy,
                                         Instant now) {
        Objects.requireNonNull(now, "now");
        DomainGuard.requireNotNull(role, ErrorCode.VALIDATION_FAILED, "授予角色");
        DomainGuard.requireNotNull(grantedBy, ErrorCode.VALIDATION_FAILED, "授权人");
        DomainGuard.requireState(schoolId > 0, ErrorCode.VALIDATION_FAILED, "学校 ID 必须为正");
        return new TenantMembership(membershipId, accountId, schoolId, role, MembershipStatus.ACTIVE, 1L,
                false, grantedBy, now, null, null, 1L);
    }

    /** 平台级授权：跨校读取范围的显式事实，不提供一个"可切入的平台租户"。 */
    public static TenantMembership grantPlatformWide(PublicId membershipId,
                                                     PublicId accountId,
                                                     PublicId grantedBy,
                                                     Instant now) {
        Objects.requireNonNull(now, "now");
        return new TenantMembership(membershipId, accountId, ActiveTenant.PLATFORM_SCOPE,
                ActorRole.PLATFORM_ADMIN, MembershipStatus.ACTIVE, 1L, true,
                DomainGuard.requireNotNull(grantedBy, ErrorCode.VALIDATION_FAILED, "授权人"), now, null, null, 1L);
    }

    /** 进入该校：递增 tenantVersion，同时把旧版本的 token 全部推到失效侧。 */
    public TenantMembership enteredAt(Instant now) {
        DomainGuard.requireState(canSwitchInto(), ErrorCode.TENANT_SWITCH_NOT_ALLOWED,
                "账号 " + accountId + " 无权切换到学校 " + schoolId);
        return new TenantMembership(membershipId, accountId, schoolId, role, status, tenantVersion + 1, platformWide,
                grantedBy, grantedAt, revokedAt, statusReason, version + 1);
    }

    public TenantMembership changeStatus(MembershipStatus next, PublicId operatorId, String reason, Instant now) {
        DomainGuard.requireNotNull(next, ErrorCode.VALIDATION_FAILED, "关系状态");
        DomainGuard.requireNotNull(operatorId, ErrorCode.VALIDATION_FAILED, "操作者");
        DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "关系变更原因");
        return new TenantMembership(membershipId, accountId, schoolId, role, next, tenantVersion, platformWide,
                grantedBy, grantedAt, next == MembershipStatus.REVOKED ? now : null, reason.trim(), version + 1);
    }

    /** 切入目标必须是一条普通的、仍生效的校际关系。 */
    public boolean canSwitchInto() {
        return status.grantsAccess() && !platformWide && schoolId > 0;
    }

    /** 是否把该学校计入显式跨校读取范围。 */
    public boolean contributesToViewScope() {
        return status.grantsAccess() && !platformWide;
    }

    public boolean versionMatches(long claimedVersion) {
        return tenantVersion == claimedVersion;
    }

    @Override
    public String toString() {
        return "TenantMembership{" + membershipId + ", account=" + accountId + ", school=" + schoolId
                + ", role=" + role + ", status=" + status + ", tenantVersion=" + tenantVersion + ", v" + version + '}';
    }
}
