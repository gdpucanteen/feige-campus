package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * Access Token 签发草稿：由应用层组装（角色、租户、版本全部取自服务端事实），交给 {@code TokenIssuer} 签名。
 *
 * <p>客户端提交的任何同名字段都不得直接进这里——这是"客户端不能决定自己的角色/租户"的唯一起点。
 */
public record AccessTokenDraft(
        PublicId accountId,
        PublicId sessionId,
        long tenantId,
        long tenantVersion,
        long passwordVersion,
        ActorRole role,
        String deviceId,
        Instant issuedAt,
        Instant expiresAt) {

    public AccessTokenDraft {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(issuedAt, "issuedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        DomainGuard.requireMaxLength(deviceId, 128, ErrorCode.VALIDATION_FAILED, "设备标识");
        if (!expiresAt.isAfter(issuedAt)) {
            throw ErrorCode.VALIDATION_FAILED.of("令牌到期时间必须晚于签发时间");
        }
        if (tenantVersion < 1 || passwordVersion < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("租户版本与密码版本必须 >= 1");
        }
    }
}
