package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.Objects;
import com.feige.v2.kernel.id.PublicId;

/** 一帖每个来源最多一个置顶槽；管理员槽展示优先。 */
public record CommentPin(long tenantId, PublicId contentId, PublicId commentId, Source source,
                         PublicId actorId, long revision, Instant pinnedAt) {
    public enum Source { AUTHOR, ADMIN }

    public CommentPin {
        Objects.requireNonNull(contentId, "contentId");
        Objects.requireNonNull(commentId, "commentId");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(pinnedAt, "pinnedAt");
        if (tenantId < 0 || revision < 1) throw new IllegalArgumentException("Invalid comment pin scope or revision");
    }
}
