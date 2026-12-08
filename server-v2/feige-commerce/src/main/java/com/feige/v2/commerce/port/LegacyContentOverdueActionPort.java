package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/** Atomically transitions one expired legacy anonymous content row and appends its audit fact. */
public interface LegacyContentOverdueActionPort {

    boolean apply(Request request);

    enum ContentFamily {
        SECONDHAND_LISTING, SECONDHAND_COMMENT, FORUM_COMMENT
    }

    record Request(ContentFamily contentFamily, long tenantId, PublicId contentId, Instant firstNoticeAt,
                   Instant responseDeadline, Instant actedAt, PublicId operatorId, long policyRevision) {
        public Request {
            Objects.requireNonNull(contentFamily, "contentFamily");
            Objects.requireNonNull(contentId, "contentId");
            Objects.requireNonNull(firstNoticeAt, "firstNoticeAt");
            Objects.requireNonNull(responseDeadline, "responseDeadline");
            Objects.requireNonNull(actedAt, "actedAt");
            Objects.requireNonNull(operatorId, "operatorId");
        }
    }
}
