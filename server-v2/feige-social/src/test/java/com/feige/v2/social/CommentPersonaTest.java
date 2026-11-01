package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.kernel.anon.AnonymousPersona;
import com.feige.v2.kernel.anon.AnonymousPersonaGenerator;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 匿名评论 persona（V138，执行文档 §3.1/§4.3）：帖内稳定、跨帖重随机、删评不洗身份。
 * 验收四件事：楼主复用分支身份自洽（评论与帖主 persona 一致）；同人同帖恒同 persona
 * （多次评论同身份，跨帖重随机）；新身份派生不与帖内已占用昵称撞名；密钥缺失 fail-closed。
 */
@DisplayName("匿名评论 persona（V138）")
class CommentPersonaTest {

    private static final byte[] SECRET = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);

    private SocialFixtures.World world;
    private PublicId contentId;

    @BeforeEach
    void setUp() {
        world = new SocialFixtures.World();
        world.commentService.setAnonymousPersonaSecretSupplier(() -> SECRET);
        contentId = SocialFixtures.id("c7");
    }

    /** 注册匿名内容并返回帖主 persona（与发布链同算法：deriveSeed(secret, contentId, authorId) attempt 0）。 */
    private AnonymousPersona registerAnonymousContent() {
        AnonymousPersona ownerPersona = AnonymousPersonaGenerator.derive(
                AnonymousPersonaGenerator.deriveSeed(SECRET, contentId.value(), SocialFixtures.CONTENT_OWNER.value()),
                0);
        world.contentAccess.register(contentId, SocialFixtures.CONTENT_OWNER, SocialFixtures.SCHOOL_A,
                true, SchoolAccessPolicyMode.OFF, ownerPersona);
        return ownerPersona;
    }

    @Test
    @DisplayName("楼主评论自己的匿名帖：复用帖主 persona（楼中楼同名 + 作者标，身份自洽）")
    void ownerCommentReusesOwnerPersona() {
        AnonymousPersona ownerPersona = registerAnonymousContent();

        var first = world.commentService.post(world.owner("powner0001"), contentId, "楼主自己评论", true);
        var second = world.commentService.post(world.owner("powner0002"), contentId, "楼主再评一条", true);

        assertThat(first.authorPersona()).isEqualTo(ownerPersona);
        assertThat(second.authorPersona()).isEqualTo(ownerPersona);
        assertThat(first.exposedAuthorId()).isEqualTo(second.exposedAuthorId());
    }

    /** 注册一位独立认证评论者并返回其命令上下文（verifiedCommenter 共享同一身份，不能用于多人场景）。 */
    private com.feige.v2.social.application.SocialCommandContext commenter(String idempotencyKey) {
        var actorId = PublicId.random();
        world.actors.register(actorId, "评论者" + idempotencyKey, SocialFixtures.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED);
        return SocialFixtures.World.ctx(actorId,
                com.feige.v2.contracts.tenant.ActorRole.STUDENT,
                SocialFixtures.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED,
                SocialFixtures.SCHOOL_A, idempotencyKey);
    }

    @Test
    @DisplayName("同帖同人多次评论恒同 persona；多人不撞名（新身份跳开帖内已占用昵称）")
    void sameThreadSamePersonStableAndNoClash() {
        registerAnonymousContent();
        var alice = commenter("palice01");
        var bob = commenter("pbob0002");

        var aliceFirst = world.commentService.post(alice, contentId, "第一条", true);
        var aliceSecond = world.commentService.post(alice, contentId, "第二条", true);
        var bobFirst = world.commentService.post(bob, contentId, "第三条", true);

        assertThat(aliceFirst.authorPersona()).isEqualTo(aliceSecond.authorPersona());
        assertThat(bobFirst.authorPersona().alias()).as("同帖内不得与已有匿名昵称撞名")
                .isNotEqualTo(aliceFirst.authorPersona().alias());
        assertThat(aliceFirst.authorPersona().alias()).as("不得与帖主昵称撞名")
                .isNotEqualTo(world.contentAccess.personaOf(contentId).alias());
    }

    @Test
    @DisplayName("跨帖重随机：同一评论者在两个匿名帖下的 persona 与昵称互不相同（D1）")
    void crossThreadReRandomizesPersona() {
        registerAnonymousContent();
        var otherContent = SocialFixtures.id("c8");
        AnonymousPersona otherOwnerPersona = AnonymousPersonaGenerator.derive(
                AnonymousPersonaGenerator.deriveSeed(SECRET, otherContent.value(),
                        SocialFixtures.CONTENT_OWNER.value()), 0);
        world.contentAccess.register(otherContent, SocialFixtures.CONTENT_OWNER, SocialFixtures.SCHOOL_A,
                true, SchoolAccessPolicyMode.OFF, otherOwnerPersona);
        var alice = world.verifiedCommenter("pcross0001");

        var inFirst = world.commentService.post(alice, contentId, "帖一", true);
        var inSecond = world.commentService.post(alice, otherContent, "帖二", true);

        assertThat(inFirst.authorPersona().alias()).as("跨帖昵称重随机")
                .isNotEqualTo(inSecond.authorPersona().alias());
        assertThat(inFirst.authorPersona()).isNotEqualTo(inSecond.authorPersona());
    }

    @Test
    @DisplayName("删光重评同身份：软删行仍计入复用与占用（防删评洗身份）")
    void deletedCommentsKeepPersonaAndOccupancy() {
        registerAnonymousContent();
        var alice = world.verifiedCommenter("pdelete0001");
        var first = world.commentService.post(alice, contentId, "将被删除", true);
        var comment = world.comments.findById(first.commentId()).orElseThrow();
        world.commentService.delete(alice, first.commentId());

        var repost = world.commentService.post(alice, contentId, "删后重评", true);

        assertThat(repost.authorPersona()).isEqualTo(first.authorPersona());
        assertThat(world.comments.findAuthorPersonaInThread(contentId, alice.actorId()).orElseThrow())
                .isEqualTo(first.authorPersona());
    }

    @Test
    @DisplayName("密钥供给器已装配但密钥为空：fail-closed 拒绝（CAPABILITY_NOT_CONFIGURED），不伪装成功")
    void emptySecretFailsClosed() {
        registerAnonymousContent();
        world.commentService.setAnonymousPersonaSecretSupplier(() -> new byte[0]);

        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> world.commentService.post(world.verifiedCommenter("pempty0001"), contentId,
                        "空密钥", true))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED));
    }
}
