package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 忘记密码挑战：一次"手机号 + 全名 + 密保答案"自助重置的中间事实。
 *
 * <p>状态机：{@code PENDING → CONSUMED}（重置成功）或 {@code PENDING → INVALIDATED}
 * （过期 / 答案错误次数超限）。挑战与答案的错误预算绑定在一起：预算耗尽后挑战不可续期，
 * 必须重新走"手机号 + 全名 + 图形验证码"发起——攻击者拿不到无限次试答案的机会。
 */
public record PasswordResetChallenge(
        PublicId challengeId,
        PublicId accountId,
        String status,
        int failedAttempts,
        int maxAttempts,
        Instant createdAt,
        Instant expiresAt,
        Instant consumedAt,
        Instant invalidatedAt,
        String invalidatedReason) {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_CONSUMED = "CONSUMED";
    public static final String STATUS_INVALIDATED = "INVALIDATED";

    public PasswordResetChallenge {
        Objects.requireNonNull(challengeId, "challengeId");
        Objects.requireNonNull(accountId, "accountId");
        DomainGuard.requireState(isKnownStatus(status), ErrorCode.VALIDATION_FAILED, "重置挑战状态");
        if (maxAttempts < 1) {
            throw new IllegalStateException("失败预算必须 >= 1");
        }
        if (failedAttempts < 0 || failedAttempts > maxAttempts) {
            throw new IllegalStateException("失败次数越界: " + failedAttempts);
        }
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (!expiresAt.isAfter(createdAt)) {
            throw new IllegalStateException("挑战有效期必须为正");
        }
        if (STATUS_CONSUMED.equals(status) && consumedAt == null) {
            throw new IllegalStateException("CONSUMED 必须记录消费时刻");
        }
        if (STATUS_INVALIDATED.equals(status) && (invalidatedAt == null || invalidatedReason == null)) {
            throw new IllegalStateException("INVALIDATED 必须记录时刻与原因");
        }
    }

    private static boolean isKnownStatus(String value) {
        return STATUS_PENDING.equals(value) || STATUS_CONSUMED.equals(value) || STATUS_INVALIDATED.equals(value);
    }

    public static PasswordResetChallenge open(PublicId challengeId, PublicId accountId, int maxAttempts,
                                              Instant now, java.time.Duration ttl) {
        Objects.requireNonNull(ttl, "ttl");
        if (ttl.isZero() || ttl.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("挑战有效期必须为正");
        }
        return new PasswordResetChallenge(challengeId, accountId, STATUS_PENDING, 0, maxAttempts,
                now, now.plus(ttl), null, null, null);
    }

    public boolean expiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    /** 仅 PENDING 且未过期可作答；过期与否以服务端时刻为准。 */
    public boolean answerableAt(Instant now) {
        return STATUS_PENDING.equals(status) && !expiredAt(now);
    }

    /** 答错一次：仍在预算内则保持 PENDING，预算耗尽即作废——调用方据此决定要不要抛错。 */
    public PasswordResetChallenge afterFailure(Instant now, String reason) {
        DomainGuard.requireState(answerableAt(now), ErrorCode.CONFLICT, "挑战不可作答");
        int next = failedAttempts + 1;
        if (next >= maxAttempts) {
            return new PasswordResetChallenge(challengeId, accountId, STATUS_INVALIDATED, next, maxAttempts,
                    createdAt, expiresAt, null, now, reason);
        }
        return new PasswordResetChallenge(challengeId, accountId, STATUS_PENDING, next, maxAttempts,
                createdAt, expiresAt, null, null, null);
    }

    public PasswordResetChallenge consume(Instant now) {
        DomainGuard.requireState(answerableAt(now), ErrorCode.CONFLICT, "挑战不可消费");
        return new PasswordResetChallenge(challengeId, accountId, STATUS_CONSUMED, failedAttempts, maxAttempts,
                createdAt, expiresAt, now, null, null);
    }

    /** 未消费就被终结（过期/超限被动作废）时由仓储侧补记；测试与审计共用同一文案来源。 */
    public String budgetExhaustedReason() {
        return "密保答案连续错误 " + maxAttempts + " 次，挑战作废";
    }

    @Override
    public String toString() {
        return "PasswordResetChallenge{" + challengeId + ", account=" + accountId + ", status=" + status
                + ", failed=" + failedAttempts + '/' + maxAttempts + ", expiresAt=" + expiresAt + '}';
    }
}
