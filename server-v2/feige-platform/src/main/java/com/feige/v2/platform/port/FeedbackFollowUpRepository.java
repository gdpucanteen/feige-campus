package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

public interface FeedbackFollowUpRepository {
    enum SourceType { SECONDHAND_LISTING, SECONDHAND_ORDER }

    record Source(SourceType type, PublicId id) { }
    record Supplement(PublicId id, String body, Instant createdAt) { }

    Optional<Source> source(long tenantId, PublicId ticketId);
    void link(long tenantId, PublicId ticketId, Source source);
    Optional<Supplement> findByKey(long tenantId, PublicId ticketId, String requestKey);
    int supplementCount(long tenantId, PublicId ticketId);
    List<Supplement> supplements(long tenantId, PublicId ticketId, int limit);
    void append(long tenantId, PublicId ticketId, PublicId submitterId, String requestKey, Supplement supplement);
}
