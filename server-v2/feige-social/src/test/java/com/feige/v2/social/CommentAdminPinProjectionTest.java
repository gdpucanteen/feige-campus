package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.application.CommentPinApplicationService;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.CommentPin;
import com.feige.v2.social.port.CommentPinRepository;
import org.junit.jupiter.api.Test;

class CommentAdminPinProjectionTest {
    @Test
    void legacyAnonymousCommentPinIsNotExposedToPublicReaders() {
        var world = new SocialFixtures.World();
        world.openContent(SocialFixtures.OPEN_CONTENT, SocialFixtures.CONTENT_OWNER);
        var anonymousCommentId = PublicId.random();
        var anonymousComment = Comment.post(anonymousCommentId, SocialFixtures.OPEN_CONTENT,
                SocialFixtures.SCHOOL_A, SocialFixtures.CONTENT_OWNER, true, PublicId.random(),
                VerificationStatus.VERIFIED, "历史匿名评论", Instant.EPOCH, List.of(), "秋天的木", "fox");
        world.comments.insert(anonymousComment);

        var pinRepository = mock(CommentPinRepository.class);
        when(pinRepository.findByContent(SocialFixtures.SCHOOL_A, SocialFixtures.OPEN_CONTENT)).thenReturn(List.of(
                new CommentPin(SocialFixtures.SCHOOL_A, SocialFixtures.OPEN_CONTENT, anonymousCommentId,
                        CommentPin.Source.AUTHOR, SocialFixtures.CONTENT_OWNER, 1L, Instant.EPOCH)));
        var pins = new CommentPinApplicationService(pinRepository, world.comments, world.contentAccess,
                world.idempotency, UnitOfWork.passthrough(), world.time);
        world.commentService.setCommentPinLifecycle(pins);

        assertThat(world.commentService.pinnedComment(world.ownerViewer(), SocialFixtures.OPEN_CONTENT)).isEmpty();
    }

    @Test
    void sameCommentCanReportBothAuthorAndAdministratorPinSlots() {
        var world = new SocialFixtures.World();
        world.openContent(SocialFixtures.OPEN_CONTENT, SocialFixtures.CONTENT_OWNER);
        var comment = world.commentService.post(world.owner("projection-comment"), SocialFixtures.OPEN_CONTENT,
                "置顶答疑", false);
        var pinRepository = mock(CommentPinRepository.class);
        when(pinRepository.findByContent(SocialFixtures.SCHOOL_A, SocialFixtures.OPEN_CONTENT)).thenReturn(List.of(
                new CommentPin(SocialFixtures.SCHOOL_A, SocialFixtures.OPEN_CONTENT, comment.commentId(),
                        CommentPin.Source.AUTHOR, SocialFixtures.CONTENT_OWNER, 1L, Instant.EPOCH),
                new CommentPin(SocialFixtures.SCHOOL_A, SocialFixtures.OPEN_CONTENT, comment.commentId(),
                        CommentPin.Source.ADMIN, PublicId.random(), 1L, Instant.EPOCH)));
        var pins = new CommentPinApplicationService(pinRepository, world.comments, world.contentAccess,
                world.idempotency, UnitOfWork.passthrough(), world.time);
        world.commentService.setCommentPinLifecycle(pins);

        var row = world.commentService.adminThread(SocialFixtures.SCHOOL_A, SocialFixtures.OPEN_CONTENT, null, 20)
                .items().getFirst();

        assertThat(row.authorPinned()).isTrue();
        assertThat(row.adminPinned()).isTrue();
    }
}
