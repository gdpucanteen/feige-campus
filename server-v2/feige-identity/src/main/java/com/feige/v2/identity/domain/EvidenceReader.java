package com.feige.v2.identity.domain;

import java.util.Objects;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/** 证据读取者快照：只能由服务端从 ActiveTenant 组装，客户端字段不得进入。 */
public record EvidenceReader(
        PublicId actorId,
        ActorRole role,
        long activeTenantId,
        boolean platformWide,
        String purpose) {

    public EvidenceReader {
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(role, "role");
        DomainGuard.requireText(purpose, ErrorCode.VALIDATION_FAILED, "读取用途");
    }

    public static EvidenceReader of(com.feige.v2.contracts.tenant.ActiveTenant actor, String purpose) {
        Objects.requireNonNull(actor, "actor");
        return new EvidenceReader(actor.actorId(), actor.role(), actor.tenantId(), actor.isPlatformAdmin(), purpose);
    }
}
