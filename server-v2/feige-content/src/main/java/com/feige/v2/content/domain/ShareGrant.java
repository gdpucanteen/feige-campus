package com.feige.v2.content.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 分享令牌。
 *
 * <p>令牌是不透明随机 ID 且只存服务端：令牌字符串本身不携带 contentId 或任何正文字节，
 * 否则"拿到链接的人"可以直接从令牌里解出目标，分享也就成了绕过认证的旁路。
 *
 * <p>兑换分享视图时必须重新执行一次访问判定（见 {@code ContentOutletService#shareView}）：
 * 令牌只回答"这个链接指向哪条内容"，不回答"你能不能读"。
 *
 * @param policyVersionAtIssue 签发时的学校策略版本，用于判断链接是否跨越了策略变更
 */
public record ShareGrant(PublicId grantId, PublicId token, PublicId contentId, long tenantId,
                         PublicId createdBy, long policyVersionAtIssue, Instant issuedAt,
                         Instant expiresAt, Instant revokedAt) {

    public ShareGrant {
        Objects.requireNonNull(grantId, "grantId");
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(contentId, "contentId");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(issuedAt, "issuedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (!expiresAt.isAfter(issuedAt)) {
            throw ErrorCode.VALIDATION_FAILED.of("分享令牌有效期必须晚于签发时间");
        }
        if (Duration.between(issuedAt, expiresAt).compareTo(Duration.ofDays(30)) > 0) {
            throw ErrorCode.VALIDATION_FAILED.of("分享令牌有效期不得超过 30 天");
        }
    }

    public boolean validAt(Instant now) {
        return revokedAt == null && now.isBefore(expiresAt);
    }

    public ShareGrant revokeAt(Instant now) {
        return new ShareGrant(grantId, token, contentId, tenantId, createdBy, policyVersionAtIssue,
                issuedAt, expiresAt, Objects.requireNonNull(now, "now"));
    }
}
