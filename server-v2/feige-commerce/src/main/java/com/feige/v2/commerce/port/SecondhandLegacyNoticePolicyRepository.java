package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy;
import com.feige.v2.kernel.id.PublicId;

/** 历史匿名内容通知策略的逐校版本化存储。 */
public interface SecondhandLegacyNoticePolicyRepository {

    Optional<Snapshot> find(long tenantId);

    Optional<Snapshot> lockForOverdueAction(long tenantId);

    default Optional<Snapshot> lockForApprovalRequest(long tenantId) {
        return lockForOverdueAction(tenantId);
    }

    /** SOFT_DELETE 的当前策略修订必须有尚未到期的独立批准。 */
    default boolean hasActiveSoftDeleteApproval(long tenantId, long revision, Instant now) {
        return false;
    }

    boolean saveVersioned(long tenantId, SecondhandLegacyNoticePolicy policy, PublicId updatedBy,
                          Instant at, long expectedVersion);

    record Snapshot(SecondhandLegacyNoticePolicy policy, long revision) { }
}
