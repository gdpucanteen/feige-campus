package com.feige.v2.social.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/** Immutable link between a support ticket and an already-authorized direct-message report. */
public interface DirectMessageFeedbackEvidencePort {
    Optional<PublicId> findReportId(long tenantId, PublicId feedbackTicketId);

    Optional<PublicId> findTicketIdByReport(long tenantId, PublicId reportId);

    /** @return true only when the immutable association was inserted by this call. */
    boolean insert(long tenantId, PublicId feedbackTicketId, PublicId reportId, PublicId linkedBy, Instant linkedAt);
}
