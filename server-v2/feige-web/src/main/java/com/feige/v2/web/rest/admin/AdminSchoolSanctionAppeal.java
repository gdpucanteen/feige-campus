package com.feige.v2.web.rest.admin;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.identity.port.SchoolUserSanctionRepository;
import com.feige.v2.identity.port.SchoolUserSanctionRepository.SanctionAppeal;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Admin-facing appeal case view, deliberately excluding the sanction's private evidence and case reference. */
public record AdminSchoolSanctionAppeal(PublicId appealId, PublicId sanctionId, PublicId subjectId,
        String reason, String status, Instant submittedAt, PublicId reviewerId, Instant reviewedAt,
        String reviewReason, long appealVersion, long sanctionVersion, Set<BusinessAction> actions,
        List<SchoolUserSanctionRepository.ActionLabel> actionLabels, Instant startsAt, Instant endsAt,
        Instant revokedAt, String publicReason) {
    public AdminSchoolSanctionAppeal {
        actions = Set.copyOf(actions);
        actionLabels = List.copyOf(actionLabels);
    }

    public static AdminSchoolSanctionAppeal from(SanctionAppeal appeal) {
        return new AdminSchoolSanctionAppeal(appeal.appealId(), appeal.sanctionId(), appeal.subjectId(),
                appeal.reason(), AdminStateVocabulary.requireEmitted("AdminSchoolSanctionAppeal.status",
                        appeal.status(), appeal.appealId()),
                appeal.submittedAt(), appeal.reviewerId(), appeal.reviewedAt(), appeal.reviewReason(),
                appeal.appealVersion(), appeal.sanctionVersion(), appeal.actions(), appeal.actionLabels(),
                appeal.startsAt(), appeal.endsAt(), appeal.revokedAt(), appeal.publicReason());
    }
}
