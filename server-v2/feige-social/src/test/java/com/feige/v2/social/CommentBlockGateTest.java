package com.feige.v2.social;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.UserBlockApplicationService;
import com.feige.v2.social.domain.UserBlock;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.access.VerificationStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 论坛审查 P2-10：拉黑隔离扩展到评论面——内容作者面 + 父评论作者面双向静默。 */
@DisplayName("拉黑拦评论（P2-10）")
class CommentBlockGateTest {

    private final SocialFixtures.World world = new SocialFixtures.World();

    private static final PublicId BLOCKER = SocialFixtures.id("b1");
    private static final PublicId BLOCKED = SocialFixtures.id("b2");

    /** A（BLOCKER）发布内容；B（BLOCKED）尝试评论。 */
    private PublicId contentOfBlocker() {
        world.actors.register(BLOCKER, "拉黑方", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        world.actors.register(BLOCKED, "被拉黑方", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        world.contentAccess.register(SocialFixtures.id("c1"), BLOCKER, SocialFixtures.SCHOOL_A, true,
                com.feige.v2.contracts.access.SchoolAccessPolicyMode.OFF);
        return SocialFixtures.id("c1");
    }

    private com.feige.v2.social.application.SocialCommandContext ctxOf(PublicId actor, String key) {
        return SocialFixtures.World.ctx(actor, ActorRole.STUDENT, SocialFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A, key);
    }

    @Test
    @DisplayName("被拉黑方不得在拉黑方内容下评论（USER_BLOCKED）")
    void blockedUserCannotCommentOnBlockersContent() {
        PublicId contentId = contentOfBlocker();
        world.userBlockService.block(ctxOf(BLOCKER, "p10-block01"), BLOCKED);

        assertThatThrownBy(() -> world.commentService.post(ctxOf(BLOCKED, "p10-cm01"), contentId,
                SocialFixtures.SECRET_COMMENT, false))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.USER_BLOCKED);
    }

    @Test
    @DisplayName("反向拉黑同样拦截（双向静默）：拉黑方也不能评论被拉黑方内容下…内容作者面按双方判")
    void reverseBlockAlsoBlocks() {
        PublicId contentId = contentOfBlocker();
        // B 拉黑 A：A 想评论…内容作者是 B——换内容：B 发布内容，A 评论被双向静默拦
        world.contentAccess.register(SocialFixtures.id("c2"), BLOCKED, SocialFixtures.SCHOOL_A, true,
                com.feige.v2.contracts.access.SchoolAccessPolicyMode.OFF);
        world.userBlockService.block(ctxOf(BLOCKED, "p10-block02"), BLOCKER);

        assertThatThrownBy(() -> world.commentService.post(ctxOf(BLOCKER, "p10-cm02"), SocialFixtures.id("c2"),
                SocialFixtures.SECRET_COMMENT, false))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.USER_BLOCKED);
    }

    @Test
    @DisplayName("第三方内容下回复被拉黑方的评论同样被拒（父评论作者面）")
    void replyToBlockersCommentRejected() {
        // C 发布内容；A（BLOCKER）在 C 的内容下留评论；B（BLOCKED，被 A 拉黑）回复 A 的评论
        PublicId thirdParty = SocialFixtures.id("c3");
        world.actors.register(BLOCKER, "拉黑方", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        world.actors.register(BLOCKED, "被拉黑方", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        world.contentAccess.register(thirdParty, SocialFixtures.id("b3"), SocialFixtures.SCHOOL_A, true,
                com.feige.v2.contracts.access.SchoolAccessPolicyMode.OFF);

        PublicId rootComment = world.commentService.post(ctxOf(BLOCKER, "p10-root01"), thirdParty,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        world.userBlockService.block(ctxOf(BLOCKER, "p10-block03"), BLOCKED);

        assertThatThrownBy(() -> world.commentService.reply(ctxOf(BLOCKED, "p10-rep01"), thirdParty, rootComment,
                SocialFixtures.SECRET_REPLY, false))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.USER_BLOCKED);
    }

    @Test
    @DisplayName("无拉黑关系时行为不变：评论/回复照常放行")
    void noBlockRelationshipKeepsLegacyBehavior() {
        PublicId contentId = contentOfBlocker();
        var view = world.commentService.post(ctxOf(BLOCKED, "p10-cm03"), contentId,
                SocialFixtures.SECRET_COMMENT, false);
        assertThat(view.body()).isEqualTo(SocialFixtures.SECRET_COMMENT);
    }
}
