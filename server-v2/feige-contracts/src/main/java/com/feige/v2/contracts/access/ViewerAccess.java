package com.feige.v2.contracts.access;

import com.feige.v2.contracts.tenant.ActorRole;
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
        long policyVersion) {

    public static ViewerAccess anonymous(long activeTenantId, long policyVersion) {
        return new ViewerAccess(null, ActorRole.ANONYMOUS, activeTenantId,
                VerificationStatus.UNVERIFIED, null, policyVersion);
    }

    public boolean anonymous() {
        return actorId == null || role == ActorRole.ANONYMOUS;
    }

    public boolean verified() {
        return verification != null && verification.verified();
    }

    /** 管理/审核视角在审计留痕前提下可见原文，普通读取路径不得复用该判定。 */
    public boolean administrative() {
        return role != null && role.administrative();
    }
}
