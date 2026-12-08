package com.feige.v2.social.port;

import com.feige.v2.kernel.id.PublicId;

/** 评论可见性终止或恢复时清理运营置顶槽的窄端口。 */
public interface CommentPinLifecyclePort {
    void deactivateForComment(long tenantId, PublicId contentId, PublicId commentId, String cause, PublicId actorId);
}
