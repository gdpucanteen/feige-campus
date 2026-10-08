package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.CommentApplicationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 楼中楼回复者预览（契约 {@code Comment.replyAuthors}）：一级评论列表随行下发 ≤3 位最新
 * <b>可见</b>回复作者，供客户端折叠态头像堆叠，无需先展开楼层。验收三件事：
 * 预览与回复行自身视图<b>同一暴露口径</b>（别名/脱敏同源，禁止旁路）、治理态回复不进预览、
 * 无回复/非 thread 路径字段缺席。
 */
@DisplayName("楼中楼回复者预览")
class CommentReplyPreviewTest {

    private SocialFixtures.World world;
    private com.feige.v2.kernel.id.PublicId contentId;

    @BeforeEach
    void setUp() {
        world = new SocialFixtures.World();
        contentId = SocialFixtures.id("c0");
        world.gatedContent(contentId, SocialFixtures.CONTENT_OWNER,
                com.feige.v2.contracts.access.SchoolAccessPolicyMode.VERIFIED_ONLY);
    }

    @Test
    @DisplayName("thread 随行下发预览：≤3 位最新可见回复作者，与回复行视图同源；匿名回复给别名+『认证用户』")
    void previewMirrorsReplyExposure() {
        var root = world.commentService.post(world.verifiedCommenter("pvroot0001"), contentId, "主楼层", false);

        var r1 = world.commentService.reply(commenter("b1"), contentId, root.commentId(), "回复一", false);
        var r2 = world.commentService.reply(commenter("b2"), contentId, root.commentId(), "回复二", false);
        var r3 = world.commentService.reply(commenter("b3"), contentId, root.commentId(), "匿名回复", true);
        var r4 = world.commentService.reply(commenter("b4"), contentId, root.commentId(), "回复四", false);
        var r5 = world.commentService.reply(commenter("b5"), contentId, root.commentId(), "回复五", false);

        CursorPage<CommentApplicationService.CommentView> page =
                world.commentService.thread(world.verifiedViewer(), contentId, null, 20);
        assertThat(page.items()).hasSize(1);
        CommentApplicationService.CommentView view = page.items().get(0);

        // 预览 = 楼中楼读出（id 倒序）的前 3 条可见回复，且与回复行视图同源（同 ID 同 handle 同脱敏位）。
        // 注意：同毫秒生成的 UUIDv7 次序由随机位决定，这里断言"预览 ⇄ 回复行"同源同序，
        // 而不是回复的创建顺序——后者在同一毫秒批量发帖下不可靠。
        CursorPage<CommentApplicationService.CommentView> replyRows =
                world.commentService.replies(world.verifiedViewer(), root.commentId(), null, 20);
        assertThat(replyRows.items()).hasSize(5);
        List<CommentApplicationService.ReplyAuthor> preview = view.replyAuthors();
        assertThat(preview).hasSize(3);
        for (int index = 0; index < 3; index += 1) {
            var row = replyRows.items().get(index);
            assertThat(preview.get(index).authorId()).isEqualTo(row.exposedAuthorId());
            assertThat(preview.get(index).handle()).isEqualTo(row.authorHandle());
            assertThat(preview.get(index).masked()).isEqualTo(row.maskedAuthor());
        }
        // 预览里恰好有一条匿名回复（r3，"认证用户"），按 ID 定位校验脱敏口径
        CommentApplicationService.ReplyAuthor anonymous = preview.stream()
                .filter(author -> author.authorId().value().equals(r3.exposedAuthorId().value()))
                .findFirst().orElseThrow(() -> new AssertionError("匿名回复必须进预览"));
        assertThat(anonymous.masked()).as("匿名回复必须脱敏").isTrue();
        assertThat(anonymous.handle()).isEqualTo("认证用户");
    }

    @Test
    @DisplayName("治理态回复不进预览：删除后立即从堆叠消失，剩余可见回复顶上")
    void moderatedRepliesStayOut() {
        var root = world.commentService.post(world.verifiedCommenter("pvgroot001"), contentId, "主楼层", false);
        var r1 = world.commentService.reply(commenter("c1"), contentId, root.commentId(), "会被删除", false);
        world.commentService.reply(commenter("c2"), contentId, root.commentId(), "留下的回复", false);
        world.commentService.delete(commenter("c1"), r1.commentId());

        CursorPage<CommentApplicationService.CommentView> page =
                world.commentService.thread(world.verifiedViewer(), contentId, null, 20);
        CommentApplicationService.CommentView view = page.items().get(0);
        assertThat(view.replyAuthors()).hasSize(1);
        assertThat(view.replyAuthors().get(0).authorId())
                .as("被删回复的作者不得出现在预览里")
                .isNotEqualTo(r1.exposedAuthorId());
    }

    @Test
    @DisplayName("无回复与回复路径不携带预览：thread 无回复楼层及 replies() 回复行均为缺席")
    void absentWhereNotApplicable() {
        var withReplies = world.commentService.post(world.verifiedCommenter("pvn000001"), contentId, "有回复楼层", false);
        world.commentService.post(world.verifiedCommenter("pvn000002"), contentId, "无回复楼层", false);
        world.commentService.reply(commenter("d1"), contentId, withReplies.commentId(), "回复", false);

        CursorPage<CommentApplicationService.CommentView> page =
                world.commentService.thread(world.verifiedViewer(), contentId, null, 20);
        assertThat(page.items()).hasSize(2);
        var noReply = page.items().stream()
                .filter(view -> view.body().equals("无回复楼层")).findFirst().orElseThrow();
        var hasReply = page.items().stream()
                .filter(view -> view.body().equals("有回复楼层")).findFirst().orElseThrow();
        assertThat(noReply.replyAuthors()).as("无回复 → 预览缺席").isNull();
        assertThat(hasReply.replyAuthors()).hasSize(1);

        CursorPage<CommentApplicationService.CommentView> replies =
                world.commentService.replies(world.verifiedViewer(), withReplies.commentId(), null, 20);
        assertThat(replies.items()).hasSize(1);
        assertThat(replies.items().get(0).replyAuthors()).as("回复行自身不重复携带预览").isNull();
    }

    @Test
    @DisplayName("评论配图（V64）：媒体闸放行后引用冻结进聚合，列表/回复行按事实携带；重复引用被聚合拒")
    void commentMediaFreezesIntoAggregate() {
        var root = world.commentService.post(world.verifiedCommenter("pvmroot001"), contentId, "带图楼层", false);
        var mediaA = SocialFixtures.id("f1");
        var mediaB = SocialFixtures.id("f2");

        var withMedia = world.commentService.reply(commenter("e1"), contentId, root.commentId(), "看图", false,
                java.util.List.of(mediaA, mediaB));
        assertThat(withMedia.mediaIds()).containsExactly(mediaA, mediaB);

        // 列表读出：主楼层与回复行各自携带自己的配图事实
        CursorPage<CommentApplicationService.CommentView> page =
                world.commentService.thread(world.verifiedViewer(), contentId, null, 20);
        assertThat(page.items().get(0).mediaIds()).as("主楼层无配图 → 空表").isEmpty();
        CursorPage<CommentApplicationService.CommentView> replies =
                world.commentService.replies(world.verifiedViewer(), root.commentId(), null, 20);
        assertThat(replies.items().get(0).mediaIds()).containsExactly(mediaA, mediaB);

        // 聚合不变式：同一媒体重复引用直接拒（媒体闸之外的第二道防线）
        var aggregate = com.feige.v2.social.domain.Comment.post(SocialFixtures.id("e1"), contentId,
                SocialFixtures.SCHOOL_A, SocialFixtures.id("e3"), false, null,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, "主楼层",
                java.time.Instant.parse("2026-09-18T10:00:00Z"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        com.feige.v2.social.domain.Comment.reply(aggregate, SocialFixtures.id("e2"),
                                SocialFixtures.id("e2"), false, null,
                                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, "重复引用",
                                java.time.Instant.parse("2026-09-18T10:00:00Z"),
                                java.util.List.of(mediaA, mediaA)))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }

    /** 独立作者上下文：夹具的 verifiedCommenter 共享同一 actor，预览验收需要每条回复不同人。 */
    private com.feige.v2.social.application.SocialCommandContext commenter(String key) {
        var actorId = SocialFixtures.id(key);
        world.actors.register(actorId, "回复者-" + key, SocialFixtures.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED);
        return SocialFixtures.World.ctx(actorId, com.feige.v2.contracts.tenant.ActorRole.STUDENT,
                SocialFixtures.SCHOOL_A, com.feige.v2.contracts.access.VerificationStatus.VERIFIED,
                SocialFixtures.SCHOOL_A, key + "-idem-0001");
    }
}
