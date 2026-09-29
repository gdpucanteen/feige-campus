package com.feige.v2.commerce.domain.errand;

import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 阶段证据策略：订单创建时随履约快照冻结，后续配置变化不影响历史订单。
 *
 * @param requirement REQUIRED（缺照片拒绝推进）/ OPTIONAL（允许不传）/ DISABLED（上传即拒绝）
 * @param minCount    最少张数；{@code DISABLED} 时必须为 0
 * @param maxCount    最多张数；必须 ≥ 最少张数且 ≤ 9
 */
public record ErrandEvidencePolicy(ErrandEvidenceRequirement requirement, int minCount, int maxCount) {

    public static final int HARD_MAX = 9;

    public ErrandEvidencePolicy {
        requirement = Objects.requireNonNull(requirement, "requirement");
        Invariant.check(minCount >= 0 && minCount <= HARD_MAX, ErrorCode.VALIDATION_FAILED,
                "证据最少张数非法: " + minCount);
        Invariant.check(maxCount >= 0 && maxCount <= HARD_MAX, ErrorCode.VALIDATION_FAILED,
                "证据最多张数非法: " + maxCount);
        Invariant.check(minCount <= maxCount, ErrorCode.VALIDATION_FAILED,
                "证据最少张数 " + minCount + " 大于最多张数 " + maxCount);
        Invariant.check(requirement != ErrandEvidenceRequirement.DISABLED || minCount == 0,
                ErrorCode.VALIDATION_FAILED, "DISABLED 证据策略不得同时要求最少张数");
        Invariant.check(requirement == ErrandEvidenceRequirement.REQUIRED || minCount == 0
                        || requirement == ErrandEvidenceRequirement.OPTIONAL,
                ErrorCode.VALIDATION_FAILED, "只有 REQUIRED/OPTIONAL 可以要求最少张数");
    }

    public static ErrandEvidencePolicy disabled() {
        return new ErrandEvidencePolicy(ErrandEvidenceRequirement.DISABLED, 0, 0);
    }

    public boolean acceptsUploads() {
        return requirement != ErrandEvidenceRequirement.DISABLED && maxCount > 0;
    }

    public boolean satisfied(int acceptedCount) {
        if (requirement == ErrandEvidenceRequirement.DISABLED) {
            return true;
        }
        if (requirement == ErrandEvidenceRequirement.OPTIONAL) {
            return true;
        }
        return acceptedCount >= minCount;
    }
}
