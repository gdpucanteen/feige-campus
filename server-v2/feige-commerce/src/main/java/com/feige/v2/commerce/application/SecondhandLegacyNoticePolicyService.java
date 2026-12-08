package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy;
import com.feige.v2.commerce.port.SecondhandLegacyNoticePolicyRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/** 校园历史匿名内容提醒时限的唯一应用入口。 */
public final class SecondhandLegacyNoticePolicyService {

    private final SecondhandLegacyNoticePolicyRepository policies;

    public SecondhandLegacyNoticePolicyService(SecondhandLegacyNoticePolicyRepository policies) {
        this.policies = Objects.requireNonNull(policies, "policies");
    }

    public Versioned versioned(long tenantId) {
        return policies.find(tenantId)
                .map(row -> new Versioned(row.policy(), row.revision(), true))
                .orElseGet(() -> new Versioned(SecondhandLegacyNoticePolicy.DEFAULTS, 0, false));
    }

    public SecondhandLegacyNoticePolicy settings(long tenantId) {
        return policies.find(tenantId).map(SecondhandLegacyNoticePolicyRepository.Snapshot::policy)
                .orElse(SecondhandLegacyNoticePolicy.DEFAULTS);
    }

    public boolean hasActiveSoftDeleteApproval(long tenantId, long revision, Instant now) {
        return policies.hasActiveSoftDeleteApproval(tenantId, revision, Objects.requireNonNull(now, "now"));
    }

    public java.util.Optional<SecondhandLegacyNoticePolicyRepository.Snapshot> lockForApprovalRequest(long tenantId) {
        return policies.lockForApprovalRequest(tenantId);
    }

    public Versioned save(long tenantId, SecondhandLegacyNoticePolicy policy, PublicId operator,
                          Instant at, long expectedVersion) {
        Objects.requireNonNull(policy, "policy");
        Versioned current = versioned(tenantId);
        if (current.revision() != expectedVersion) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("历史匿名内容提醒策略已被并发修改，请刷新后重试");
        }
        if (current.configured() && policy.responseWindowDays() < current.policy().responseWindowDays()) {
            throw ErrorCode.VALIDATION_FAILED.of("历史匿名内容首次提醒后的处理期不能缩短，以免追溯压缩作者已获得的处理时间");
        }
        if (!policies.saveVersioned(tenantId, policy, operator, at, expectedVersion)) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("历史匿名内容提醒策略已被并发修改，请刷新后重试");
        }
        return new Versioned(policy, expectedVersion + 1, true);
    }

    public record Versioned(SecondhandLegacyNoticePolicy policy, long revision, boolean configured) { }
}
