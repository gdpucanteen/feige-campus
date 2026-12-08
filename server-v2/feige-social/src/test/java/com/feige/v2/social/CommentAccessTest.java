package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ActionDecision;
import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.access.SchoolActionDenied;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.FavoriteApplicationService;
import com.feige.v2.social.application.NotificationApplicationService;
import com.feige.v2.social.application.ReactionApplicationService;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.domain.FavoriteFolder;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 社交侧访问控制验收：闸门生效时评论/楼中楼不可见、通知与私信正文脱敏、收藏夹可见性、举报联动折叠。 */
@DisplayName("评论与社交出口的策略一致性")
class CommentAccessTest {

    private SocialFixtures.World world;
    private PublicId contentId;

    @Test
    @DisplayName("历史匿名评论自助页只映射本人未删除记录并按服务端学校隔离")
    void legacyAnonymousCommentsArePrivateAndAuthorScoped() {
        var author = world.owner("legacy-self-service");
        var own = Comment.post(PublicId.random(), contentId, author.tenantId(), author.actorId(), true,
                PublicId.random(), VerificationStatus.VERIFIED, "本人旧匿名评论", world.time.now());
        var deleted = Comment.post(PublicId.random(), contentId, author.tenantId(), author.actorId(), true,
                PublicId.random(), VerificationStatus.VERIFIED, "已删除历史评论", world.time.now());
        deleted.softDelete(author.actorId(), world.time.now());
        var otherSchool = Comment.post(PublicId.random(), contentId, SocialFixtures.SCHOOL_B, author.actorId(), true,
                PublicId.random(), VerificationStatus.VERIFIED, "其他学校记录", world.time.now());
        world.comments.insert(own);
        world.comments.insert(deleted);
        world.comments.insert(otherSchool);

        var page = world.commentService.myLegacyAnonymousComments(author.viewerAccess(), null, 20);

        assertThat(page.items()).singleElement().satisfies(view -> {
            assertThat(view.commentId()).isEqualTo(own.id());
            assertThat(view.body()).isEqualTo("本人旧匿名评论");
        });
        var otherUser = SocialFixtures.World.ctx(PublicId.random(), com.feige.v2.contracts.tenant.ActorRole.STUDENT,
                SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A, "legacy-other-user");
        assertThat(world.commentService.myLegacyAnonymousComments(otherUser.viewerAccess(), null, 20).items())
                .isEmpty();
    }

    @Test
    @DisplayName("作者重发历史匿名评论时创建实名主评论，永久来源映射使不同幂等键也只产生一条")
    void legacyAnonymousCommentRepublishIsDurablyMappedAndIdempotent() {
        var author = world.owner("legacy-republish-seed");
        var source = Comment.post(PublicId.random(), contentId, author.tenantId(), author.actorId(), true,
                PublicId.random(), VerificationStatus.VERIFIED, "旧匿名回复", world.time.now());
        world.comments.insert(source);

        var first = world.commentService.republishLegacyAnonymous(world.owner("legacy-republish-key-01"), source.id());
        var replayWithNewKey = world.commentService.republishLegacyAnonymous(world.owner("legacy-republish-key-02"), source.id());

        assertThat(first.commentId()).isEqualTo(replayWithNewKey.commentId());
        assertThat(first.parentId()).isNull();
        assertThat(first.body()).isEqualTo("旧匿名回复");
        assertThat(first.exposedAuthorId()).isEqualTo(author.actorId());
        assertThat(world.rawComments()).filteredOn(comment -> comment.id().equals(first.commentId())).singleElement()
                .satisfies(comment -> assertThat(comment.anonymous()).isFalse());
    }

    @Test
    @DisplayName("历史匿名回复重发成为新的一级评论，不保留匿名父楼层关系")
    void legacyAnonymousReplyRepublishDoesNotCarryItsParentRelation() {
        var author = world.verifiedCommenter("legacy-reply-author");
        var root = Comment.post(PublicId.random(), contentId, author.tenantId(), author.actorId(), false,
                null, VerificationStatus.VERIFIED, "实名楼层", world.time.now());
        var reply = Comment.reply(root, PublicId.random(), author.actorId(), true, PublicId.random(),
                VerificationStatus.VERIFIED, "旧匿名回复", world.time.now());
        world.comments.insert(root);
        world.comments.insert(reply);

        var published = world.commentService.republishLegacyAnonymous(
                world.verifiedCommenter("legacy-reply-publish"), reply.id());

        assertThat(published.commentId()).isNotEqualTo(reply.id());
        assertThat(published.parentId()).isNull();
        assertThat(published.rootId()).isEqualTo(published.commentId());
    }

    @Test
    @DisplayName("其他作者和已隐藏历史匿名评论不能走实名重发路径")
    void legacyAnonymousRepublishRequiresVisibleSourceOwnedByActor() {
        var sourceAuthor = world.owner("legacy-republish-owner");
        var source = Comment.post(PublicId.random(), contentId, sourceAuthor.tenantId(), sourceAuthor.actorId(), true,
                PublicId.random(), VerificationStatus.VERIFIED, "旧匿名评论", world.time.now());
        var hidden = Comment.post(PublicId.random(), contentId, sourceAuthor.tenantId(), sourceAuthor.actorId(), true,
                PublicId.random(), VerificationStatus.VERIFIED, "已隐藏评论", world.time.now());
        hidden.hideByModeration(world.time.now());
        world.comments.insert(source);
        world.comments.insert(hidden);

        assertThatThrownBy(() -> world.commentService.republishLegacyAnonymous(
                world.verifiedCommenter("legacy-republish-other"), source.id()))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> world.commentService.republishLegacyAnonymous(sourceAuthor, hidden.id()))
                .isInstanceOf(RuntimeException.class);
        assertThat(world.rawComments()).hasSize(2);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = BusinessAction.class, names = {
            "FORUM_DETAIL", "FORUM_COMMENTS_READ", "FORUM_REPLIES_READ"})
    void forumReferencesFollowTheActualPostRootAndReplyReadRules(BusinessAction gate) {
        var ctx = world.owner("read-rule-owner");
        var root = world.commentService.post(world.owner("read-rule-root"), contentId, "根", false).commentId();
        var reply = world.commentService.replyTo(world.owner("read-rule-child"), root, "回复", false).commentId();
        var target = gate == BusinessAction.FORUM_DETAIL ? contentId : gate == BusinessAction.FORUM_COMMENTS_READ ? root : reply;
        var type = target.equals(contentId) ? ReactionTargetType.CONTENT : ReactionTargetType.COMMENT;
        var folder = world.favoriteService.create(ctx, "学习");
        world.favoriteService.favoriteItem(world.owner("read-rule-pin"), folder.folderId(), type, target);
        ActionDecisionPort decisions = request -> new ActionDecision(request.action().key,
                request.action() == gate && request.objectId().equals(target) ? ActionDecision.Outcome.DENIED
                        : ActionDecision.Outcome.CONTINUE, request.action().verified, 5);
        world.reactionService.setActionDecisions(decisions);
        world.commentService.setActionDecisions(decisions);
        assertThatThrownBy(() -> world.reactionService.react(ctx, target, type, ReactionKind.LIKE, null))
                .isInstanceOf(SchoolActionDenied.class);
        assertThatThrownBy(() -> world.commentService.replyTo(ctx, root, "新回复", false, null, reply))
                .isInstanceOf(SchoolActionDenied.class);
        var masked = world.favoriteService.items(ctx.viewerAccess(), folder.folderId(), null, 20).items().getFirst();
        assertThat(masked.targetId()).isNull();
        assertThat(world.reactionService.cancelById(ctx, masked.favoriteItemId())).isTrue();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = BusinessAction.class, names = {
            "FORUM_COMMENT_CREATE", "FORUM_REPLY_CREATE", "FORUM_MENTION",
            "FORUM_REACT", "FORUM_FAVORITE", "FORUM_FOLLOW_AUTHOR"})
    void configuredInteractionsCheckTheActorAndTarget(BusinessAction restricted) {
        var ctx = world.owner("target-check");
        PublicId peer = SocialFixtures.VERIFIED_COMMENTER;
        var root = world.commentService.post(world.owner("seed-comment"), contentId, "楼根", false).commentId();
        ActionDecisionPort gate = request -> {
            boolean deny = request.action() == restricted && restricted.wiring == BusinessAction.Wiring.CONFIGURABLE;
            if (deny) {
                assertThat(request.actor().actorId()).isEqualTo(ctx.actorId());
                if (restricted == BusinessAction.FORUM_FOLLOW_AUTHOR) assertThat(request.peerId()).isEqualTo(peer);
                else assertThat(request.objectId()).isEqualTo(restricted == BusinessAction.FORUM_REPLY_CREATE ? root : contentId);
            }
            return new ActionDecision(request.action().key, deny ? ActionDecision.Outcome.DENIED
                    : ActionDecision.Outcome.CONTINUE, request.action().verified, 2);
        };
        world.followService.setActionDecisions(gate);
        world.reactionService.setActionDecisions(gate);
        world.commentService.setActionDecisions(gate);
        assertThatThrownBy(() -> {
            switch (restricted) {
                case FORUM_REPLY_CREATE -> world.commentService.replyTo(ctx, root, "回复", false);
                case FORUM_COMMENT_CREATE, FORUM_MENTION ->
                    world.commentService.post(ctx, contentId, "@同学", false, List.of(),
                            List.of(new com.feige.v2.social.domain.CommentMention(peer, 0, 3)));
                case FORUM_REACT, FORUM_FAVORITE -> world.reactionService.react(ctx, contentId, ReactionTargetType.CONTENT,
                        restricted == BusinessAction.FORUM_REACT ? ReactionKind.LIKE : ReactionKind.FAVORITE, null);
                case FORUM_FOLLOW_AUTHOR -> world.followService.follow(ctx, peer, null);
                default -> throw new AssertionError(restricted);
            }
        }).isInstanceOf(SchoolActionDenied.class);
    }

    @Test
    void schoolBlocksNewFollowsBeforeRecordingTheRelationship() {
        world.followService.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                request.action().verified, 3));
        assertThatThrownBy(() -> world.followService.follow(world.owner("school-follow"), SocialFixtures.VERIFIED_COMMENTER, null))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
    }

    @Test
    void schoolReactionRulesApplyToForumLikesAndFavoritesIndependently() {
        world.reactionService.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, request.action() == com.feige.v2.contracts.access.BusinessAction.FORUM_REACT
                        ? com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED
                        : com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE, request.action().verified, 3));
        assertThatThrownBy(() -> world.reactionService.react(world.owner("deny-forum-like"),
                contentId, ReactionTargetType.CONTENT, ReactionKind.LIKE, null))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
    }

    @Test
    void anonymousCommentCannotBeEnabledBySchoolActionPolicy() {
        world.commentService.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, request.action() == com.feige.v2.contracts.access.BusinessAction.FORUM_COMMENT_ANONYMOUS
                        ? com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED
                        : com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE, request.action().verified, 2));
        assertThatThrownBy(() -> world.commentService.post(world.owner("anonymous-deny"), contentId, "评论正文", true))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void newAnonymousCommentAndReplyAreRejectedBeforeWriting() {
        var actor = world.owner("no-anon-comment");
        var root = world.commentService.post(world.owner("plain-root"), contentId, "实名楼层", false).commentId();
        int before = world.comments.all().size();

        assertThatThrownBy(() -> world.commentService.post(actor, contentId, "匿名评论", true))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> world.commentService.replyTo(actor, root, "匿名回复", true))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThat(world.comments.all()).hasSize(before);
    }

    @Test
    @DisplayName("历史匿名评论及其回复楼层不可继续公开对话")
    void legacyAnonymousThreadRejectsNewReplies() {
        var anonymousRoot = Comment.post(PublicId.random(), contentId, SocialFixtures.SCHOOL_A,
                SocialFixtures.CONTENT_OWNER, true, PublicId.random(), VerificationStatus.VERIFIED,
                "历史匿名评论", world.time.now(), List.of(), "秋天的木", "fox");
        var legacyReply = Comment.reply(anonymousRoot, PublicId.random(), SocialFixtures.VERIFIED_COMMENTER,
                false, null, VerificationStatus.VERIFIED, "旧的实名回复", world.time.now());
        world.comments.insert(anonymousRoot);
        world.comments.insert(legacyReply);
        int before = world.comments.all().size();
        var actor = world.verifiedCommenter("legacy-thread-reply");

        assertThatThrownBy(() -> world.commentService.replyTo(actor, anonymousRoot.id(), "新回复", false))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThatThrownBy(() -> world.commentService.replyTo(actor, legacyReply.id(), "回复旧楼层", false))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThat(world.comments.all()).hasSize(before);
        assertThat(world.notifications.pageOf(SocialFixtures.CONTENT_OWNER, SocialFixtures.SCHOOL_A,
                false, null, 20).items()).isEmpty();
    }

    @Test
    @DisplayName("历史匿名评论及其旧回复不可经旧 ID 新建举报案件")
    void legacyAnonymousThreadCannotReceiveNewReports() {
        var anonymousRoot = Comment.post(PublicId.random(), contentId, SocialFixtures.SCHOOL_A,
                SocialFixtures.CONTENT_OWNER, true, PublicId.random(), VerificationStatus.VERIFIED,
                "历史匿名评论", world.time.now(), List.of(), "秋天的木", "fox");
        var legacyReply = Comment.reply(anonymousRoot, PublicId.random(), SocialFixtures.VERIFIED_COMMENTER,
                false, null, VerificationStatus.VERIFIED, "旧的实名回复", world.time.now());
        world.comments.insert(anonymousRoot);
        world.comments.insert(legacyReply);

        assertThatThrownBy(() -> world.reportService.file(world.verifiedCommenter("legacy-report-root"), anonymousRoot.id(),
                ReactionTargetType.COMMENT, Report.Reason.SPAM, "举报旧匿名评论"))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThatThrownBy(() -> world.reportService.file(world.verifiedCommenter("legacy-report-reply"), legacyReply.id(),
                ReactionTargetType.COMMENT, Report.Reason.SPAM, "举报旧楼层回复"))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThat(world.reports.rowsCount()).isZero();
    }

    @BeforeEach
    void gateContent() {
        world = new SocialFixtures.World();
        contentId = SocialFixtures.id("c0");
        world.gatedContent(contentId, SocialFixtures.CONTENT_OWNER, SchoolAccessPolicyMode.VERIFIED_ONLY);
        world.contentSummaries.seed(contentId, SocialFixtures.SECRET_BODY);
    }

    @Test
    void historicalTargetsAreUnknownAndModeratedTargetsExposeOnlyTheirState() {
        var root = world.commentService.post(world.owner("safetarget00"), contentId, "root", false).commentId();
        var target = world.commentService.replyTo(world.verifiedCommenter("safetarget01"), root, "secret", false).commentId();
        var answer = world.commentService.replyTo(world.owner("safetarget02"), root, "answer", false, List.of(), target).commentId();
        var visible = world.commentService.single(world.verifiedViewer(), answer).replyTarget();
        assertThat(visible.commentId()).isEqualTo(target);
        assertThat(visible.excerpt()).isEqualTo("secret");
        assertThat(visible.author().authorId()).isEqualTo(SocialFixtures.VERIFIED_COMMENTER);
        var hidden = world.comments.findById(target).orElseThrow();
        long version = hidden.lockVersion();
        hidden.hideByReport(world.time.now());
        world.comments.update(hidden, version);
        var folded = world.commentService.single(world.verifiedViewer(), answer).replyTarget();
        assertThat(folded.state()).isEqualTo(CommentStatus.HIDDEN_BY_REPORT);
        assertThat(folded.author()).isNull();
        assertThat(folded.excerpt()).isNull();
        var old = world.commentService.reply(world.owner("safetarget03"), contentId, root, "legacy", false,
                List.of(), SocialFixtures.VERIFIED_COMMENTER);
        assertThat(world.commentService.single(world.verifiedViewer(), old.commentId()).replyTarget()).isNull();
        world.commentService.delete(world.verifiedCommenter("safetarget04"), target);
        var deleted = world.commentService.single(world.verifiedViewer(), answer).replyTarget();
        assertThat(deleted.state()).isEqualTo(CommentStatus.DELETED);
        assertThat(deleted.author()).isNull();
        assertThat(deleted.excerpt()).isNull();
        var crossSchool = com.feige.v2.contracts.access.ViewerAccess.anonymous(SocialFixtures.SCHOOL_B, 1L);
        assertThatThrownBy(() -> world.commentService.context(crossSchool, target, null, 1, 1))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    void onlySelectedSameSchoolFollowReceivesMentionAndReplyTakesPrecedence() {
        var actor = world.owner("mentionsauthor");
        var peer = SocialFixtures.VERIFIED_COMMENTER;
        String body = "@认证同学";
        var selected = List.of(new com.feige.v2.social.domain.CommentMention(peer, 0, body.length()));
        assertThatThrownBy(() -> world.commentService.post(actor, contentId, body, false, List.of(), selected))
                .isInstanceOf(V2Exception.class);
        world.followService.follow(world.owner("mentionsfollow"), peer, null);
        var root = world.commentService.post(world.owner("mentionspost1"), contentId, body, false, List.of(), selected);
        assertThat(world.notifications.all()).filteredOn(n -> n.targetId().equals(root.commentId()))
                .extracting(Notification::action).containsExactly(Notification.NotificationAction.MENTION);
        var target = world.commentService.replyTo(world.verifiedCommenter("mentionsreply1"), root.commentId(), "reply", false);
        var answer = world.commentService.replyTo(world.owner("mentionsreply2"), root.commentId(), body,
                false, List.of(), target.commentId(), selected);
        assertThat(world.notifications.all()).filteredOn(n -> n.targetId().equals(answer.commentId()))
                .extracting(Notification::action).containsExactly(Notification.NotificationAction.REPLY);
    }

    @Test
    void deepContextPagesBothDirectionsWithoutDuplicatesAndHonoursCurrentReader() {
        var roots = new java.util.ArrayList<PublicId>();
        for (int i = 0; i < 7; i++) {
            roots.add(world.commentService.post(world.owner("contextroot" + i), contentId, "root", false).commentId());
        }
        PublicId root = roots.getLast();
        var ids = new java.util.ArrayList<PublicId>();
        for (int i = 0; i < 26; i++) {
            ids.add(world.commentService.replyTo(world.verifiedCommenter("contextchild" + i), root,
                    "child" + i, false).commentId());
        }
        ids.sort(java.util.Comparator.comparing(PublicId::value));
        PublicId target = ids.get(20);
        var first = world.commentService.context(world.verifiedViewer(), target, null, 2, 2);
        assertThat(first.rootCommentId()).isEqualTo(root);
        assertThat(first.items()).extracting(CommentApplicationService.CommentView::commentId)
                .containsExactly(ids.get(22), ids.get(21), target, ids.get(19), ids.get(18));
        assertThat(world.commentService.context(world.verifiedViewer(), target, first.olderCursor(), 2, 2).items())
                .extracting(CommentApplicationService.CommentView::commentId).startsWith(ids.get(17), ids.get(16));
        assertThat(world.commentService.context(world.verifiedViewer(), target, first.newerCursor(), 2, 2).items())
                .extracting(CommentApplicationService.CommentView::commentId).contains(ids.get(23), ids.get(24))
                .doesNotContain(ids.get(22));
        assertThatThrownBy(() -> world.commentService.context(world.unverifiedViewer(), target, null, 2, 2))
                .isInstanceOf(V2Exception.class);
        world.commentService.delete(world.owner("contextdelroot"), root);
        assertThatThrownBy(() -> world.commentService.context(world.verifiedViewer(), target, null, 2, 2))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    void replyToCommentKeepsExactTargetAndSendsOneNotificationPerRecipient() {
        PublicId root = world.commentService.post(world.owner("targetroot01"), contentId, "root", false).commentId();
        PublicId target = world.commentService.replyTo(world.verifiedCommenter("targetchild01"), root,
                "target", false).commentId();
        assertThat(world.notifications.all()).extracting(Notification::action)
                .containsExactly(Notification.NotificationAction.REPLY);
        PublicId answer = world.commentService.replyTo(world.owner("targetreply01"), root,
                "answer", false, List.of(), target).commentId();
        assertThat(world.comments.findById(answer).orElseThrow())
                .extracting("replyToCommentId").isEqualTo(target);
        assertThat(world.notifications.all()).filteredOn(n -> n.targetId().equals(answer))
                .singleElement().satisfies(n -> {
                    assertThat(n.recipientId()).isEqualTo(SocialFixtures.VERIFIED_COMMENTER);
                    assertThat(n.route()).isEqualTo("/v2/pages/content-detail/index?id=" + contentId.value()
                            + "&rootCommentId=" + root.value() + "&commentId=" + answer.value());
                });
        assertThatThrownBy(() -> world.commentService.replyTo(world.owner("targetreply01"), root,
                "answer", false, List.of(), root)).isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("已删/折叠父评论不可续楼（B2）：治理绕过口收口")
    void deletedParentCommentCannotBeReplied() {
        PublicId topLevel = world.commentService.post(world.verifiedCommenter("delpar0001"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        world.commentService.delete(world.verifiedCommenter("delpar0001"), topLevel);

        assertThatThrownBy(() -> world.commentService.reply(world.owner("delpar0002"), contentId, topLevel,
                SocialFixtures.SECRET_REPLY, false))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("回复幂等键带父维度（B2）：同键先顶层后回复不再静默串条")
    void replyIdempotencyScopeIncludesParent() {
        PublicId topLevel = world.commentService.post(world.verifiedCommenter("idempar01"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();

        // 同一幂等键：第一次顶层成功；同键改发回复——旧代码命中顶层的重放（静默串条），
        // B2 后回复作用域带父维度，正常创建为楼层回复
        world.commentService.post(world.owner("idempar02"), contentId, "第一条", false);
        CommentApplicationService.CommentView reply = world.commentService.reply(world.owner("idempar02"),
                contentId, topLevel, "同键回复", false);

        assertThat(reply.commentId()).as("必须创建新楼层而不是串回顶层评论").isNotEqualTo(topLevel);
        assertThat(reply.parentId()).as("挂在被回复楼层下").isEqualTo(topLevel);
        assertThat(world.rawComments()).as("回复事实真实落库").hasSize(3);
    }

    @Test
    @DisplayName("已认证读者可发言，未认证读者既看不到也发不出评论")
    void commentThreadHiddenAndUncommentableForUnverifiedReader() {
        CommentApplicationService.CommentView posted = world.commentService.post(
                world.verifiedCommenter("commentkey01"), contentId, SocialFixtures.SECRET_COMMENT, false);
        assertThat(posted.body()).isEqualTo(SocialFixtures.SECRET_COMMENT);

        CursorPage<CommentApplicationService.CommentView> denied = world.commentService.thread(
                world.unverifiedViewer(), contentId, null, 20);
        assertThat(denied.items()).isEmpty();
        assertThat(denied.nextCursor())
                .as("无权时不返回游标，否则等于告诉调用方下面还有内容")
                .isNull();

        CursorPage<CommentApplicationService.CommentView> allowed = world.commentService.thread(
                world.verifiedViewer(), contentId, null, 20);
        assertThat(allowed.items()).hasSize(1);
        assertThat(allowed.items().get(0).body()).isEqualTo(SocialFixtures.SECRET_COMMENT);

        assertThatThrownBy(() -> world.commentService.post(world.unverifiedReader("commentkey02"), contentId,
                "未认证者想发言", false))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
        // 存储层仍保留原始事实：脱敏发生在出口，而不是写库时丢弃。
        assertThat(world.rawComments()).allSatisfy(comment ->
                assertThat(comment.persistedBodyForStorage()).isEqualTo(SocialFixtures.SECRET_COMMENT));
    }

    @Test
    @DisplayName("楼中楼回复对未认证读者不可见，且不允许嵌套第三层")
    void nestedRepliesFollowSameDecision() {
        PublicId topLevel = world.commentService.post(world.verifiedCommenter("threadkey001"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        world.commentService.reply(world.owner("replykey0001"), contentId, topLevel, SocialFixtures.SECRET_REPLY,
                false);
        // 回归（论坛 P1-13）：回复路径不得触碰父行——reply_count 读侧推导，
        // 父行 CAS 只会制造热评并发回复的 409 风暴
        assertThat(world.comments.updateCalls.get())
                .as("发回复不应触发任何评论行更新")
                .isEqualTo(0);

        assertThat(world.commentService.replies(world.verifiedViewer(), contentId, topLevel, null, 10).items())
                .hasSize(1);
        assertThat(world.commentService.replies(world.unverifiedViewer(), contentId, topLevel, null, 10).items())
                .isEmpty();

        assertThatThrownBy(() -> world.commentService.reply(world.verifiedCommenter("replykey0002"), contentId,
                SocialFixtures.id("ce"), "回复一条不存在的评论", false))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("楼中楼按路径父评论 ID 读取（GET /comments/{id}/replies 口径）：反查内容成功，404 与空页口径同顶层")
    void repliesByRootCommentIdResolveContent() {
        // 回归（论坛 P0-1）：契约此前只有 POST /comments/{id}/replies，回复发得出、读不了。
        // 新增 listCommentReplies 后，读路径只拿得到父评论 ID，内容 ID 必须由父评论事实反查。
        PublicId topLevel = world.commentService.post(world.verifiedCommenter("rootkey0001"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        world.commentService.reply(world.owner("rootrep00001"), contentId, topLevel, SocialFixtures.SECRET_REPLY,
                false);

        CursorPage<CommentApplicationService.CommentView> page =
                world.commentService.replies(world.verifiedViewer(), topLevel, null, 10);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).body()).isEqualTo(SocialFixtures.SECRET_REPLY);
        assertThat(page.items().get(0).rootId()).isEqualTo(topLevel);

        // 无权读者：与 thread 同口径返回空页且不带游标
        CursorPage<CommentApplicationService.CommentView> denied =
                world.commentService.replies(world.unverifiedViewer(), topLevel, null, 10);
        assertThat(denied.items()).isEmpty();
        assertThat(denied.nextCursor()).isNull();

        // 父评论不存在：404（load 反查时抛），不是静默空页
        assertThatThrownBy(() -> world.commentService.replies(world.verifiedViewer(), PublicId.random(), null, 10))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("已删楼层的回复不可读：GET /comments/{id}/replies 返回空页，不暴露孤儿回复")
    void deletedRootRepliesAreNotReadable() {
        PublicId topLevel = world.commentService.post(world.verifiedCommenter("delroot00001"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        world.commentService.reply(world.owner("delrep000001"), contentId, topLevel, SocialFixtures.SECRET_REPLY,
                false);
        assertThat(world.commentService.replies(world.verifiedViewer(), contentId, topLevel, null, 10).items())
                .as("删除前回复可读")
                .hasSize(1);

        // 作者删除顶层评论后，其下回复不得再通过 API 读到：顶层在详情出口已整楼消失，
        // 若读接口仍返回孤儿回复，等于给出"这条评论曾经有回复"的旁路枚举面。
        world.commentService.delete(world.verifiedCommenter("delroot00002"), topLevel);

        CursorPage<CommentApplicationService.CommentView> afterDelete =
                world.commentService.replies(world.verifiedViewer(), contentId, topLevel, null, 10);
        assertThat(afterDelete.items()).as("已删楼层的回复必须不可读").isEmpty();
        assertThat(afterDelete.nextCursor()).as("空页不携带游标").isNull();
        // 路径反查口径（契约 GET /comments/{id}/replies）同样挡掉
        assertThat(world.commentService.replies(world.verifiedViewer(), topLevel, null, 10).items()).isEmpty();
    }

    @Test
    @DisplayName("通知出口按观看者重算：非收件人直接拒绝，无权收件人只拿占位文案，事实里从不存正文")
    void notificationBodyMaskedPerRecipient() {
        world.commentService.post(world.verifiedCommenter("notifykey001"), contentId, SocialFixtures.SECRET_COMMENT,
                false);

        // 收件人是未认证读者：内容闸门对他生效，通知只剩占位文案，且不暴露评论者身份。
        Notification gated = world.notificationService.issue(new NotificationApplicationService.Issuance(
                SocialFixtures.UNVERIFIED_READER, SocialFixtures.VERIFIED_COMMENTER,
                Notification.NotificationAction.COMMENT, Notification.NotificationTargetType.CONTENT,
                contentId, contentId, SocialFixtures.SCHOOL_A, "event-gated-reader",
                SocialFixtures.VERIFIED_COMMENTER)).notification();
        NotificationApplicationService.NotificationView forUnverified = world.notificationService.render(
                world.newViewer(SocialFixtures.UNVERIFIED_READER, VerificationStatus.UNVERIFIED, null), gated);
        assertThat(forUnverified.allowed()).isFalse();
        assertThat(forUnverified.body()).isEqualTo(AccessDecision.MASKED_EXCERPT);
        assertThat(forUnverified.exposedActorId()).isNull();
        assertThat(forUnverified.contentId()).isNull();
        assertThat(forUnverified.targetId()).isNull();
        assertThat(forUnverified.route()).isNull();

        // 别人的通知不是读取接口：非收件人（即使已认证）一律拒绝，而不是返回一份脱敏副本。
        Notification forOwner = world.notifications.findFirstFor(SocialFixtures.CONTENT_OWNER).orElseThrow();
        assertThatThrownBy(() -> world.notificationService.render(world.verifiedViewer(), forOwner))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        assertThat(world.notifications.all())
                .as("通知事实里根本不存正文，任何忘记脱敏的出口都不会泄漏原文")
                .noneMatch(stored -> stored.toString().contains(SocialFixtures.SECRET_COMMENT));
    }

    @Test
    @DisplayName("重复互动各自成通知：同人二评、同父二复都不得被去重键吞掉")
    void repeatedInteractionsEachNotify() {
        // 回归（论坛 P1-4/5）：作者通知此前顶层用 contentId、回复用 parentId 当 targetId，
        // 同一人第二次互动撞出相同 (recipient, actor, action, target) 去重键 → 静默吞掉。
        PublicId topLevel = world.commentService.post(world.verifiedCommenter("dupcmt0001"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        world.commentService.reply(world.owner("duprpl00001"), contentId, topLevel, SocialFixtures.SECRET_REPLY,
                false);

        long afterFirst = world.notifications.size();
        // 同一人（actor 相同、幂等键不同）对同一内容的第二条评论：
        // 新幂等键 = 新命令 = 新评论事实，作者通知必须各落一条
        world.commentService.post(world.verifiedCommenter("dupcmt0002"), contentId, "第二条评论", false);
        // 同一人对同一父评论的第二条回复
        world.commentService.reply(world.owner("duprpl00002"), contentId, topLevel, "第二条回复", false);

        assertThat(world.notifications.size())
                .as("四次互动（1评1复+1评1复）必须各落一条通知事实")
                .isEqualTo(afterFirst + 2);
    }

    @Test
    @DisplayName("DM 逐消息通知（论坛 P1-3 拍板）：同会话第二条消息各自成通知，未读随消息增长")
    void directMessageNotificationsArePerMessage() {
        SocialCommandContext firstSend = world.sender("dmpn000001");
        var first = world.messageService.send(firstSend, SocialFixtures.DM_RECEIVER, "第一条", null);
        long afterFirst = world.notifications.size();

        // 新幂等键 = 新命令 = 新消息事实（同键会被消息级幂等重放——那也是正确行为）
        var second = world.messageService.send(world.sender("dmpn000002"), SocialFixtures.DM_RECEIVER, "第二条", null);

        assertThat(world.notifications.size())
                .as("同会话第二条消息必须再落一条通知（此前被会话级去重键吞掉）")
                .isEqualTo(afterFirst + 1);
        assertThat(world.notifications.all())
                .filteredOn(notification -> notification.action() == com.feige.v2.social.domain.Notification.NotificationAction.DIRECT_MESSAGE)
                .hasSize(2);
    }

    @Test
    @DisplayName("通知幂等：同一事件重放只落一条事实，不同操作者不合并")
    void notificationIdempotencyKeepsActorsApart() {        PublicId alice = SocialFixtures.id("d1");
        PublicId bob = SocialFixtures.id("d2");
        world.actors.register(alice, "甲", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        world.actors.register(bob, "乙", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        PublicId target = SocialFixtures.id("d3");

        NotificationApplicationService.Issuance same = new NotificationApplicationService.Issuance(
                SocialFixtures.CONTENT_OWNER, alice, com.feige.v2.social.domain.Notification.NotificationAction.LIKE,
                com.feige.v2.social.domain.Notification.NotificationTargetType.CONTENT, target, contentId,
                SocialFixtures.SCHOOL_A, "event-1", alice);
        assertThat(world.notificationService.issue(same).created()).isTrue();
        assertThat(world.notificationService.issue(same).created()).isFalse();
        // 事件 ID 换了但业务动作相同：仍然只有一条事实，不会重复打扰收件人。
        assertThat(world.notificationService.issue(new NotificationApplicationService.Issuance(
                SocialFixtures.CONTENT_OWNER, alice, same.action(), same.targetType(), target, contentId,
                SocialFixtures.SCHOOL_A, "event-2", alice)).created()).isFalse();

        assertThat(world.notificationService.issue(new NotificationApplicationService.Issuance(
                SocialFixtures.CONTENT_OWNER, bob, same.action(), same.targetType(), target, contentId,
                SocialFixtures.SCHOOL_A, "event-3", bob)).created())
                .as("不同操作者必须各自一条事实，不能被错误合并")
                .isTrue();
        assertThat(world.notifications.size()).isEqualTo(2);
    }

    @Test
    @DisplayName("私信：双方不同校直接拒绝，投递前重新判定内容引用")
    void directMessageTenantAndContentGuards() {
        SocialCommandContext sender = world.sender("dmkey00001");
        assertThatThrownBy(() -> world.messageService.open(sender, SocialFixtures.OTHER_SCHOOL_READER))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);

        world.messageService.send(sender, SocialFixtures.DM_RECEIVER, SocialFixtures.SECRET_DM, contentId);
        List<String> pushed = world.realtime.deliveredTexts();
        assertThat(pushed).isNotEmpty();
        assertThat(pushed.get(0))
                .as("收件人未认证，引用的内容摘要必须是占位文案")
                .contains(AccessDecision.MASKED_EXCERPT)
                .doesNotContain(SocialFixtures.SECRET_BODY);

        PublicId foreignContent = SocialFixtures.id("c9");
        world.gatedContent(foreignContent, SocialFixtures.CONTENT_OWNER, SchoolAccessPolicyMode.VERIFIED_ONLY);
        world.contentSummaries.seed(foreignContent, SocialFixtures.SECRET_BODY);
        assertThatThrownBy(() -> world.messageService.send(
                world.ctx(SocialFixtures.UNVERIFIED_READER, ActorRole.STUDENT, SocialFixtures.SCHOOL_A,
                        VerificationStatus.UNVERIFIED, null, "dmkey00002"),
                SocialFixtures.DM_RECEIVER, "想分享", foreignContent))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
    }

    @Test
    @DisplayName("私信撤回保留事实，双方只看到占位；离线消息补发时重新判定")
    void revokeKeepsFactAndOfflineFlushRechecks() {
        SocialCommandContext sender = world.sender("dmkey00004");
        var receipt = world.messageService.send(sender, SocialFixtures.DM_RECEIVER, SocialFixtures.SECRET_DM, null);
        // B2 语义：回执=受理口径（消息已落库并进入投递计划）。R-1 outcome 如实化后，
        // 回执按发送时刻的路由事实计算——本用例发送时收件人无路由令牌，投递计划即
        // OFFLINE_QUEUED（实际投递由 afterCommit 投递与离线补发承担）。
        assertThat(receipt.outcome())
                .isEqualTo(com.feige.v2.social.port.RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED);

        world.realtime.routeTo(SocialFixtures.DM_RECEIVER, SocialFixtures.OWNER_INSTANCE, 1L);
        SocialCommandContext receiver = world.ctx(SocialFixtures.DM_RECEIVER, ActorRole.STUDENT,
                SocialFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED, null, "dmkey00003");
        assertThat(world.messageService.flushUndelivered(receiver, receipt.conversationId())).isPositive();

        world.messageService.revoke(sender, receipt.messageId());
        List<com.feige.v2.social.application.DirectMessageApplicationService.MessageView> thread =
                world.messageService.thread(sender, receipt.conversationId(), null, 10).items();
        assertThat(thread).hasSize(1);
        assertThat(thread.get(0).body()).isEqualTo(com.feige.v2.social.domain.DirectMessage.REVOKED_PLACEHOLDER);
        assertThat(world.messages.only().persistedBodyForStorage())
                .as("撤回只改可见性，正文事实保留供争议核查")
                .isEqualTo(SocialFixtures.SECRET_DM);
    }

    @Test
    @DisplayName("收藏夹条目只对本人可列：他人（哪怕 PUBLIC）与不存在同答 404，公开列表仍逐条过内容策略")
    void favoriteFolderVisibility() {
        SocialCommandContext owner = world.owner("folderkey01");
        FavoriteFolder folder = world.favoriteService.create(owner, "我的清单");
        world.favoriteService.favorite(world.owner("favkey0001"), contentId, folder.folderId());

        // 他人（未认证读者）404：403 会替探针确认"这个收藏夹 ID 存在"，收藏行为本身是隐私。
        assertThatThrownBy(() -> world.favoriteService.items(world.unverifiedViewer(), folder.folderId(), null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        world.favoriteService.changeVisibility(owner, folder.folderId(), FavoriteFolder.Visibility.PUBLIC);
        // PUBLIC 也不放行他人：条目列表没有"公开分享页"这条路由，可见性开关不改变 404 语义。
        assertThatThrownBy(() -> world.favoriteService.items(world.unverifiedViewer(), folder.folderId(), null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        // 本人可列自己的夹（PRIVATE 或 PUBLIC 都一样）。
        assertThat(world.favoriteService.items(
                world.ownerViewer(), folder.folderId(), null, 20).items()).hasSize(1);

        // 不存在的收藏夹同答 404。（用合法随机 UUID：id(tail) 只接受 8 位十六进制尾巴，
        // 语义上这里要的是"格式合法但不可能存在的收藏夹"。）
        assertThatThrownBy(() -> world.favoriteService.items(world.ownerViewer(), PublicId.random(), null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("收藏别人的内容必须成功；点赞仍然成功")
    void favoriteOfForeignContentSucceeds() {
        // 回归：notifyOwner 原先先算 actionOf(FAVORITE)（那里对 FAVORITE 是抛 VALIDATION_FAILED）
        // 再判断"要不要通知"，于是"收藏别人的内容"整笔事务回滚并对外报 400。
        // 上面那条 favoriteFolderVisibility 用的是内容作者自己的身份，恰好走 ownerId==actor 的
        // 早退分支，所以这个缺陷一路绿着——这里必须用**非作者**身份收藏。
        SocialCommandContext reader = world.verifiedCommenter("favfor01");
        FavoriteFolder folder = world.favoriteService.create(reader, "别人的清单");
        ReactionApplicationService.Result result = world.favoriteService.favorite(reader, contentId,
                folder.folderId());
        assertThat(result.created()).isTrue();
        // 收藏事实真的落库了（整笔回滚过就查不到）
        assertThat(world.reactions.findByTargetAndActor(contentId, ReactionTargetType.CONTENT, reader.actorId(),
                ReactionKind.FAVORITE)).isPresent();
        // 跳过收藏通知不能顺手把该通知的动作也跳过：点赞仍要落事实
        world.reactionService.react(reader, contentId, ReactionTargetType.CONTENT, ReactionKind.LIKE, null);
        assertThat(world.reactions.findByTargetAndActor(contentId, ReactionTargetType.CONTENT, reader.actorId(),
                ReactionKind.LIKE)).isPresent();
    }

    @Test
    @DisplayName("收藏评论必须成功：契约允许 COMMENT 目标，回读不得依赖 favorite_item 子查询")
    void favoriteOfCommentSucceeds() {
        // 回归（论坛 P0-2）：content_reaction 不存收藏夹归属，jOOQ 通用回读靠 favorite_item 子查询
        // 反推 folderId，而条目表只登记 CONTENT——收藏评论的回读恒拿 null，撞"FAVORITE 必须带
        // 收藏夹"不变量，整笔事务回滚对外 400。仓储 fake 此前保留了 folderId，缺口从未被测试看见；
        // 现在 fake 如实建模存储语义（非 CONTENT 的通用回读不带收藏夹），回读必须走调用方给定的夹。
        SocialCommandContext reader = world.verifiedCommenter("favcm0001");
        FavoriteFolder folder = world.favoriteService.create(reader, "评论收集");
        PublicId commentId = world.commentService.post(world.verifiedCommenter("favcm0002"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();

        FavoriteApplicationService.FavoriteItemView created =
                world.favoriteService.favoriteItem(reader, folder.folderId(), ReactionTargetType.COMMENT, commentId);
        assertThat(created.created()).isTrue();
        assertThat(created.targetType()).isEqualTo(ReactionTargetType.COMMENT);
        assertThat(created.targetId()).isEqualTo(commentId);
        assertThat(created.folderId()).isEqualTo(folder.folderId());

        // 幂等重放（新幂等键、同一事实）：同样必须成功，created=false
        SocialCommandContext readerAgain = world.verifiedCommenter("favcm0003");
        FavoriteApplicationService.FavoriteItemView replayed =
                world.favoriteService.favoriteItem(readerAgain, folder.folderId(), ReactionTargetType.COMMENT,
                        commentId);
        assertThat(replayed.created()).isFalse();
        assertThat(replayed.favoriteItemId()).isEqualTo(created.favoriteItemId());
    }

    @Test
    @DisplayName("取消收藏→再收藏：条目回到收藏夹（论坛审查 2026-10-01 P1-N4①）")
    void refavoriteAfterUnfavoriteRestoresItem() {
        SocialCommandContext reader = world.verifiedCommenter("refav0001");
        FavoriteFolder folder = world.favoriteService.create(reader, "再收藏");
        FavoriteApplicationService.FavoriteItemView first =
                world.favoriteService.favoriteItem(reader, folder.folderId(), ReactionTargetType.CONTENT, contentId);
        assertThat(first.created()).isTrue();
        assertThat(world.reactionService.cancelById(reader, first.favoriteItemId())).isTrue();

        FavoriteApplicationService.FavoriteItemView second =
                world.favoriteService.favoriteItem(reader, folder.folderId(), ReactionTargetType.CONTENT, contentId);

        assertThat(second.created()).as("行复活走 created=true 语义（夹计数同口径回补）").isTrue();
        var page = world.favoriteService.items(
                world.newViewer(reader.actorId(), VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A),
                folder.folderId(), null, 20);
        assertThat(page.items()).as("复活的收藏必须重新出现在条目列表（此前永久消失）").hasSize(1);
        assertThat(page.items().get(0).targetId()).isEqualTo(contentId);
    }

    @Test
    @DisplayName("删夹→重建→再收藏同内容：条目静默进新夹（论坛审查 2026-10-01 P1-N4②）")
    void refavoriteIntoRebuiltFolderRegistersItem() {
        SocialCommandContext reader = world.verifiedCommenter("refold0001");
        FavoriteFolder original = world.favoriteService.create(reader, "旧夹");
        world.favoriteService.favoriteItem(reader, original.folderId(), ReactionTargetType.CONTENT, contentId);
        world.favoriteService.delete(reader, original.folderId());

        FavoriteFolder rebuilt = world.favoriteService.create(reader, "新夹");
        FavoriteApplicationService.FavoriteItemView refavorited =
                world.favoriteService.favoriteItem(reader, rebuilt.folderId(), ReactionTargetType.CONTENT, contentId);
        assertThat(refavorited.created()).as("reaction 行仍生效 = 幂等重放").isFalse();

        var page = world.favoriteService.items(
                world.newViewer(reader.actorId(), VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A),
                rebuilt.folderId(), null, 20);
        assertThat(page.items()).as("重放的收藏必须补登记条目，否则 201 谎报成功").hasSize(1);
        assertThat(page.items().get(0).targetId()).isEqualTo(contentId);
    }

    @Test
    @DisplayName("软删收藏夹不可读不可写：items 与再收藏都答 404（论坛审查 2026-10-01 P1-N4④）")
    void deletedFolderIsNeitherReadableNorWritable() {
        SocialCommandContext reader = world.verifiedCommenter("delef0001");
        FavoriteFolder folder = world.favoriteService.create(reader, "将删夹");
        world.favoriteService.favoriteItem(reader, folder.folderId(), ReactionTargetType.CONTENT, contentId);
        world.favoriteService.delete(reader, folder.folderId());

        var owner = world.newViewer(reader.actorId(), VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A);
        assertThatThrownBy(() -> world.favoriteService.items(owner, folder.folderId(), null, 20))
                .as("已删夹条目清单此前照常 200 空页")
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("收藏夹不存在");
        assertThatThrownBy(() -> world.favoriteService.favoriteItem(reader, folder.folderId(),
                        ReactionTargetType.CONTENT, contentId))
                .as("向已删夹收藏此前照常 201 且条目落库")
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("收藏夹不存在");
    }

    @Test
    @DisplayName("举报达到阈值自动折叠评论；内容侧折叠通过端口请求")
    void reportFoldingThreshold() {
        PublicId topLevel = world.commentService.post(world.verifiedCommenter("reportkey01"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        ReportApplicationService.Filing first = world.reportService.file(world.owner("rpt1key0001"), topLevel,
                ReactionTargetType.COMMENT, Report.Reason.SPAM, "广告");
        assertThat(first.foldedByThreshold()).isFalse();
        world.reportService.file(world.verifiedCommenter("rpt2key0001"), topLevel, ReactionTargetType.COMMENT,
                Report.Reason.SPAM, "广告");
        ReportApplicationService.Filing third = world.reportService.file(
                world.ctx(SocialFixtures.OTHER_SCHOOL_READER, ActorRole.STUDENT, SocialFixtures.SCHOOL_A,
                        VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_B, "rpt3key0001"),
                topLevel, ReactionTargetType.COMMENT, Report.Reason.SPAM, "广告");
        assertThat(third.foldedByThreshold()).isTrue();
        assertThat(world.comments.findById(topLevel).orElseThrow().status())
                .isEqualTo(CommentStatus.HIDDEN_BY_REPORT);
        assertThat(world.commentService.thread(world.verifiedViewer(), contentId, null, 20).items())
                .singleElement()
                .extracting(CommentApplicationService.CommentView::body)
                .isEqualTo(Comment.FOLDED_PLACEHOLDER);
    }

    @Test
    @DisplayName("重复举报不叠加：一个人刷不出折叠")
    void duplicateReportsDoNotStack() {
        PublicId topLevel = world.commentService.post(world.verifiedCommenter("dupkey0001"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        ReportApplicationService.Filing first = world.reportService.file(world.owner("duprpt00001"), topLevel,
                ReactionTargetType.COMMENT, Report.Reason.HARASSMENT, "骚扰");
        ReportApplicationService.Filing again = world.reportService.file(world.owner("duprpt00002"), topLevel,
                ReactionTargetType.COMMENT, Report.Reason.HARASSMENT, "骚扰");
        assertThat(first.duplicate()).isFalse();
        assertThat(again.duplicate()).isTrue();
        assertThat(again.distinctReporters()).isEqualTo(1L);
    }

    @Test
    @DisplayName("P1-3 回归：已删楼层 thread 只出占位——回复数归零、回复者预览剥离（三出口同口径）")
    void deletedFloorStripsReplyPreviewAndCount() {
        PublicId root = world.commentService.post(world.verifiedCommenter("p13-root01"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        world.commentService.reply(world.verifiedCommenter("p13-reply1"), contentId, root,
                SocialFixtures.SECRET_REPLY, false);
        // 作者自删整楼
        world.commentService.delete(world.verifiedCommenter("p13-del001"), root);

        var page = world.commentService.thread(world.verifiedViewer(), contentId, null, 20);
        assertThat(page.items()).singleElement().satisfies(view -> {
            assertThat(view.body()).as("占位楼照旧在 thread 列表").isEqualTo(Comment.DELETED_PLACEHOLDER);
            assertThat(view.replyCount()).as("回复数归零：与 replies 空页一致，不再构成旁路").isZero();
            assertThat(view.replyAuthors()).as("回复者预览剥离：不再泄漏'曾经有回复、回复者是谁'").isNull();
        });
        // replies 端点对 DELETED root 恒空页（既有刻意口径，保持不变）
        assertThat(world.commentService.replies(world.verifiedViewer(), root, null, 20).items()).isEmpty();
    }

    @Test
    @DisplayName("作者删除评论是软删事实，读者看到状态占位而不是原文")
    void authorDeleteKeepsFact() {
        PublicId topLevel = world.commentService.post(world.verifiedCommenter("delkey0001"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        world.commentService.delete(world.verifiedCommenter("delkey0002"), topLevel);

        Comment stored = world.comments.findById(topLevel).orElseThrow();
        assertThat(stored.status()).isEqualTo(CommentStatus.DELETED);
        assertThat(stored.persistedBodyForStorage()).isEqualTo(SocialFixtures.SECRET_COMMENT);
        assertThat(world.commentService.thread(world.verifiedViewer(), contentId, null, 20).items())
                .singleElement()
                .extracting(CommentApplicationService.CommentView::body)
                .isEqualTo(Comment.DELETED_PLACEHOLDER);

        assertThatThrownBy(() -> world.commentService.delete(world.owner("delkey0003"), topLevel))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("非作者（同校学生）删除他人 active 评论必须被拒：decideRead 恒 allowed 不再是写权限闸")
    void nonAuthorCannotDeleteOthersActiveComment() {
        // 评论作者 = VERIFIED_COMMENTER（verifiedCommenter 的 actor 恒定）。
        PublicId topLevel = world.commentService.post(world.verifiedCommenter("delother01"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        // 另一个同校学生（CONTENT_OWNER，STUDENT 角色、非管理员）试图删这条 active 评论。
        // 旧守卫拿 decideRead 当闸：本校内容恒 allowed，旁路放行删除——这是要堵的洞。
        assertThatThrownBy(() -> world.commentService.delete(world.owner("delother02"), topLevel))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        // 删除未发生：评论仍是 VISIBLE 而非 DELETED
        assertThat(world.comments.findById(topLevel).orElseThrow().status())
                .isEqualTo(CommentStatus.VISIBLE);
    }

    @Test
    @DisplayName("同校管理员可以代删他人 active 评论（治理通道的作者旁路）")
    void adminCanDeleteOthersActiveComment() {
        PublicId topLevel = world.commentService.post(world.verifiedCommenter("delbyadmin01"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        world.commentService.delete(world.admin("delbyadmin02"), topLevel);
        assertThat(world.comments.findById(topLevel).orElseThrow().status())
                .isEqualTo(CommentStatus.DELETED);
    }

    @Test
    @DisplayName("作者重复删除幂等：弱网重试/双击按成功收口，不抛状态机异常")
    void authorRepeatedDeleteIsIdempotent() {
        PublicId topLevel = world.commentService.post(world.verifiedCommenter("redeflower01"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        SocialCommandContext author = world.verifiedCommenter("redeflower01");
        world.commentService.delete(author, topLevel);
        // DELETED 是终态：第二次删除必须静默成功而不是 CONTENT_STATE_TRANSITION_DENIED
        world.commentService.delete(author, topLevel);
        assertThat(world.comments.findById(topLevel).orElseThrow().status()).isEqualTo(CommentStatus.DELETED);
        // 非作者对已删评论的删除仍然显式 403
        assertThatThrownBy(() -> world.commentService.delete(world.owner("redeflower02"), topLevel))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    // ------------------------------------------------------------------ 并发反应计数

    static final class ConcurrentHarness {

        static int run(int threads, RunnablePerThread body) throws InterruptedException {
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger failures = new AtomicInteger();
            for (int i = 0; i < threads; i++) {
                final int index = i;
                pool.submit(() -> {
                    try {
                        start.await();
                        body.run(index);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        failures.incrementAndGet();
                    } catch (RuntimeException ex) {
                        failures.incrementAndGet();
                    }
                });
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
            return failures.get();
        }
    }

    interface RunnablePerThread {
        void run(int index) throws InterruptedException;
    }
}
