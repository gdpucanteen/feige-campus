package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.SocialFixtures;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Comment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 反应（点赞/收藏/转发/感谢）应用服务专项验收（论坛审查 2026-10-12 第四节「补充」登记：
 * social 模块此前无 Reaction 应用服务专项测试）。
 *
 * <p>钉住的都是"事实层"不变式，不是接口形状：
 * <ul>
 *   <li><b>读得到才做得到</b>：对无权内容表态必须失败，且<b>不得落下任何事实</b>——
 *       否则计数会变成内容存在性的探针（一句"点赞成功/失败"就能问出正文存不存在）。</li>
 *   <li><b>租户闸</b>：闸门放行不等于同校放行，两条判定各管各。</li>
 *   <li><b>幂等</b>：同键重放不新增事实、不累加计数，但必须按首次结果返回成功。</li>
 *   <li><b>撤销</b>：没有生效事实时返回 false（不产生负数计数）；只能撤自己的事实。</li>
 *   <li><b>明细归属</b>：计数是公开事实，明细是社交图谱——只有目标作者可读。</li>
 * </ul>
 */
@DisplayName("反应用例：准入闸门、幂等、撤销与明细归属")
class ReactionApplicationServiceTest {

    private SocialFixtures.World world;
    private PublicId contentId;

    @BeforeEach
    void gatedContent() {
        world = new SocialFixtures.World();
        contentId = SocialFixtures.id("c0");
        world.gatedContent(contentId, SocialFixtures.CONTENT_OWNER, SchoolAccessPolicyMode.VERIFIED_ONLY);
        world.contentSummaries.seed(contentId, SocialFixtures.SECRET_BODY);
    }

    private long tally(ReactionKind kind) {
        return world.reactionService.tally(contentId, ReactionTargetType.CONTENT, kind);
    }

    @Test
    @DisplayName("未认证读者对闸门内容表态被拒，且不落下任何事实")
    void unverifiedReaderCannotReactAndLeavesNoFact() {
        assertThatThrownBy(() -> world.reactionService.react(world.unverifiedReader("react0001"), contentId,
                ReactionTargetType.CONTENT, ReactionKind.LIKE, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
        assertThat(tally(ReactionKind.LIKE)).as("被拒的表态不得落下事实（否则计数成为存在性探针）").isZero();
    }

    @Test
    @DisplayName("历史匿名评论不可通过表态入口重新暴露或通知真实作者")
    void legacyAnonymousCommentCannotReceiveReactions() {
        PublicId commentId = PublicId.random();
        Comment anonymousRoot = Comment.post(commentId, contentId, SocialFixtures.SCHOOL_A,
                SocialFixtures.CONTENT_OWNER, true, PublicId.random(), VerificationStatus.VERIFIED,
                "历史匿名评论", java.time.Instant.EPOCH, java.util.List.of(), "秋天的木", "fox");
        world.comments.insert(anonymousRoot);
        Comment legacyReply = Comment.reply(anonymousRoot, PublicId.random(), SocialFixtures.VERIFIED_COMMENTER,
                false, null, VerificationStatus.VERIFIED, "旧楼层回复", java.time.Instant.EPOCH);
        world.comments.insert(legacyReply);

        var actor = world.verifiedCommenter("react-anon-01");
        assertThatThrownBy(() -> world.reactionService.react(actor,
                commentId, ReactionTargetType.COMMENT, ReactionKind.LIKE, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThatThrownBy(() -> world.reactionService.react(actor,
                legacyReply.id(), ReactionTargetType.COMMENT, ReactionKind.LIKE, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(world.reactions.tally(commentId, ReactionTargetType.COMMENT, ReactionKind.LIKE)).isZero();
        assertThat(world.reactions.tally(legacyReply.id(), ReactionTargetType.COMMENT, ReactionKind.LIKE)).isZero();
        assertThat(world.notifications.pageOf(SocialFixtures.CONTENT_OWNER, SocialFixtures.SCHOOL_A,
                false, null, 20).items()).isEmpty();
    }

    @Test
    @DisplayName("跨校读者对同校限读内容表态同样被拒")
    void otherSchoolReaderCannotReact() {
        PublicId sameSchoolOnly = SocialFixtures.id("c9");
        world.gatedContent(sameSchoolOnly, SocialFixtures.CONTENT_OWNER, SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        SocialCommandContext otherSchool = SocialFixtures.World.ctx(SocialFixtures.OTHER_SCHOOL_READER,
                ActorRole.STUDENT, SocialFixtures.SCHOOL_B, VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_B,
                "react0002");

        assertThatThrownBy(() -> world.reactionService.react(otherSchool, sameSchoolOnly,
                ReactionTargetType.CONTENT, ReactionKind.LIKE, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
    }

    @Test
    @DisplayName("闸门放行不等于同校放行：内容属 A 校而会话在 B 校时按租户闸拒绝")
    void allowedByGateStillRejectedByTenantCheck() {
        PublicId open = SocialFixtures.id("c1");
        world.openContent(open, SocialFixtures.CONTENT_OWNER);
        // 内容归属 A 校（openContent 注册时固定 SCHOOL_A），但会话租户是 B 校
        SocialCommandContext wrongTenant = SocialFixtures.World.ctx(SocialFixtures.OTHER_SCHOOL_READER,
                ActorRole.STUDENT, SocialFixtures.SCHOOL_B, VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A,
                "react0003");

        assertThatThrownBy(() -> world.reactionService.react(wrongTenant, open, ReactionTargetType.CONTENT,
                ReactionKind.LIKE, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("同键重放不新增事实、不累加计数，但按首次结果返回成功")
    void replayIsIdempotentAndReportsCreatedFalse() {
        ReactionApplicationService.Result created = world.reactionService.react(world.verifiedCommenter("react0004"),
                contentId, ReactionTargetType.CONTENT, ReactionKind.LIKE, null);
        ReactionApplicationService.Result replay = world.reactionService.react(world.verifiedCommenter("react0004"),
                contentId, ReactionTargetType.CONTENT, ReactionKind.LIKE, null);

        assertThat(created.created()).isTrue();
        assertThat(replay.created()).as("同键重放不得新增事实").isFalse();
        assertThat(replay.tally()).as("计数只由生效事实推导，重放不打折也不翻倍").isEqualTo(1);
        assertThat(tally(ReactionKind.LIKE)).isEqualTo(1);
    }

    @Test
    @DisplayName("撤销：无生效事实返回 false（不产生负数），有则回退计数")
    void cancelIsFalseWhenNothingActiveAndReversesTallyOtherwise() {
        assertThat(world.reactionService.cancel(world.verifiedCommenter("react0005"), contentId,
                ReactionTargetType.CONTENT, ReactionKind.LIKE))
                .as("没有生效事实时撤销必须返回 false，而不是把计数减成负数").isFalse();

        world.reactionService.react(world.verifiedCommenter("react0006"), contentId, ReactionTargetType.CONTENT,
                ReactionKind.LIKE, null);
        assertThat(tally(ReactionKind.LIKE)).isEqualTo(1);

        assertThat(world.reactionService.cancel(world.verifiedCommenter("react0006"), contentId,
                ReactionTargetType.CONTENT, ReactionKind.LIKE)).isTrue();
        assertThat(tally(ReactionKind.LIKE)).isZero();
        assertThat(world.reactionService.hasReacted(contentId, ReactionTargetType.CONTENT,
                SocialFixtures.VERIFIED_COMMENTER, ReactionKind.LIKE)).isFalse();
    }

    @Test
    @DisplayName("按事实 ID 撤销：别人的事实与不存在同答 404（不泄露存在性）")
    void cancelByIdDoesNotRevealOtherActorsFacts() {
        ReactionApplicationService.ReactionFactView mine = world.reactionService.apply(world.owner("react0007"),
                contentId, ReactionTargetType.CONTENT, ReactionKind.LIKE);

        assertThatThrownBy(() -> world.reactionService.cancelById(world.verifiedCommenter("react0008"),
                mine.reactionId()))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .as("存在但不属于我 与 不存在 必须是同一个答案")
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        // 本人拿同一个 ID 能撤
        assertThat(world.reactionService.cancelById(world.owner("react0007"), mine.reactionId())).isTrue();
        assertThat(tally(ReactionKind.LIKE)).isZero();
    }

    @Test
    @DisplayName("互动明细只有目标作者可读；作者读到操作者")
    void reactionActorsAreVisibleToAuthorOnly() {
        world.reactionService.react(world.verifiedCommenter("react0009"), contentId, ReactionTargetType.CONTENT,
                ReactionKind.LIKE, null);

        assertThatThrownBy(() -> world.reactionService.pageOfActors(world.verifiedCommenter("react0010"),
                ReactionTargetType.CONTENT, contentId, ReactionKind.LIKE, null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        CursorPage<ReactionApplicationService.ReactionActorView> page = world.reactionService.pageOfActors(
                world.owner("react0011"), ReactionTargetType.CONTENT, contentId, ReactionKind.LIKE, null, 20);
        assertThat(page.items()).extracting(ReactionApplicationService.ReactionActorView::actorId)
                .containsExactly(SocialFixtures.VERIFIED_COMMENTER);
        assertThat(page.items().get(0).handle()).as("handle 取身份快照当时值").isEqualTo("认证同学");
    }

    @Test
    @DisplayName("点赞通知作者、自赞不通知；收藏是私人动作不通知")
    void notificationsFollowTheActorAndKindRules() {
        world.reactionService.react(world.verifiedCommenter("react0012"), contentId, ReactionTargetType.CONTENT,
                ReactionKind.LIKE, null);
        assertThat(world.notifications.size()).as("他人点赞应给作者落一条通知").isEqualTo(1);

        world.reactionService.react(world.owner("react0013"), contentId, ReactionTargetType.CONTENT,
                ReactionKind.LIKE, null);
        assertThat(world.notifications.size()).as("自赞不通知自己").isEqualTo(1);

        PublicId folderId = world.favoriteService.create(world.verifiedCommenter("react0014"), "默认夹").folderId();
        world.favoriteService.favoriteItem(world.verifiedCommenter("react0014"), folderId,
                ReactionTargetType.CONTENT, contentId);
        assertThat(world.notifications.size()).as("收藏是私人动作：不通知作者，避免'谁收藏了我'成为隐私面").isEqualTo(1);
    }

    @Test
    @DisplayName("USER 目标不存在时 404：零校验放行会给不存在的'作者'落通知")
    void reactOnMissingUserTargetIsNotFound() {
        assertThatThrownBy(() -> world.reactionService.react(world.verifiedCommenter("react0015"), PublicId.random(),
                ReactionTargetType.USER, ReactionKind.LIKE, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("收藏必须带收藏夹：缺夹的 FAVORITE 在聚合构造期即被拒")
    void favoriteWithoutFolderIsRejected() {
        assertThatThrownBy(() -> world.reactionService.react(world.verifiedCommenter("react0016"), contentId,
                ReactionTargetType.CONTENT, ReactionKind.FAVORITE, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }
}
