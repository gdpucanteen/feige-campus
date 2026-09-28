package com.feige.v2.content.application;

import java.util.Objects;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;

/**
 * 写命令的服务端上下文。
 *
 * <p>把 {@link ActiveTenant}（安全租户）、学生认证状态与幂等键打包成一个对象，
 * 是为了让"漏传幂等键"或"用请求体里的 schoolId 决定租户"这类错误在编译期就不可表达。
 *
 * @param verification        服务端从身份上下文取出的认证状态，<b>不是</b>客户端字段
 * @param verificationSchoolId 认证所属学校；未认证为 null
 */
public record CommandContext(ActiveTenant tenant, VerificationStatus verification, Long verificationSchoolId,
                             IdempotencyKey idempotencyKey, String traceId) {

    public CommandContext {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(verification, "verification");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        if (verification.verified() && verificationSchoolId == null) {
            throw new IllegalArgumentException("已认证账号必须带认证学校，否则同校判定会静默失效");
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

    public String scopedIdempotencyKey(String action) {
        return idempotencyKey.scopedTo(tenant.actorId().value(), action);
    }

    /** 派生读取快照：命令执行后若需回读，必须走同一策略而不是跳过判定。 */
    public ViewerAccess viewerAccess(long policyVersion) {
        return new ViewerAccess(tenant.actorId(), tenant.role(), tenant.tenantId(),
                verification, verificationSchoolId, policyVersion, tenant.viewScope());
    }
}
