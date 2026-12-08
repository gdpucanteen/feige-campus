package com.feige.v2.contracts.access;

import java.util.Set;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;

/**
 * 读取者访问快照：策略判定的唯一输入，必须由服务端组装，禁止客户端提交。
 *
 * @param verificationSchoolId 认证所属学校；未认证时为 {@code null}
 * @param policyVersion        判定所使用的学校策略版本，缓存 key 必须包含它
 */
public record ViewerAccess(
        PublicId actorId,
        ActorRole role,
        long activeTenantId,
        VerificationStatus verification,
        Long verificationSchoolId,
        long policyVersion,
        Set<Long> viewScope) {

    public ViewerAccess {
        viewScope = viewScope == null ? Set.of() : Set.copyOf(viewScope);
    }

    public ViewerAccess(PublicId actorId, ActorRole role, long activeTenantId,
                        VerificationStatus verification, Long verificationSchoolId, long policyVersion) {
        this(actorId, role, activeTenantId, verification, verificationSchoolId, policyVersion, Set.of());
    }

    public static ViewerAccess anonymous(long activeTenantId, long policyVersion) {
        return new ViewerAccess(null, ActorRole.ANONYMOUS, activeTenantId,
                VerificationStatus.UNVERIFIED, null, policyVersion);
    }

    public boolean reviewScopeAllowed(long contentSchoolId) {
        return administrative() && (activeTenantId == contentSchoolId
                || viewScope.contains(contentSchoolId)
                || (role.platformWide() && viewScope.contains(ActiveTenant.PLATFORM_SCOPE)));
    }

    public boolean anonymous() {
        return actorId == null || role == ActorRole.ANONYMOUS;
    }

    public ActiveTenant actionActor() {
        return new ActiveTenant(actorId, activeTenantId, null, role, 0L, viewScope);
    }

    public boolean verified() {
        return verification != null && verification.verified();
    }

    /** 管理/审核视角在审计留痕前提下可见原文，普通读取路径不得复用该判定。 */
    public boolean administrative() {
        return role != null && role.administrative();
    }
}
