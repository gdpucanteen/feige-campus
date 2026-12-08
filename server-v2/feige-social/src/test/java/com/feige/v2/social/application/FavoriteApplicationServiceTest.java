package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.SocialFixtures;
import com.feige.v2.social.domain.FavoriteFolder;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.social.domain.Reaction;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 收藏夹应用服务专项验收（论坛审查 2026-10-12 第四节「补充」登记：此前无 Favorite 应用服务专项测试）。
 *
 * <p>收藏夹是"指向内容的指针集合"，不是内容副本——所以本类盯的是两条：
 * <ul>
 *   <li><b>归属</b>：他人（哪怕 PUBLIC）与不存在的夹同答 404；改名/改可见性/删除/加条目一律
 *       {@code requireOwner}。收藏行为本身是隐私，夹 ID 的存在性一样是。</li>
 *   <li><b>条目按当前读者重新判定</b>：内容被删/被策略挡住后条目<b>不占位</b>（返回条数可少于 limit），
 *       否则公开夹就成了绕过认证闸门的目录页。</li>
 * </ul>
 */
@DisplayName("收藏夹用例：归属、幂等、数量上限与条目可见性")
class FavoriteApplicationServiceTest {

    private SocialFixtures.World world;
    private PublicId contentId;

    @BeforeEach
    void setUp() {
        world = new SocialFixtures.World();
        contentId = SocialFixtures.id("c0");
        world.gatedContent(contentId, SocialFixtures.CONTENT_OWNER, SchoolAccessPolicyMode.OFF);
        world.contentSummaries.seed(contentId, SocialFixtures.SECRET_BODY);
    }

    @Test
    @DisplayName("只能列本人的收藏夹：他人的夹与不存在的夹同答 404，不泄露存在性")
    void itemsOfSomeoneElsesFolderAreNotFound() {
        PublicId folderId = world.favoriteService.create(world.verifiedCommenter("favor0001"), "我的夹").folderId();

        assertThatThrownBy(() -> world.favoriteService.items(world.ownerViewer(), folderId, null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThatThrownBy(() -> world.favoriteService.items(world.ownerViewer(), PublicId.random(), null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .as("他人的夹与不存在的夹必须同答 404")
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("改名/改可见性/删除都走 requireOwner：非所有者一律 ACCESS_DENIED")
    void folderMutationsRequireOwner() {
        PublicId folderId = world.favoriteService.create(world.verifiedCommenter("favor0002"), "我的夹").folderId();
        SocialCommandContext intruder = world.owner("favor0003");

        assertThatThrownBy(() -> world.favoriteService.rename(intruder, folderId, "抢过来的"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThatThrownBy(() -> world.favoriteService.changeVisibility(intruder, folderId,
                FavoriteFolder.Visibility.PUBLIC))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThatThrownBy(() -> world.favoriteService.delete(intruder, folderId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        // 归属未被改动：夹还在本人名下
        assertThat(world.folders.ownedBy(SocialFixtures.VERIFIED_COMMENTER, SocialFixtures.SCHOOL_A))
                .extracting(FavoriteFolder::folderId).containsExactly(folderId);
    }

    @Test
    @DisplayName("收藏幂等：同键重放返回 created=false 且夹内计数不翻倍")
    void favoriteItemIsIdempotent() {
        SocialCommandContext ctx = world.verifiedCommenter("favor0004");
        PublicId folderId = world.favoriteService.create(ctx, "默认夹").folderId();

        FavoriteApplicationService.FavoriteItemView created = world.favoriteService.favoriteItem(ctx, folderId,
                ReactionTargetType.CONTENT, contentId);
        FavoriteApplicationService.FavoriteItemView replay = world.favoriteService.favoriteItem(ctx, folderId,
                ReactionTargetType.CONTENT, contentId);

        assertThat(created.created()).isTrue();
        assertThat(replay.created()).as("同键重放不新增收藏事实").isFalse();
        assertThat(replay.favoriteItemId()).as("重放回同一事实 ID，客户端可安全重试").isEqualTo(created.favoriteItemId());
        assertThat(world.folders.findById(folderId).orElseThrow().itemCount())
                .as("计数是 favorite_item 的派生值，重放不翻倍").isEqualTo(1);
    }

    @Test
    @DisplayName("USER 目标不支持收藏：显式拒绝，不静默映射成 CONTENT")
    void userTargetIsExplicitlyUnsupported() {
        SocialCommandContext ctx = world.verifiedCommenter("favor0005");
        PublicId folderId = world.favoriteService.create(ctx, "默认夹").folderId();

        assertThatThrownBy(() -> world.favoriteService.favoriteItem(ctx, folderId, ReactionTargetType.USER,
                SocialFixtures.CONTENT_OWNER))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .as("静默映射到 CONTENT 会让'取消收藏'误删他人事实，必须显式拒绝")
                .isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
    }

    @Test
    @DisplayName("收藏夹数量上限：超过上限抛 QUOTA_EXCEEDED")
    void folderCountIsQuotaBounded() {
        SocialCommandContext ctx = world.verifiedCommenter("favor0006");
        int cap = world.settings.maxFoldersPerUser();
        for (int index = 0; index < cap; index++) {
            world.favoriteService.create(ctx, "夹" + index);
        }

        assertThatThrownBy(() -> world.favoriteService.create(ctx, "超出的那个"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED);
        assertThat(world.folders.ownedBy(SocialFixtures.VERIFIED_COMMENTER, SocialFixtures.SCHOOL_A))
                .hasSize(cap);
    }

    @Test
    @DisplayName("同名重放：重复创建返回既有夹，绝不建出第二个（F0 基线 P0 双夹风险）")
    void creatingFolderWithSameNameReplaysExistingOne() {
        SocialCommandContext ctx = world.verifiedCommenter("favor0010");
        FavoriteFolder first = world.favoriteService.create(ctx, "默认夹");

        FavoriteFolder replay = world.favoriteService.create(ctx, "默认夹");

        assertThat(replay.folderId()).as("重放回同一夹，客户端超时重试是安全的").isEqualTo(first.folderId());
        assertThat(world.folders.ownedBy(SocialFixtures.VERIFIED_COMMENTER, SocialFixtures.SCHOOL_A))
                .as("同名只允许一个夹：重试/双击不制造双夹").hasSize(1);
    }

    @Test
    @DisplayName("同名重放优先于配额：夹已满时重试既有名字仍返回该夹，新名字才 QUOTA_EXCEEDED")
    void replayWinsOverQuotaButNewNamesStillBounded() {
        SocialCommandContext ctx = world.verifiedCommenter("favor0011");
        int cap = world.settings.maxFoldersPerUser();
        for (int index = 0; index < cap; index++) {
            world.favoriteService.create(ctx, "夹" + index);
        }

        FavoriteFolder replayed = world.favoriteService.create(ctx, "夹0");

        assertThat(replayed.name()).isEqualTo("夹0");
        assertThat(world.folders.ownedBy(SocialFixtures.VERIFIED_COMMENTER, SocialFixtures.SCHOOL_A))
                .as("重放不新增行，夹数保持在上限量").hasSize(cap);
        assertThatThrownBy(() -> world.favoriteService.create(ctx, "超出的那个"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED);
    }

    @Test
    @DisplayName("同名判定按 trim 口径（与聚合 requireName 一致）：' 默认夹 ' 与 '默认夹' 是同一个夹")
    void sameNameAfterTrimIsTheSameFolder() {
        SocialCommandContext ctx = world.verifiedCommenter("favor0012");
        FavoriteFolder first = world.favoriteService.create(ctx, " 默认夹 ");

        FavoriteFolder second = world.favoriteService.create(ctx, "默认夹");

        assertThat(second.folderId()).isEqualTo(first.folderId());
        assertThat(world.folders.ownedBy(SocialFixtures.VERIFIED_COMMENTER, SocialFixtures.SCHOOL_A)).hasSize(1);
    }

    @Test
    @DisplayName("同名判重只在本人的夹内：他人同名夹是两个独立的夹")
    void sameNameAcrossUsersAreDistinctFolders() {
        SocialCommandContext mine = world.verifiedCommenter("favor0013");
        SocialCommandContext theirs = world.owner("favor0014");

        FavoriteFolder myFolder = world.favoriteService.create(mine, "共享名");
        FavoriteFolder theirFolder = world.favoriteService.create(theirs, "共享名");

        assertThat(theirFolder.folderId()).isNotEqualTo(myFolder.folderId());
        assertThat(theirFolder.ownerId()).isNotEqualTo(myFolder.ownerId());
    }

    @Test
    @DisplayName("改名到已存在的同名夹：409 明确拒绝，不静默造出两个同名夹")
    void renamingToAnExistingNameIsConflict() {
        SocialCommandContext ctx = world.verifiedCommenter("favor0020");
        PublicId first = world.favoriteService.create(ctx, "第一个夹").folderId();
        PublicId second = world.favoriteService.create(ctx, "第二个夹").folderId();

        assertThatThrownBy(() -> world.favoriteService.rename(ctx, second, "第一个夹"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .as("rename 是显式动作不是重试：没有可重放的动作，明确拒绝而不是静默改名")
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(world.folders.findById(second).orElseThrow().name())
                .as("被拒后名字保持原样").isEqualTo("第二个夹");
        assertThat(world.folders.ownedBy(SocialFixtures.VERIFIED_COMMENTER, SocialFixtures.SCHOOL_A))
                .extracting(FavoriteFolder::name)
                .as("绝不出现两个同名夹").containsExactlyInAnyOrder("第一个夹", "第二个夹");
    }

    @Test
    @DisplayName("改成自己的原名不是冲突（自指排除），trim 口径与创建一致")
    void renamingToItsOwnCurrentNameIsAllowed() {
        SocialCommandContext ctx = world.verifiedCommenter("favor0021");
        PublicId folderId = world.favoriteService.create(ctx, " 我的夹 ").folderId();
        world.favoriteService.create(ctx, "别人的夹");

        FavoriteFolder renamed = world.favoriteService.rename(ctx, folderId, "我的夹");

        assertThat(renamed.name()).isEqualTo("我的夹");
        assertThatThrownBy(() -> world.favoriteService.rename(ctx, folderId, "别人的夹"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("条目按当前读者重新判定：内容被删后条目不占位")
    void itemsSkipTargetsTheViewerCanNoLongerRead() {
        SocialCommandContext ctx = world.verifiedCommenter("favor0007");
        PublicId folderId = world.favoriteService.create(ctx, "默认夹").folderId();
        world.favoriteService.favoriteItem(ctx, folderId, ReactionTargetType.CONTENT, contentId);

        assertThat(world.favoriteService.items(world.verifiedViewer(), folderId, null, 20).items()).hasSize(1);

        world.contentAccess.markDeleted(contentId);

        CursorPage<FavoriteApplicationService.FavoriteItemView> afterDelete = world.favoriteService.items(
                world.verifiedViewer(), folderId, null, 20);
        assertThat(afterDelete.items()).as("已删内容的条目不占位（返回条数可以少于 limit）").isEmpty();
    }

    @Test
    @DisplayName("历史收藏夹不得回显历史匿名评论或挂在匿名根下的旧回复")
    void itemsHideLegacyAnonymousCommentThreads() {
        var ctx = world.verifiedCommenter("legacy-favorites");
        PublicId folderId = world.favoriteService.create(ctx, "旧收藏").folderId();
        var anonymousRoot = Comment.post(PublicId.random(), contentId, SocialFixtures.SCHOOL_A,
                SocialFixtures.CONTENT_OWNER, true, PublicId.random(), VerificationStatus.VERIFIED,
                "历史匿名评论", java.time.Instant.EPOCH, java.util.List.of(), "秋天的木", "fox");
        var legacyReply = Comment.reply(anonymousRoot, PublicId.random(), SocialFixtures.VERIFIED_COMMENTER,
                false, null, VerificationStatus.VERIFIED, "旧回复", java.time.Instant.EPOCH);
        world.comments.insert(anonymousRoot);
        world.comments.insert(legacyReply);
        world.reactions.insertIfNew(Reaction.apply(PublicId.random(), anonymousRoot.id(), ReactionTargetType.COMMENT,
                ctx.tenant(), SocialFixtures.SCHOOL_A, ctx.actorId(), ReactionKind.FAVORITE, folderId,
                "legacy-anon-favorite-root", world.time.now()));
        world.reactions.insertIfNew(Reaction.apply(PublicId.random(), legacyReply.id(), ReactionTargetType.COMMENT,
                ctx.tenant(), SocialFixtures.SCHOOL_A, ctx.actorId(), ReactionKind.FAVORITE, folderId,
                "legacy-anon-favorite-reply", world.time.now()));

        assertThat(world.favoriteService.items(world.verifiedViewer(), folderId, null, 20).items()).isEmpty();
    }

    @Test
    @DisplayName("未登录（匿名）不能查收藏夹列表与条目")
    void anonymousViewerIsRejected() {
        PublicId folderId = world.favoriteService.create(world.verifiedCommenter("favor0008"), "默认夹").folderId();
        ViewerAccess anonymous = ViewerAccess.anonymous(SocialFixtures.SCHOOL_A, 1L);

        assertThatThrownBy(() -> world.favoriteService.foldersOf(anonymous))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TENANT_CONTEXT_MISSING);
        assertThatThrownBy(() -> world.favoriteService.items(anonymous, folderId, null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TENANT_CONTEXT_MISSING);
    }

    @Test
    @DisplayName("同一内容只能在一个夹：收藏到第二个夹走移动语义（旧夹条目清掉）")
    void favoritingIntoAnotherFolderMovesTheItem() {
        SocialCommandContext ctx = world.verifiedCommenter("favor0009");
        PublicId first = world.favoriteService.create(ctx, "第一个夹").folderId();
        PublicId second = world.favoriteService.create(ctx, "第二个夹").folderId();

        world.favoriteService.favoriteItem(ctx, first, ReactionTargetType.CONTENT, contentId);
        assertThat(world.folders.findById(first).orElseThrow().itemCount()).isEqualTo(1);

        world.favoriteService.favoriteItem(ctx, second, ReactionTargetType.CONTENT, contentId);

        assertThat(world.folders.findById(second).orElseThrow().itemCount())
                .as("新夹里有这条（移动语义，不是静默失败）").isEqualTo(1);
        assertThat(world.folders.findById(first).orElseThrow().itemCount())
                .as("旧夹里的同目标条目被清掉——两夹计数同时正确").isZero();
    }
}
