package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.ReactionApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 互动明细读端（作者可见）：计数是公开事实，明细是社交图谱。
 * 红线：非作者 403 与"存在性探测"分口、撤回事实即刻出流、handle 如实缺失。
 */
@DisplayName("表态互动明细（作者可见）")
class ReactionActorsTest {

    private SocialFixtures.World world;
    private PublicId contentId;

    @BeforeEach
    void setUp() {
        world = new SocialFixtures.World();
        contentId = SocialFixtures.id("c0");
        // 公开内容：任何认证同学都能赞，作者才能看明细
        world.openContent(contentId, SocialFixtures.CONTENT_OWNER);
    }

    @Test
    @DisplayName("作者读取：两档事实都返回，handle 与档位随行，撤回即刻出流")
    void authorSeesActorsAndRevokedDropsOut() {
        SocialCommandContext commenter = world.verifiedCommenter("actors001");
        SocialCommandContext reader = world.unverifiedReader("actors002");
        world.reactionService.react(commenter, contentId, ReactionTargetType.CONTENT, ReactionKind.LIKE, null);
        world.reactionService.react(reader, contentId, ReactionTargetType.CONTENT, ReactionKind.AGREE, null);

        List<ReactionApplicationService.ReactionActorView> page =
                world.reactionService.pageOfActors(world.owner("actors003"), ReactionTargetType.CONTENT,
                        contentId, null, null, 20).items();
        assertThat(page).hasSize(2);
        assertThat(page).extracting(ReactionApplicationService.ReactionActorView::kind)
                .containsExactlyInAnyOrder(ReactionKind.LIKE, ReactionKind.AGREE);
        assertThat(page).extracting(ReactionApplicationService.ReactionActorView::handle)
                .doesNotContainNull();

        // 撤回后明细即刻只剩一条（计数与明细同源：active 事实）
        world.reactionService.cancel(reader, contentId, ReactionTargetType.CONTENT, ReactionKind.AGREE);
        assertThat(world.reactionService.pageOfActors(world.owner("actors003"), ReactionTargetType.CONTENT,
                contentId, null, null, 20).items()).hasSize(1);
    }

    @Test
    @DisplayName("分档过滤：kind=LIKE 只返回点赞档")
    void kindFilterNarrowsStream() {
        SocialCommandContext commenter = world.verifiedCommenter("actors011");
        world.reactionService.react(commenter, contentId, ReactionTargetType.CONTENT, ReactionKind.LIKE, null);
        world.reactionService.react(commenter, contentId, ReactionTargetType.CONTENT, ReactionKind.INSIGHTFUL, null);

        List<ReactionApplicationService.ReactionActorView> likes =
                world.reactionService.pageOfActors(world.owner("actors012"), ReactionTargetType.CONTENT,
                        contentId, ReactionKind.LIKE, null, 20).items();
        assertThat(likes).hasSize(1);
        assertThat(likes.get(0).kind()).isEqualTo(ReactionKind.LIKE);
    }

    @Test
    @DisplayName("非作者读取 → ACCESS_DENIED（存在但不许看，与不存在分口）")
    void nonAuthorForbidden() {
        world.reactionService.react(world.verifiedCommenter("actors021"), contentId,
                ReactionTargetType.CONTENT, ReactionKind.LIKE, null);
        assertThatThrownBy(() -> world.reactionService.pageOfActors(world.verifiedCommenter("actors022"),
                ReactionTargetType.CONTENT, contentId, null, null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("目标不存在 → RESOURCE_NOT_FOUND（与 403 分口，不给探测者稳定信号）")
    void missingTargetNotFound() {
        assertThatThrownBy(() -> world.reactionService.pageOfActors(world.owner("actors031"),
                ReactionTargetType.CONTENT, PublicId.random(), null, null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("评论目标：评论作者可读，非评论作者 403")
    void commentTargetAuthorOnly() {
        SocialCommandContext commenter = world.verifiedCommenter("actors041");
        PublicId commentId = world.commentService.post(commenter, contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        world.reactionService.react(world.owner("actors042"), commentId, ReactionTargetType.COMMENT,
                ReactionKind.LIKE, null);

        List<ReactionApplicationService.ReactionActorView> page =
                world.reactionService.pageOfActors(commenter, ReactionTargetType.COMMENT, commentId,
                        null, null, 20).items();
        assertThat(page).hasSize(1);
        assertThat(page.get(0).actorId()).isEqualTo(SocialFixtures.CONTENT_OWNER);

        assertThatThrownBy(() -> world.reactionService.pageOfActors(world.owner("actors043"),
                ReactionTargetType.COMMENT, commentId, null, null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("USER 目标不提供明细（契约路径值域已限，服务端防御收口）")
    void userTargetRejected() {
        assertThatThrownBy(() -> world.reactionService.pageOfActors(world.owner("actors051"),
                ReactionTargetType.USER, SocialFixtures.VERIFIED_COMMENTER, null, null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }
}
