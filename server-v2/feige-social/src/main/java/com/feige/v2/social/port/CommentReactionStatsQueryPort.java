package com.feige.v2.social.port;

import java.util.Collection;
import java.util.Map;
import com.feige.v2.kernel.id.PublicId;

/** Bounded grouped projection for a single already-authorized comment page. */
public interface CommentReactionStatsQueryPort {
    Map<PublicId, Stats> byCommentIds(long tenantId, Collection<PublicId> commentIds);
    record Stats(long actualReactionCount, long adjustment, long reactionCount) { }
}
