package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ActionDecision;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.access.SchoolActionDenied;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentApplicationService.Moderation;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentListItem;
import com.feige.v2.content.application.ContentOperationResult;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.LostAndFoundInfo;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 内容状态机、草稿、失物招领、幂等与并发写的领域规则。 */
@DisplayName("内容生命周期与状态机")
class ContentLifecycleTest {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = BusinessAction.class, names = {
            "FORUM_POST_NORMAL", "FORUM_POST_HELP", "FORUM_POST_ANONYMOUS", "FORUM_POST_ATTACHMENT",
            "FORUM_POST_SCHEDULE", "FORUM_POST_POLL", "FORUM_POST_PARTY", "FORUM_POST_REPOST"})
    void eachConfiguredPostActionStopsItsOwnPublication(BusinessAction restricted) {
        var world = new ContentFixtures.World();
        world.service.setActionDecisions(request -> {
            boolean deny = request.action() == restricted && restricted.wiring == BusinessAction.Wiring.CONFIGURABLE;
            return new ActionDecision(request.action().key, deny ? ActionDecision.Outcome.DENIED
                    : ActionDecision.Outcome.CONTINUE, request.action().verified, 3);
        });
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        var visibility = ContentVisibilitySnapshot.Visibility.PUBLIC;
        var type = switch (restricted) {
            case FORUM_POST_NORMAL -> ContentType.POST;
            case FORUM_POST_POLL -> ContentType.POLL;
            case FORUM_POST_PARTY -> ContentType.PARTY;
            default -> ContentType.QUESTION;
        };
        var photo = new com.feige.v2.content.domain.MediaRef(new com.feige.v2.content.domain.MediaRef.PublicMediaId(
                PublicId.random().value()), com.feige.v2.content.domain.MediaRef.Kind.IMAGE, 96, null);
        Instant future = world.time.now().plusSeconds(3600);
        var command = new ContentCommands.Publish(type, BOARD, "题目", List.of(), "正文",
                type == ContentType.QUESTION ? List.of(photo) : List.of(), visibility,
                type == ContentType.QUESTION, null, type == ContentType.QUESTION ? future : null,
                type == ContentType.POLL ? List.of("选项甲", "选项乙") : List.of(), null,
                type == ContentType.PARTY ? new com.feige.v2.content.domain.PartyFacts(future, null, "操场", 4) : null);
        assertThatThrownBy(() -> {
            if (restricted == BusinessAction.FORUM_POST_REPOST) {
                world.service.repost(writer().context(), new ContentCommands.Repost(PublicId.random(), "转发",
                        BOARD, List.of(), List.of(), visibility, false));
            } else {
                world.service.publish(writer().context(), command);
            }
        }).isInstanceOf(SchoolActionDenied.class);
        assertThat(world.events.eventTypes()).isEmpty();
    }

    private static final PublicId AUTHOR = PublicId.parse(ContentFixtures.AUTHOR_ID);
    private static final PublicId BOARD = PublicId.parse(ContentFixtures.BOARD_ID);
    private static final ViewerAccess STRANGER = ContentFixtures.viewer(
            PublicId.parse("01991306-7c39-7000-8000-0000000000c9"), ActorRole.STUDENT,
            ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

    private static ContentFixtures.CommandFixture writer() {
        return new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "lifecyclekey01");
    }

    @Test
    @DisplayName("关注流：空关注结果返回正常空页，并校验租户与调用者身份")
    void followingFeedValidatesContextAndReturnsEmptyPage() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        ViewerAccess viewer = ContentFixtures.viewer(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        assertThat(world.service.followingFeed(viewer, ContentFixtures.SCHOOL_A, AUTHOR, null, 20).items())
                .isEmpty();
        assertThatThrownBy(() -> world.service.followingFeed(viewer, ContentFixtures.SCHOOL_A,
                PublicId.random(), null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThatThrownBy(() -> world.service.followingFeed(viewer, ContentFixtures.SCHOOL_B, AUTHOR, null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("关注流只收被关注作者的内容：未关注作者不进、取关后即出、本校流不受影响")
    void followingFeedOnlyContainsFollowedAuthors() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId followedAuthor = PublicId.parse("01991306-7c39-7000-8000-0000000000b1");
        PublicId strangerAuthor = PublicId.parse("01991306-7c39-7000-8000-0000000000b2");
        PublicId reader = PublicId.parse("01991306-7c39-7000-8000-0000000000b3");
        world.authors.register(AUTHOR, "被关注作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        world.authors.register(followedAuthor, "另一作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        world.authors.register(strangerAuthor, "陌生作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        ViewerAccess viewer = ContentFixtures.viewer(reader, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        PublicId followedContent = world.service.publish(fixtureFor(AUTHOR, "followkey01").context(),
                postOf("被关注作者")).contentId();
        PublicId strangerContent = world.service.publish(fixtureFor(strangerAuthor, "followkey02").context(),
                postOf("陌生作者")).contentId();
        world.approve(followedContent);
        world.approve(strangerContent);

        // 读者只关注 AUTHOR：关注流只有他的内容，陌生作者不进（推荐不得伪装成关注）
        world.contents.follow(ContentFixtures.SCHOOL_A, reader, AUTHOR);
        assertThat(idsOf(world.service.followingFeed(viewer, ContentFixtures.SCHOOL_A, reader, null, 20)))
                .as("关注流只收被关注作者的内容").containsExactly(followedContent);

        // 本校流两者都在：证明关注流确实收窄了候选，而不是把全量流改了个名
        assertThat(idsOf(world.service.feed(viewer, ContentFixtures.SCHOOL_A, null, 20)))
                .as("本校信息流不受关注关系影响").contains(followedContent, strangerContent);

        // 取关后即出： revoked 关注不再产生候选
        world.contents.unfollow(ContentFixtures.SCHOOL_A, reader, AUTHOR);
        assertThat(idsOf(world.service.followingFeed(viewer, ContentFixtures.SCHOOL_A, reader, null, 20)))
                .as("取关后原关注作者的内容从关注流消失").isEmpty();

        // 未关注任何作者时的空页（原用例的上下文校验仍在其后）
        assertThat(idsOf(world.service.followingFeed(viewer, ContentFixtures.SCHOOL_A, reader, null, 20))).isEmpty();
    }

    private static ContentFixtures.CommandFixture fixtureFor(PublicId actorId, String key) {
        return new ContentFixtures.CommandFixture(actorId, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, key);
    }

    private static ContentCommands.Publish postOf(String body) {
        return new ContentCommands.Publish(ContentType.POST, BOARD, null, List.of(), body, List.of(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null);
    }

    private static List<PublicId> idsOf(com.feige.v2.kernel.pagination.CursorPage<ContentListItem> page) {
        return page.items().stream().map(ContentListItem::contentId).toList();
    }

    private static com.feige.v2.content.domain.MediaRef image(PublicId mediaId) {
        return new com.feige.v2.content.domain.MediaRef(
                new com.feige.v2.content.domain.MediaRef.PublicMediaId(mediaId.value()),
                com.feige.v2.content.domain.MediaRef.Kind.IMAGE, 1L, null);
    }

    private static PublicId publishWithImages(ContentFixtures.World world,
                                              com.feige.v2.content.domain.MediaRef... images) {
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        return world.service.publish(writer().context(), new ContentCommands.Publish(
                ContentType.POST, BOARD, null, List.of(), ContentFixtures.SECRET_BODY, List.of(images),
                ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null)).contentId();
    }

    @Test
    @DisplayName("草稿对任何非作者出口都不可见，但作者自己可继续编辑")
    void draftNeverLeaks() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        PublicId draftId = world.service.publish(writer().context(), new ContentCommands.Publish(
                ContentType.DRAFT, BOARD, null, List.of(), "", List.of(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null)).contentId();
        assertThat(world.contents.findById(draftId).orElseThrow().status()).isEqualTo(ContentStatus.DRAFT);

        assertThat(world.outlets.detail(STRANGER, draftId).body().allowed()).isFalse();
        assertThat(world.outlets.detail(STRANGER, draftId).body().denial())
                .isEqualTo(ErrorCode.CONTENT_VISIBILITY_DENIED);
        assertThat(world.outlets.notificationBody(STRANGER, draftId).text())
                .isEqualTo(AccessDecision.MASKED_EXCERPT);
        assertThat(world.service.feed(STRANGER, ContentFixtures.SCHOOL_A, null, 20).items()).isEmpty();
        assertThat(world.search.docs).isEmpty();

        ContentOperationResult submitted = world.service.submitForReview(writer().context(), draftId);
        assertThat(submitted.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
    }

    @Test
    @DisplayName("审核未过不可发布：绕过状态机的直跳被领域层拒绝")
    void unreviewedContentCannotBePublished() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        PublicId contentId = world.service.publish(writer().context(), new ContentCommands.Publish(
                ContentType.POST, BOARD, null, List.of(), ContentFixtures.SECRET_BODY, List.of(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null)).contentId();
        Content content = world.contents.findById(contentId).orElseThrow();

        assertThat(content.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThatThrownBy(() -> content.publish(world.time))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONTENT_REVIEW_REQUIRED);
    }

    @Test
    @DisplayName("P1-1 回归：HIDDEN 件作者编辑清审核结论，RESTORE 落回 UNDER_REVIEW 重审")
    void editWhileHiddenClearsReviewSoRestoreReentersReview() {
        // 回归（论坛审查 P1-1）：authorEditable 含 HIDDEN，作者对被下架帖改写正文时，
        // editContent 的重审分支只覆盖 PUBLISHED/UNDER_REVIEW——review(APPROVED) 与
        // machineDecision 原样保留，管理员 RESTORE 命中 unhide 的"有 APPROVED 即直发"
        // 捷径，改写后的新正文未经任何重审直接公开。
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId approvedId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        Content approved = world.contents.findById(approvedId).orElseThrow();

        approved.hide(world.time);
        approved.editContent("改写后的新正文", null, null, null, world.time);

        assertThat(approved.status()).as("编辑不改状态：下架件保持 HIDDEN").isEqualTo(ContentStatus.HIDDEN);
        assertThat(approved.review()).as("旧正文对应的过审结论必须清空").isNull();
        assertThat(approved.machineDecision()).as("旧机审结论对应旧正文，一并清空").isNull();
        assertThat(approved.publishAt()).as("定时发布持有同时清空").isNull();

        approved.unhide(world.time);
        assertThat(approved.status())
                .as("结论已清：恢复只能落回 UNDER_REVIEW 重走机审/人工双闸")
                .isEqualTo(ContentStatus.UNDER_REVIEW);
    }

    @Test
    @DisplayName("UNHIDE 不绕审核：未过审内容恢复回审核队列，过审内容恢复直接公开")
    void unhideWithoutApprovalReentersReview() {
        // 回归（论坛 P1-8）：unhide 原先无条件下 PUBLISHED——UNDER_REVIEW 的内容被 HIDE 后
        // 任意一次 RESTORE 都能跳过机审/人审进入公开分发与搜索索引。
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId pendingId = world.publishUnderReview(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        Content pending = world.contents.findById(pendingId).orElseThrow();
        pending.hide(world.time);
        pending.unhide(world.time);
        assertThat(pending.status())
                .as("没有通过结论的待审内容：恢复只能回 UNDER_REVIEW 重新走审核")
                .isEqualTo(ContentStatus.UNDER_REVIEW);

        PublicId approvedId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        Content approved = world.contents.findById(approvedId).orElseThrow();
        approved.hide(world.time);
        approved.unhide(world.time);
        assertThat(approved.status())
                .as("已有通过结论的内容：恢复照旧公开")
                .isEqualTo(ContentStatus.PUBLISHED);
    }

    @Test
    @DisplayName("非法状态迁移与已删终态一律拒绝")
    void illegalTransitionsDenied() {        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        Content content = world.contents.findById(contentId).orElseThrow();

        content.archive(world.time);
        assertThatThrownBy(() -> content.unhide(world.time))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONTENT_STATE_TRANSITION_DENIED);
        content.softDelete(world.time, AUTHOR);
        assertThatThrownBy(() -> content.publish(world.time))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("DELETED");
    }

    @Test
    @DisplayName("删除是软删事实：行还在、索引撤掉、详情按 410 拒绝")
    void deleteIsSoftFact() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        assertThat(world.search.docs).containsKey(contentId.value());

        world.service.delete(writer().context(), contentId);

        Content deleted = world.contents.findById(contentId).orElseThrow();
        assertThat(deleted.status()).isEqualTo(ContentStatus.DELETED);
        assertThat(deleted.deletedBy()).isEqualTo(AUTHOR);
        assertThat(deleted.deletedAt()).isEqualTo(Instant.parse("2026-09-18T10:00:00Z"));
        assertThat(world.search.docs).doesNotContainKey(contentId.value());
        assertThat(world.outlets.detail(STRANGER, contentId).body().denial()).isEqualTo(ErrorCode.CONTENT_DELETED);
        assertThat(world.outlets.detail(STRANGER, contentId).body().text())
                .isEqualTo(AccessDecision.MASKED_EXCERPT);
        assertThat(world.events.eventTypes()).contains(EventKind.SEARCH_INDEX_DELETE.eventType());
    }

    @Test
    @DisplayName("PMX-P1-13 删帖级联退休：把被删内容 ID 与它的每张配图交给媒体侧判定")
    void deleteCascadesMediaRetirement() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        PublicId contentId = publishWithImages(world, image(first), image(second));
        world.media.retiredByContent.clear();

        world.service.delete(writer().context(), contentId);

        // 带上 contentId 是判据的一部分：媒体侧要把它自己的那条引用行从"还有人用"里排除，
        // 否则最后一张图永远退不掉。顺序就是排版顺序。
        assertThat(world.media.retiredByContent.get(contentId.value()))
                .containsExactly(first.value(), second.value());
    }

    @Test
    @DisplayName("PMX-P1-13 编辑换图不触发退休：用户马上还要用这张图")
    void editSwappingMediaDoesNotRetire() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId kept = PublicId.random();
        PublicId contentId = publishWithImages(world, image(kept));
        world.media.retiredByContent.clear();

        world.service.edit(writer().context(), contentId,
                new ContentCommands.Edit("编辑后的正文", List.of(image(PublicId.random())), null, null));

        assertThat(world.media.retiredByContent).isEmpty();
    }

    @Test
    @DisplayName("PMX-P1-13 媒体退休失败不把已成立的删除带回：图留在原位，删帖仍是事实")
    void mediaRetirementFailureKeepsTheDeletion() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = publishWithImages(world, image(PublicId.random()));
        world.media.retireFailures = true;

        world.service.delete(writer().context(), contentId);

        assertThat(world.contents.findById(contentId).orElseThrow().status()).isEqualTo(ContentStatus.DELETED);
        assertThat(world.search.docs).doesNotContainKey(contentId.value());
    }

    @Test
    @DisplayName("折叠与置顶只改分发权重，不改变可读性")
    void pinAndCollapseKeepStatus() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        ContentFixtures.CommandFixture moderator = new ContentFixtures.CommandFixture(
                PublicId.parse(ContentFixtures.ADMIN_ID), ActorRole.MODERATOR, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "moderatekey01");

        world.service.moderate(moderator.context(), contentId, Moderation.COLLAPSE,
                "重复内容降权");
        Content collapsed = world.contents.findById(contentId).orElseThrow();
        assertThat(collapsed.collapsed()).isTrue();
        assertThat(collapsed.status()).isEqualTo(ContentStatus.PUBLISHED);
        assertThat(world.outlets.detail(STRANGER, contentId).body().text()).isEqualTo(ContentFixtures.SECRET_BODY);

        assertThatThrownBy(() -> world.service.moderate(moderator.context(), contentId,
                Moderation.HIDE, " "))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("失物招领必须带物品事实，并可标记归还")
    void lostAndFoundFacts() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        assertThatThrownBy(() -> world.service.publish(writer().context(), new ContentCommands.Publish(
                ContentType.LOST_AND_FOUND, BOARD, null, List.of(), "丢了一张校园卡", List.of(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        LostAndFoundInfo info = new LostAndFoundInfo(LostAndFoundInfo.Orientation.LOST, "证件", "校园卡一张",
                BOARD, Instant.parse("2026-09-17T09:00:00Z"), false, null, null);
        PublicId contentId = world.service.publish(writer().context(), new ContentCommands.Publish(
                ContentType.LOST_AND_FOUND, BOARD, null, List.of(), "丢了一张校园卡", List.of(),
                ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY, false, info, null)).contentId();
        world.approve(contentId);
        world.service.markLostAndFoundResolved(writer().context(), contentId);
        assertThat(world.contents.findById(contentId).orElseThrow().lostAndFoundInfo().resolved()).isTrue();
        assertThat(world.outlets.detail(STRANGER, contentId).lostAndFound().resolved()).isTrue();
        assertThatThrownBy(() -> world.service.markLostAndFoundResolved(writer().context(), contentId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("编辑产生新版本并触发重索引，需审核的类型回到审核中")
    void editBumpsRevisionAndReindexes() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        world.events.published.clear();

        ContentOperationResult edited = world.service.edit(writer().context(), contentId,
                new ContentCommands.Edit("编辑后的正文", null, null, null));
        assertThat(edited.revision()).isEqualTo(2L);
        assertThat(edited.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(world.events.eventTypes()).contains(EventKind.SEARCH_INDEX_DELETE.eventType(),
                EventKind.CONTENT_STATE_CHANGED.eventType());
        assertThat(world.outlets.detail(STRANGER, contentId).body().allowed()).isFalse();

        world.approve(contentId);
        assertThat(world.outlets.detail(STRANGER, contentId).body().text()).isEqualTo("编辑后的正文");
        assertThat(world.search.docs.get(contentId.value()).excerpt()).isEqualTo("编辑后的正文");
    }

    @Test
    void editRejectsStaleClientRevisionBeforeWriting() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        long currentRevision = world.contents.findById(contentId).orElseThrow().revision();
        world.service.edit(writer().context(), contentId,
                new ContentCommands.Edit("newer body", null, null, null), currentRevision);
        world.events.published.clear();

        ContentFixtures.CommandFixture staleWriter = new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "stale-edit-01");

        assertThatThrownBy(() -> world.service.edit(staleWriter.context(), contentId,
                new ContentCommands.Edit("stale write", null, null, null), currentRevision))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(world.contents.findById(contentId).orElseThrow().revision()).isEqualTo(currentRevision + 1);
        assertThat(world.contents.findById(contentId).orElseThrow().persistedBodyForStorage()).isEqualTo("newer body");
        assertThat(world.events.published).isEmpty();
    }

    @Test
    @DisplayName("同一幂等键重复提交只落一条内容，第二次是重放")
    void idempotentPublishReplays() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        ContentOperationResult first = world.service.publish(writer().context(), new ContentCommands.Publish(
                ContentType.POST, BOARD, null, List.of(), ContentFixtures.SECRET_BODY, List.of(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null));
        ContentOperationResult second = world.service.publish(writer().context(), new ContentCommands.Publish(
                ContentType.POST, BOARD, null, List.of(), ContentFixtures.SECRET_BODY, List.of(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null));

        assertThat(second.replay()).isTrue();
        assertThat(second.contentId()).isEqualTo(first.contentId());
        assertThat(world.contents.list(ContentListQuery.feed(ContentFixtures.SCHOOL_A, null, 20)).items()).hasSize(1);
    }

    @Test
    @DisplayName("P2-8 回归：版主删除他人内容的幂等重放成功（不再误判键复用）")
    void governanceDeleteReplaysForModerator() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        ContentFixtures.CommandFixture moderator = new ContentFixtures.CommandFixture(
                PublicId.parse(ContentFixtures.ADMIN_ID), ActorRole.MODERATOR, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "govdelkey01");
        ContentOperationResult first = world.service.delete(moderator.context(), contentId);
        assertThat(first.status()).isEqualTo(ContentStatus.DELETED);

        ContentOperationResult second = world.service.delete(moderator.context(), contentId);
        assertThat(second.replay()).as("治理删除重放：作用域已含操作者，重放语义与作者自删一致").isTrue();
        assertThat(second.contentId()).isEqualTo(contentId);
        assertThat(world.contents.findById(contentId).orElseThrow().status()).isEqualTo(ContentStatus.DELETED);
    }

    @Test
    @DisplayName("并发写以 lockVersion CAS 兜底，落后的一方收到冲突")
    void optimisticLockConflict() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        Content stale = world.contents.findById(contentId).orElseThrow();

        world.service.edit(writer().context(), contentId, new ContentCommands.Edit("新正文", null, null, null));
        assertThatThrownBy(() -> world.contents.update(stale, stale.lockVersion()))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    @Test
    @DisplayName("跨租户写入被安全租户挡下，不依赖客户端提交的 schoolId")
    void crossTenantWriteDenied() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        ContentFixtures.CommandFixture outsider = new ContentFixtures.CommandFixture(
                PublicId.parse("01991306-7c39-7000-8000-0000000000ca"), ActorRole.SCHOOL_ADMIN,
                ContentFixtures.SCHOOL_B, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_B, "outsiderkey1");

        assertThatThrownBy(() -> world.service.edit(outsider.context(), contentId,
                new ContentCommands.Edit("篡改", null, null, null)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("跨租户治理被挡下：他租户管理员/学生不能删除、版务、审核本校内容")
    void crossTenantGovernanceDenied() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        // 他租户管理员：有治理资格但租户不符，须回 TENANT_MISMATCH 便于客户端区分
        ContentFixtures.CommandFixture otherAdmin = new ContentFixtures.CommandFixture(
                PublicId.parse("01991306-7c39-7000-8000-0000000000cb"), ActorRole.SCHOOL_ADMIN,
                ContentFixtures.SCHOOL_B, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_B, "otheradminkey1");
        // 他租户普通学生：连治理资格都没有
        ContentFixtures.CommandFixture otherStudent = new ContentFixtures.CommandFixture(
                PublicId.parse("01991306-7c39-7000-8000-0000000000cc"), ActorRole.STUDENT,
                ContentFixtures.SCHOOL_B, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_B, "otherstudkey1");

        assertThatThrownBy(() -> world.service.delete(otherAdmin.context(), contentId))
                .as("他租户管理员删除 → 拒绝").isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.TENANT_MISMATCH);
        assertThatThrownBy(() -> world.service.moderate(otherAdmin.context(), contentId,
                Moderation.HIDE, "跨租户越权"))
                .as("他租户管理员版务 → 拒绝").isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.TENANT_MISMATCH);
        assertThatThrownBy(() -> world.service.review(otherAdmin.context(), contentId,
                new ContentCommands.Review(PublicId.parse(ContentFixtures.ADMIN_ID), "越权通过", true,
                        com.feige.v2.content.domain.ReviewRecord.EvidenceType.ADMIN_CONFIRMED)))
                .as("他租户管理员审核 → 拒绝").isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.TENANT_MISMATCH);

        assertThatThrownBy(() -> world.service.delete(otherStudent.context(), contentId))
                .as("他租户学生删除 → 拒绝").isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThatThrownBy(() -> world.service.moderate(otherStudent.context(), contentId,
                Moderation.HIDE, "跨租户越权"))
                .as("他租户学生版务 → 拒绝").isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);

        // 内容必须原封不动：状态仍为已发布，未被隐藏
        Content unchanged = world.contents.findById(contentId).orElseThrow();
        assertThat(unchanged.status()).isEqualTo(ContentStatus.PUBLISHED);
    }

    @Test
    @DisplayName("停用账号不能发布内容")
    void disabledAuthorCannotPublish() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        world.authors.disable(AUTHOR);

        assertThatThrownBy(() -> world.service.publish(writer().context(), new ContentCommands.Publish(
                ContentType.POST, BOARD, null, List.of(), ContentFixtures.SECRET_BODY, List.of(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCOUNT_DISABLED);
    }

    @Test
    @DisplayName("审核结论发 content.reviewed：载荷结论/原因/修订齐全，且不携带作者 ID")
    void reviewEmitsDecisionEventWithoutAuthorIdentity() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishUnderReview(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        world.events.published.clear();

        world.approve(contentId);

        com.feige.v2.contracts.event.DomainEventEnvelope<?> event = world.events.published.stream()
                .filter(item -> EventKind.CONTENT_REVIEWED.eventType().equals(item.eventType()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("审核通过未发 content.reviewed 事件"));
        assertThat(event.aggregateId()).isEqualTo(contentId.value());
        assertThat(event.payload()).isInstanceOf(
                com.feige.v2.content.application.ContentApplicationService.ReviewDecisionPayload.class);
        var payload = (com.feige.v2.content.application.ContentApplicationService.ReviewDecisionPayload) event.payload();
        assertThat(payload.approved()).isTrue();
        assertThat(payload.reason()).isEqualTo("机审通过转人工确认");
        assertThat(payload.reviewerId()).isEqualTo(ContentFixtures.ADMIN_ID);
        assertThat(payload.contentId()).isEqualTo(contentId.value());
        assertThat(payload.revision()).isPositive();
        // 匿名/实名的真实作者都不能进事件总线：消费端按 contentId 回查收件人
        assertThat(event.payload().toString()).doesNotContain(AUTHOR.value());
    }

    @Test
    @DisplayName("审核通知开关：notifyAuthor=false 只落审核流水，不发 content.reviewed")
    void reviewWithNotifyAuthorFalseSuppressesEvent() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishUnderReview(AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        world.events.published.clear();

        ContentFixtures.CommandFixture reviewer = new ContentFixtures.CommandFixture(
                PublicId.parse(ContentFixtures.ADMIN_ID), ActorRole.SCHOOL_ADMIN,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "reviewkey01");
        world.service.review(reviewer.context(), contentId, new ContentCommands.Review(
                PublicId.parse(ContentFixtures.ADMIN_ID), "仅记录不通知", true,
                com.feige.v2.content.domain.ReviewRecord.EvidenceType.ADMIN_CONFIRMED, false));

        assertThat(world.events.eventTypes()).doesNotContain(EventKind.CONTENT_REVIEWED.eventType());
    }
}
