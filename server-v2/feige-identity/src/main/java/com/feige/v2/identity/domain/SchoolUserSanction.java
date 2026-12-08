package com.feige.v2.identity.domain;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/** 本校对单一账号的独立处分事实，不复用账号级 mute 或平台封禁。 */
public record SchoolUserSanction(
        PublicId id,
        long schoolId,
        PublicId subjectId,
        Set<BusinessAction> actions,
        Instant startsAt,
        Instant endsAt,
        String publicReason,
        String internalEvidence,
        String caseReference,
        PublicId operatorId,
        long version,
        Instant createdAt,
        Instant revokedAt) {

    public SchoolUserSanction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(subjectId, "subjectId");
        Objects.requireNonNull(actions, "actions");
        Objects.requireNonNull(startsAt, "startsAt");
        Objects.requireNonNull(operatorId, "operatorId");
        Objects.requireNonNull(createdAt, "createdAt");
        if (schoolId <= 0 || version < 1 || actions.isEmpty()) {
            throw new IllegalArgumentException("处分学校、版本和动作不能为空");
        }
        if (endsAt != null && !endsAt.isAfter(startsAt)) {
            throw new IllegalArgumentException("处分结束时间必须晚于开始时间");
        }
        if (publicReason == null || publicReason.isBlank() || publicReason.length() > 512) {
            throw new IllegalArgumentException("必须填写不超过512字的本人可见理由");
        }
        if (internalEvidence == null || internalEvidence.isBlank() || internalEvidence.length() > 4000) {
            throw new IllegalArgumentException("必须填写不超过4000字的内部证据摘要");
        }
        if (caseReference == null || caseReference.isBlank() || caseReference.length() > 128) {
            throw new IllegalArgumentException("必须关联案件编号");
        }
        if (actions.stream().anyMatch(action -> action.wiring != BusinessAction.Wiring.CONFIGURABLE)) {
            throw new IllegalArgumentException("仅可处分已接通的独立业务动作");
        }
        actions = Set.copyOf(actions);
    }

    public boolean activeAt(Instant now) {
        Objects.requireNonNull(now, "now");
        return revokedAt == null && !startsAt.isAfter(now) && (endsAt == null || endsAt.isAfter(now));
    }

    public boolean denies(BusinessAction action, Instant now) {
        return activeAt(now) && actions.contains(action);
    }

    /** 多条处分按有效集合并集判定，解除其中一条不会清除其余处分。 */
    public static Set<BusinessAction> effectiveActions(Collection<SchoolUserSanction> sanctions, Instant now) {
        var result = EnumSet.noneOf(BusinessAction.class);
        for (var sanction : sanctions) {
            if (sanction.activeAt(now)) {
                result.addAll(sanction.actions());
            }
        }
        return Set.copyOf(result);
    }
}
