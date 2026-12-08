package com.feige.v2.social.port;

import java.util.Optional;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ReactionDisplayAdjustment;
import com.feige.v2.social.domain.ReactionTargetType;

public interface ReactionDisplayAdjustmentRepository {
    Optional<ReactionDisplayAdjustment> find(long tenantId, ReactionTargetType type, PublicId targetId);
    /** expectedRevision=0 仅新增；否则必须原子 CAS，冲突不可覆盖。 */
    void save(ReactionDisplayAdjustment value, long expectedRevision);
}
