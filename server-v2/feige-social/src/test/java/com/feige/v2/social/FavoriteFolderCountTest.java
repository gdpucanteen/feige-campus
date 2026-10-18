package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 收藏夹计数由条目派生：收藏 +1，取消收藏回退（论坛审查 2026-10-12 P2-3 更正后的口径）。
 *
 * <p><b>更正说明</b>：本用例初版基于一个不成立的前提——认为夹内计数是冗余存在
 * {@code favorite_folder.item_count} 列上的另一份真相，需要"取消收藏时手动回扣"。
 * 事实是 {@code favorite_folder} <b>没有 item_count 列</b>（V1 建表即如此），jOOQ 仓储读的是
 * {@code favorite_item} 的实时 COUNT；取消收藏时 {@code revoke} 连带清条目行，计数自动回退。
 * 那条"修复"实测是空操作（{@code update} 只写 name/visibility/version），副作用是每次取消
 * 收藏多一条 UPDATE 并推进乐观锁版本，与并发改名撞车会给假的 409，故已回退。
 *
 * <p>本用例现在的价值是钉住真不变式：<b>计数 = 夹内条目的实时 COUNT</b>，且撤销
 * <b>不</b>产生针对收藏夹的冗余写（版本不推进）。内存 fake 也据此改成派生口径，与 DB 对齐。
 */
@DisplayName("收藏夹计数：由条目派生，收藏 +1 / 取消收藏回退（P2-3 更正）")
class FavoriteFolderCountTest {

    @Test
    @DisplayName("收藏进夹后计数为 1；取消收藏后回退为 0，且不产生冗余写（乐观锁版本不推进）")
    void folderCountIsDerivedFromItems() {
        SocialFixtures.World world = new SocialFixtures.World();
        world.gatedContent(SocialFixtures.GATED_CONTENT, SocialFixtures.CONTENT_OWNER,
                SchoolAccessPolicyMode.VERIFIED_ONLY);
        var ctx = world.owner("favcount0001");

        var folder = world.favoriteService.create(ctx, "默认收藏");
        world.favoriteService.favoriteItem(ctx, folder.folderId(), ReactionTargetType.CONTENT,
                SocialFixtures.GATED_CONTENT);
        assertThat(world.folders.findById(folder.folderId()).orElseThrow().itemCount())
                .as("收藏成功后夹内计数 = 条目数").isEqualTo(1);

        long versionBeforeCancel = world.folders.findById(folder.folderId()).orElseThrow().lockVersion();
        boolean removed = world.reactionService.cancel(ctx, SocialFixtures.GATED_CONTENT,
                ReactionTargetType.CONTENT, ReactionKind.FAVORITE);
        assertThat(removed).as("取消收藏应生效").isTrue();

        var after = world.folders.findById(folder.folderId()).orElseThrow();
        assertThat(after.itemCount())
                .as("取消收藏后计数回退：条目行已随事实撤销清除，计数是派生值").isZero();
        assertThat(after.lockVersion())
                .as("撤销不得对收藏夹产生冗余写：版本不推进（否则与并发改名撞 409）")
                .isEqualTo(versionBeforeCancel);
    }

    @Test
    @DisplayName("收藏进夹也不产生冗余写：乐观锁版本不推进（与取消侧同口径）")
    void favoritingDoesNotBumpFolderVersion() {
        SocialFixtures.World world = new SocialFixtures.World();
        world.gatedContent(SocialFixtures.GATED_CONTENT, SocialFixtures.CONTENT_OWNER,
                SchoolAccessPolicyMode.VERIFIED_ONLY);
        var ctx = world.owner("favver00001");

        var folder = world.favoriteService.create(ctx, "默认收藏");
        long versionBefore = world.folders.findById(folder.folderId()).orElseThrow().lockVersion();

        world.favoriteService.favoriteItem(ctx, folder.folderId(), ReactionTargetType.CONTENT,
                SocialFixtures.GATED_CONTENT);

        var after = world.folders.findById(folder.folderId()).orElseThrow();
        assertThat(after.itemCount()).as("收藏成功后夹内计数 = 条目数").isEqualTo(1);
        assertThat(after.lockVersion())
                .as("收藏不得对收藏夹产生冗余写：版本不推进——否则同一夹上的并发收藏"
                        + "（或并发改名）会撞乐观锁并回滚掉一次已经成功的收藏")
                .isEqualTo(versionBefore);
    }
}
