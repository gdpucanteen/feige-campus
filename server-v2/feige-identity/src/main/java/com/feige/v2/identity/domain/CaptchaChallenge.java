package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 图形验证码挑战（匿名签发，登录与忘记密码挑战共用）。
 *
 * <p>答案只以 BCrypt 摘要出现（{@code codeHash}），明文在图片渲染完成后即丢弃，
 * 不进日志、不进审计。 {@code consumedAt} 非空即已作废——消费是一次性 CAS：
 * <b>无论校验对错，一次尝试即作废</b>，否则自动脚本可以在有效期内对同一个 4 位码暴力穷举。
 */
public record CaptchaChallenge(
        PublicId captchaId,
        String purpose,
        String codeHash,
        Instant createdAt,
        Instant expiresAt,
        Instant consumedAt) {

    /** 校验通过后的作废标记；校验失败同样走这一态（见类注释的一次性语义）。 */
    public static final String PURPOSE_AUTH = "AUTH";

    public CaptchaChallenge {
        Objects.requireNonNull(captchaId, "captchaId");
        DomainGuard.requireText(purpose, ErrorCode.VALIDATION_FAILED, "验证码用途");
        DomainGuard.requireText(codeHash, ErrorCode.VALIDATION_FAILED, "验证码摘要");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (!expiresAt.isAfter(createdAt)) {
            throw new IllegalStateException("验证码有效期必须为正");
        }
    }

    public static CaptchaChallenge issue(PublicId captchaId, String purpose, String codeHash,
                                         Instant now, java.time.Duration ttl) {
        Objects.requireNonNull(ttl, "ttl");
        if (ttl.isZero() || ttl.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("验证码有效期必须为正");
        }
        return new CaptchaChallenge(captchaId, purpose, codeHash, now, now.plus(ttl), null);
    }

    public boolean expiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    public boolean consumed() {
        return consumedAt != null;
    }

    /** 可用 = 未消费且未过期；判定一律以调用方传入的服务端时刻为准。 */
    public boolean usableAt(Instant now) {
        return !consumed() && !expiredAt(now);
    }

    public CaptchaChallenge consume(Instant now) {
        DomainGuard.requireState(!consumed(), ErrorCode.CONFLICT, "验证码已作废");
        return new CaptchaChallenge(captchaId, purpose, codeHash, createdAt, expiresAt,
                Objects.requireNonNull(now, "now"));
    }

    @Override
    public String toString() {
        // 摘要不出现：4 位码的哈希空间极小，日志里连摘要都不该留。
        return "CaptchaChallenge{" + captchaId + ", purpose=" + purpose
                + ", expiresAt=" + expiresAt + (consumed() ? ", consumed" : "") + '}';
    }
}
