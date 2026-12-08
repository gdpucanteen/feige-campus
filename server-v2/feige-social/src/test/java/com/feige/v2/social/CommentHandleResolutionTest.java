package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.CommentApplicationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 评论面作者句柄批查（A1，2026-11-15）：读取路径（thread/replies/single）此前恒传 null 快照，
 * 实名评论的昵称退化为 authorId 前 8 位（"0192ab3c"）——与详情内嵌评论出口
 * （{@code JooqCommentThreadQueryAdapter} join account.display_name）口径分裂，整页评论区
 * 显示 UUID 截断。修复后：本页实名作者一次 IN 批查 display_name，缺席（注销/读不到行）才
 * 回落前缀占位；历史匿名评论由治理视角读取。
 */
@DisplayName("评论作者句柄批查（A1）")
class CommentHandleResolutionTest {

    private SocialFixtures.World world;
    private PublicId contentId;

    @BeforeEach
    void setUp() {
        world = new SocialFixtures.World();
        contentId = SocialFixtures.id("d0");
        world.gatedContent(contentId, SocialFixtures.CONTENT_OWNER, SchoolAccessPolicyMode.VERIFIED_ONLY);
    }

    @Test
    @DisplayName("thread/replies 返回真实展示名：不再显示 authorId 前 8 位；前缀仅是缺席兜底")
    void threadReturnsRealHandles() {
        var top = world.commentService.post(world.verifiedCommenter("ha-key-001"), contentId, "实名楼层", false);
        var replyAuthor = SocialFixtures.id("d2");
        world.actors.register(replyAuthor, "楼中楼同学", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        var reply = world.commentService.reply(
                SocialFixtures.World.ctx(replyAuthor, com.feige.v2.contracts.tenant.ActorRole.STUDENT,
                        SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A,
                        "d2-handle-idem-01"),
                contentId, top.commentId(), "实名回复", false);

        // 登记过的账号 → 批查命中 → 昵称是真实展示名，而不是 ID 前缀
        var page = world.commentService.thread(world.verifiedViewer(), contentId, null, 20);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).authorHandle())
                .as("实名评论必须显示展示名，不得显示 authorId 前 8 位")
                .isEqualTo("认证同学")
                .isNotEqualTo(top.exposedAuthorId().value().substring(0, 8));
        // 前 8 位是 UUIDv7 前缀形态（不含"认证同学"这类人名），双保险断言
        assertThat(page.items().get(0).authorHandle()).doesNotMatch("[0-9a-f]{8}");

        // 楼中楼回复行同样批查命中；预览与回复行同源（既有约定不回退）
        var replies = world.commentService.replies(world.verifiedViewer(), top.commentId(), null, 20);
        assertThat(replies.items()).hasSize(1);
        assertThat(replies.items().get(0).authorHandle()).isEqualTo("楼中楼同学");
        assertThat(page.items().get(0).replyAuthors().get(0).handle()).isEqualTo("楼中楼同学");
        assertThat(reply.exposedAuthorId()).isEqualTo(replyAuthor);
    }

    @Test
    @DisplayName("历史匿名评论只供治理读取，公开评论列表不展示")
    void historicalAnonymousCommentIsHidden() {
        world.commentService.post(world.verifiedCommenter("hb-key-001"), contentId, "实名层", false);
        var anonymous = com.feige.v2.social.domain.Comment.post(PublicId.random(), contentId,
                SocialFixtures.SCHOOL_A, SocialFixtures.VERIFIED_COMMENTER, true, PublicId.random(),
                VerificationStatus.VERIFIED, "匿名层", world.time.now());
        world.comments.insert(anonymous);

        var page = world.commentService.thread(world.verifiedViewer(), contentId, null, 20);
        assertThat(page.items()).noneMatch(view -> view.commentId().equals(anonymous.id()));
        assertThat(world.commentService.adminThread(SocialFixtures.SCHOOL_A, contentId, null, 20).items())
                .anyMatch(row -> row.commentId().equals(anonymous.id()) && row.anonymous());
        assertThatThrownBy(() -> world.commentService.single(world.verifiedViewer(), anonymous.id()))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> world.commentService.context(world.verifiedViewer(), anonymous.id(), null, 1, 1))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        var realNameView = page.items().stream()
                .filter(view -> view.body().equals("实名层")).findFirst().orElseThrow();
        assertThat(realNameView.maskedAuthor()).isFalse();
        assertThat(realNameView.authorHandle()).doesNotMatch("[0-9a-f]{8}");
    }

    @Test
    void repliesUnderHistoricalAnonymousRootAreNotPublic() {
        var anonymous = com.feige.v2.social.domain.Comment.post(PublicId.random(), contentId,
                SocialFixtures.SCHOOL_A, SocialFixtures.VERIFIED_COMMENTER, true, PublicId.random(),
                VerificationStatus.VERIFIED, "旧匿名楼层", world.time.now());
        world.comments.insert(anonymous);
        var reply = com.feige.v2.social.domain.Comment.reply(anonymous, PublicId.random(),
                SocialFixtures.CONTENT_OWNER, false, null, VerificationStatus.VERIFIED,
                "旧楼层下的实名回复", world.time.now());
        world.comments.insert(reply);

        assertThat(world.commentService.thread(world.verifiedViewer(), contentId, null, 20).items()).isEmpty();
        assertThat(world.commentService.replies(world.verifiedViewer(), anonymous.id(), null, 20).items()).isEmpty();
        assertThat(world.comments.countOf(contentId)).isZero();
        assertThatThrownBy(() -> world.commentService.single(world.verifiedViewer(), reply.id()))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThat(world.commentService.adminThread(SocialFixtures.SCHOOL_A, contentId, null, 20).items())
                .hasSize(2);
    }

    @Test
    @DisplayName("作者缺席（已注销账号）回落前缀占位：注销账号的历史评论不会 500，也不会空名")
    void missingAuthorFallsBackToPrefix() {
        // 先注册后注销（模拟账号行被删）：写入路径校验作者存在，所以必须先注册再注销
        var ghostId = SocialFixtures.id("d9");
        world.actors.register(ghostId, "待注销同学", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        var ghost = world.commentService.post(
                SocialFixtures.World.ctx(ghostId, com.feige.v2.contracts.tenant.ActorRole.STUDENT,
                        SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A,
                        "d9-ghost-idem-01"),
                contentId, "幽灵楼层", false);
        world.actors.unregister(ghostId);

        var page = world.commentService.thread(world.verifiedViewer(), contentId, null, 20);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).authorHandle())
                .as("缺席作者按既有口径回落 ID 前 8 位占位（不空名、不 500）")
                .isEqualTo(ghost.exposedAuthorId().value().substring(0, 8));
    }

    @Test
    @DisplayName("单条读取（single）与写回执同口径：实名返回展示名")
    void singleMatchesWriteReceipt() {
        var top = world.commentService.post(world.verifiedCommenter("hd-key-001"), contentId, "单条层", false);
        var written = world.commentService.post(world.verifiedCommenter("hd-key-002"), contentId, "写回执层", false);
        var readBack = world.commentService.single(world.verifiedViewer(), written.commentId());

        assertThat(readBack.authorHandle())
                .as("写回执与读回读必须同一昵称口径（A1 前：写=真名、读=前缀，两口径打架）")
                .isEqualTo(written.authorHandle())
                .isNotEqualTo(written.exposedAuthorId().value().substring(0, 8));
        var topView = world.commentService.single(world.verifiedViewer(), top.commentId());
        assertThat(topView.authorHandle()).doesNotMatch("[0-9a-f]{8}");
    }
}
