package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 学校级内容访问策略。
 *
 * <p>mode 决定帖子阅读门槛。studentVerificationEnabled 只决定本校是否受理新的认证申请。
 *
 * <p>{@code policyVersion} 每次变更递增，既做缓存 key 组成（contracts 的
 * {@code ViewerAccess#policyVersion()}），也做乐观锁版本号；两者必须同源，否则
 * "缓存里带着旧版本"和"并发写丢更新"会退化成两个不同的时间线。
 */
public record SchoolAccessPolicy(
        long schoolId,
        SchoolAccessPolicyMode mode,
        boolean studentVerificationEnabled,
        long policyVersion,
        Instant updatedAt,
        PublicId updatedBy,
        String changeReason) {

    public SchoolAccessPolicy {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (schoolId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("学校 ID 非法: " + schoolId);
        }
        if (policyVersion < 1) {
            throw new IllegalStateException("policyVersion 必须 >= 1（同时用于缓存 key 与 CAS）");
        }
    }

    public static SchoolAccessPolicy initial(long schoolId, Instant now) {
        Objects.requireNonNull(now, "now");
        return new SchoolAccessPolicy(schoolId, SchoolAccessPolicyMode.OFF, false, 1L, now, null, "初始默认策略");
    }

    /**
     * 变更策略：递增版本，并要求操作者与原因（管理端"改策略"属高风险操作，MFA 在应用层把关）。
     *
     */
    public SchoolAccessPolicy change(PublicId operatorId,
                                     SchoolAccessPolicyMode requestedMode,
                                     boolean requestedVerificationEnabled,
                                     String reason,
                                     Instant now) {
        DomainGuard.requireNotNull(operatorId, ErrorCode.VALIDATION_FAILED, "策略变更操作者");
        DomainGuard.requireNotNull(requestedMode, ErrorCode.VALIDATION_FAILED, "策略模式");
        DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "策略变更原因");
        return new SchoolAccessPolicy(schoolId, requestedMode, requestedVerificationEnabled, policyVersion + 1,
                Objects.requireNonNull(now, "now"), operatorId, reason.trim());
    }

    /** 帖子阅读与二手认证消费者共用本校发布的模式。 */
    public SchoolAccessPolicyMode effectiveMode() {
        return mode;
    }

    public boolean requiresStudentVerification() {
        return effectiveMode().enabled();
    }

    public CacheKey cacheKey() {
        return new CacheKey(schoolId, effectiveMode(), policyVersion);
    }

    /** 缓存 key 必须含 schoolId + 生效模式 + policyVersion，缺一项就会在策略变更后读到旧结果。 */
    public record CacheKey(long schoolId, SchoolAccessPolicyMode effectiveMode, long policyVersion) {

        public CacheKey {
            Objects.requireNonNull(effectiveMode, "effectiveMode");
        }

        @Override
        public String toString() {
            return "policy:" + schoolId + ':' + effectiveMode + ':' + policyVersion;
        }
    }
}
