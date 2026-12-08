package com.feige.v2.bootstrap.event;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.port.CommentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LegacyForumCommentNoticeWorkerTest {

    @Test
    @DisplayName("论坛历史匿名提醒使用评论作者、评论 ID 和有界游标分页")
    void dispatchesNoticesForBoundedCursorPages() {
        var comments = mock(CommentRepository.class);
        var notifications = mock(NotificationPort.class);
        var author = PublicId.random();
        var commentId = PublicId.random();
        when(comments.findLegacyAnonymousNoticePage(isNull(), anyInt())).thenReturn(
                new CursorPage<>(List.of(new CommentRepository.LegacyAnonymousNotice(101L, author, commentId)),
                        commentId.value(), true), CursorPage.empty());
        var time = TimeProvider.mutable(Instant.parse("2026-12-01T00:00:00Z"));
        var worker = new LegacyForumCommentNoticeWorker(comments, notifications, time, 2, 10);

        worker.dispatch();

        verify(notifications).notify(NotificationPort.Notice.legacyForumComment(
                101L, author, commentId, time.now()));
        verify(comments).findLegacyAnonymousNoticePage(null, 10);
        verify(comments).findLegacyAnonymousNoticePage(commentId.value(), 10);
    }
}
