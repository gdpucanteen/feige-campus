package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 学校级内容访问策略。
 *
 * <p>两个旋钮分开存：{@code mode} 是运营选择的策略形态，{@code studentVerificationEnabled} 是
 * 该校是否真的启用的总开关。开关关掉时 {@link #effectiveMode()} 一律为 OFF，但**不覆写**已存的
 * {@code mode}——运营只是临时停用，重写会把意图丢掉，重新开启时又要人工再选一遍。
 * 读路径只能取 {@link #effectiveMode()}，避免出现"库里看是 OFF、判定用是 VERIFIED_ONLY"的分歧。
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
     * <p>这里不禁止 <i>mode != OFF 且开关关闭</i> 的组合：那正是"运营已选好策略、临时关掉总开关"的状态，
     * 判定侧由 {@link #effectiveMode()} 收敛为 OFF，存储侧保留意图，重新开启即恢复。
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

    /** 判定唯一入口：开关关闭时策略不生效。 */
    public SchoolAccessPolicyMode effectiveMode() {
        return studentVerificationEnabled ? mode : SchoolAccessPolicyMode.OFF;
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
