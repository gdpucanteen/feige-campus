package com.feige.v2.identity.port;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.identity.domain.SchoolUserSanction;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.contracts.access.BusinessAction;
import java.time.Instant;
import java.util.List;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** 以可信学校、账号与时刻读取该账号当前有效的处分集合。 */
@FunctionalInterface
public interface SchoolUserSanctionRepository {
    Set<BusinessAction> effectiveActions(long schoolId, PublicId subjectId, Instant now);

    default void lockDirectorySubject(long schoolId, PublicId subjectId, String sourceType, String sourceId, String sourceRole) {
        throw new UnsupportedOperationException("处分管理写仓储未配置");
    }

    default Optional<CommandReceipt> command(long schoolId, PublicId actorId, String operation, String requestKey) {
        throw new UnsupportedOperationException("处分管理命令仓储未配置");
    }

    default Optional<SchoolUserSanction> find(long schoolId, PublicId sanctionId) {
        throw new UnsupportedOperationException("处分管理读仓储未配置");
    }

    /** A non-null startedBy restricts the page to records visible to the subject. */
    default List<SchoolUserSanction> page(long schoolId, PublicId subjectId, PublicId cursor,
            int limit, Instant startedBy) {
        throw new UnsupportedOperationException("处分历史仓储未配置");
    }

    default Map<BusinessAction, Integer> countOverlaps(long schoolId, PublicId subjectId,
            Instant startsAt, Instant endsAt) {
        throw new UnsupportedOperationException("处分预览仓储未配置");
    }

    default void create(SchoolUserSanction sanction, String requestKey, String requestDigest,
            String sourceType, String sourceId, String sourceRole) {
        throw new UnsupportedOperationException("处分创建仓储未配置");
    }

    default SchoolUserSanction revoke(long schoolId, PublicId sanctionId, PublicId actorId, long expectedVersion,
            Instant revokedAt, String publicReason, String internalEvidence, String caseReference,
            String requestKey, String requestDigest, String sourceType, String sourceId, String sourceRole) {
        throw new UnsupportedOperationException("处分解除仓储未配置");
    }

    default void createAppeal(long schoolId, PublicId subjectId, PublicId sanctionId, String appeal,
            Instant submittedAt, String requestKey, String requestDigest) {
        throw new UnsupportedOperationException("处分申诉仓储未配置");
    }

    default List<SanctionAppeal> appeals(long schoolId, String status, PublicId cursor, int limit) {
        throw new UnsupportedOperationException("处分申诉队列仓储未配置");
    }

    default List<SanctionAppeal> appeals(long schoolId, String status, PublicId cursor, int limit,
            Set<String> permittedActionKeys) {
        return appeals(schoolId, status, cursor, limit).stream()
                .filter(appeal -> appeal.actions().stream().allMatch(action -> permittedActionKeys.contains(action.key)))
                .toList();
    }

    default Optional<SanctionAppeal> findAppeal(long schoolId, PublicId appealId) {
        throw new UnsupportedOperationException("处分申诉仓储未配置");
    }

    default SanctionAppeal decideAppeal(long schoolId, PublicId appealId, PublicId actorId,
            long expectedAppealVersion, long expectedSanctionVersion, boolean uphold, String reviewReason,
            Instant reviewedAt, String requestKey, String requestDigest) {
        throw new UnsupportedOperationException("处分申诉裁决仓储未配置");
    }

    default Optional<AppealSummary> latestAppeal(long schoolId, PublicId subjectId, PublicId sanctionId) {
        return Optional.empty();
    }

    default Map<PublicId, AppealSummary> latestAppeals(long schoolId, PublicId subjectId,
            Collection<PublicId> sanctionIds) {
        var summaries = new java.util.LinkedHashMap<PublicId, AppealSummary>();
        for (var id : sanctionIds) latestAppeal(schoolId, subjectId, id).ifPresent(summary -> summaries.put(id, summary));
        return Map.copyOf(summaries);
    }

    record CommandReceipt(PublicId sanctionId, long version, String digest) {}
    record SanctionAppeal(PublicId appealId, PublicId sanctionId, PublicId subjectId,
            String reason, String status, Instant submittedAt, PublicId reviewerId, Instant reviewedAt,
            String reviewReason, long appealVersion, long sanctionVersion, Set<BusinessAction> actions,
            java.util.List<ActionLabel> actionLabels, Instant startsAt, Instant endsAt, Instant revokedAt,
            String publicReason) {
        public SanctionAppeal {
            actions = Set.copyOf(actions);
            actionLabels = List.copyOf(actionLabels);
        }
    }
    record ActionLabel(String actionKey, String label) {}
    record AppealSummary(String status, Instant submittedAt, Instant reviewedAt, String reviewReason,
            long version) {}
}
