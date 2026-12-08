package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.SecondhandListingCommentRepository;
import com.feige.v2.kernel.time.TimeProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** 有界、可重入地提醒历史匿名商品留言作者；通知唯一键承担跨副本去重。 */
public final class SecondhandLegacyCommentNoticeWorker {

    private static final Logger log = LoggerFactory.getLogger(SecondhandLegacyCommentNoticeWorker.class);
    private final SecondhandListingCommentRepository comments;
    private final NotificationPort notifications;
    private final LegacyNoticeDispatcher dispatcher;
    private final TimeProvider time;
    private final int maxPagesPerSweep;
    private final int pageSize;
    private String sweepCursor;

    public SecondhandLegacyCommentNoticeWorker(SecondhandListingCommentRepository comments,
                                               NotificationPort notifications, TimeProvider time,
                                               int maxPagesPerSweep, int pageSize) {
        this(comments, notifications, time, null, maxPagesPerSweep, pageSize);
    }

    public SecondhandLegacyCommentNoticeWorker(SecondhandListingCommentRepository comments,
                                               NotificationPort notifications, TimeProvider time,
                                               LegacyNoticeDispatcher dispatcher,
                                               int maxPagesPerSweep, int pageSize) {
        this.comments = Objects.requireNonNull(comments, "comments");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.dispatcher = dispatcher;
        this.time = Objects.requireNonNull(time, "time");
        if (maxPagesPerSweep < 1 || maxPagesPerSweep > 100 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("legacy comment notice sweep bounds must be 1..100");
        }
        this.maxPagesPerSweep = maxPagesPerSweep;
        this.pageSize = pageSize;
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.legacy-comment-notice.interval-ms:300000}",
            initialDelayString = "${feige.v2.commerce.legacy-comment-notice.initial-delay-ms:60000}")
    public void dispatch() {
        for (int pageNumber = 0; pageNumber < maxPagesPerSweep; pageNumber++) {
            try {
                var page = comments.findLegacyAnonymousNoticePage(sweepCursor, pageSize);
                if (dispatcher == null) {
                    for (var candidate : page.items()) notifications.notify(NotificationPort.Notice.legacyComment(
                            candidate.tenantId(), candidate.authorId(), candidate.commentId(), time.now()));
                } else {
                    dispatcher.dispatch(page.items().stream().map(candidate ->
                            new com.feige.v2.commerce.port.LegacyNoticeHistoryRepository.NoticeTarget(
                                    candidate.tenantId(), candidate.authorId(), NotificationPort.TARGET_LEGACY_COMMENT,
                                    "secondhand.legacy.comment", candidate.commentId())).toList(), time.now());
                }
                if (!page.hasMore() || page.nextCursor() == null) {
                    sweepCursor = null;
                    return;
                }
                sweepCursor = page.nextCursor();
            } catch (RuntimeException failure) {
                log.error("legacy anonymous secondhand comment notice sweep failed at cursor={}", sweepCursor, failure);
                return;
            }
        }
    }
}
