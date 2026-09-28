package com.feige.v2.social.application;

import java.util.Objects;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;

/**
 * 社交写命令的服务端上下文。
 *
 * <p>与内容侧同构：安全租户 + 认证状态 + 幂等键打包传递，
 * 让"漏传幂等键""用请求体 schoolId 决定租户"这类错误无法编译。
 *
 * @param policyVersion 服务端解析出的当前学校策略版本，只用于读取派生（缓存 key），
 *                      真正的判定由内容侧按最新策略执行
 */
public record SocialCommandContext(ActiveTenant tenant, VerificationStatus verification, Long verificationSchoolId,
                                   IdempotencyKey idempotencyKey, long policyVersion, String traceId) {

    public SocialCommandContext {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(verification, "verification");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        if (verification.verified() && verificationSchoolId == null) {
            throw new IllegalArgumentException("已认证账号必须带认证学校，否则同校判定静默失效");
        }
    }

    public PublicId actorId() {
        return tenant.actorId();
    }

    public long tenantId() {
        return tenant.tenantId();
    }

    public ActorRole role() {
        return tenant.role();
    }

    public boolean administrative() {
        return tenant.isAdmin();
    }

    public String scopedKey(String action) {
        return idempotencyKey.scopedTo(tenant.actorId().value(), action);
    }

    /** 读取派生快照：评论可见性、通知渲染、私信投递前判定都用它。 */
    public ViewerAccess viewerAccess() {
        return new ViewerAccess(tenant.actorId(), tenant.role(), tenant.tenantId(), verification,
                verificationSchoolId, policyVersion, tenant.viewScope());
    }

    public ViewerAccess viewerAccess(long version) {
        return new ViewerAccess(tenant.actorId(), tenant.role(), tenant.tenantId(), verification,
                verificationSchoolId, version, tenant.viewScope());
    }
}
