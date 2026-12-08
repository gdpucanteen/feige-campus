package com.feige.v2.social.port;

import java.time.Instant;
import java.util.List;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.CommentPin;

public interface CommentPinRepository {
    /** 必须在业务事务内取得帖子写锁，串行化该帖的两个槽位变更。 */
    boolean lockThread(long tenantId, PublicId contentId);
    List<CommentPin> findByContent(long tenantId, PublicId contentId);
    void save(CommentPin pin, long expectedRevision);
    void remove(long tenantId, PublicId contentId, CommentPin.Source source, long expectedRevision);
    void append(PinEvent event);

    record PinEvent(PublicId eventId, long tenantId, PublicId contentId, PublicId commentId,
                    CommentPin.Source source, String action, PublicId actorId, Instant occurredAt) { }
}
