package com.feige.v2.bootstrap.event;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.SecondhandListingCommentRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SecondhandLegacyCommentNoticeWorkerTest {

    @Test
    @DisplayName("通知扫描发出历史留言自助提醒并继续分页到本轮上限")
    void dispatchesNoticesUsingPrivateManagementTargetAndBoundedCursorPages() {
        var comments = mock(SecondhandListingCommentRepository.class);
        var notifications = mock(NotificationPort.class);
        var author = PublicId.random();
        var listing = PublicId.random();
        var commentId = PublicId.random();
        when(comments.findLegacyAnonymousNoticePage(isNull(), anyInt())).thenReturn(
                new CursorPage<>(List.of(new SecondhandListingCommentRepository.LegacyCommentNotice(
                        101L, author, listing, commentId)), commentId.value(), true),
                CursorPage.empty());
        var time = TimeProvider.mutable(Instant.parse("2026-12-01T00:00:00Z"));
        var worker = new SecondhandLegacyCommentNoticeWorker(comments, notifications, time, 2, 10);

        worker.dispatch();

        verify(notifications).notify(NotificationPort.Notice.legacyComment(101L, author, commentId, time.now()));
        verify(comments).findLegacyAnonymousNoticePage(null, 10);
        verify(comments).findLegacyAnonymousNoticePage(commentId.value(), 10);
    }
}
