package com.feige.v2.content.port;

import java.util.Collection;
import java.util.Map;
import com.feige.v2.kernel.id.PublicId;

/** One bounded query per already-visible content page; does not read view/comment fact tables. */
public interface ContentEngagementStatsQuery {
    Map<PublicId, Stats> byContentIds(long tenantId, Collection<PublicId> contentIds);
    record Stats(long actualReactionCount, long adjustment, long reactionCount) { }
}
