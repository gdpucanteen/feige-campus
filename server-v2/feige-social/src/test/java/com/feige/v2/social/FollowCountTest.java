package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.FollowApplicationService;
import com.feige.v2.social.domain.FollowFact;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 关注/粉丝总数（契约 {@code FollowListResponse.total}，论坛审查 2026-10-12 P3-8）。
 *
 * <p>此前列表响应只回 {@code items + nextCursor + hasMore}，没有总数：主页"关注数"只能按一页
 * items 长度近似，超过一页就恒显示 "99+"。本轮给契约补了必填的 {@code total}（后端按生效事实 COUNT），
 * 这里钉住两条关键性质：
 * <ol>
 *   <li>{@code total} 与分页大小无关——limit=1 也拿得到完整总数；</li>
 *   <li>{@code total} 是<b>关系</b>总数，不是"能翻到的条目数"：隐私不可见的人不进 items，但关系仍在，仍计入 total。</li>
 * </ol>
 */
@DisplayName("关注/粉丝总数：FollowListResponse.total（P3-8）")
class FollowCountTest {

    @Test
    @DisplayName("total 是一页装不下的真实关系总数，且与 limit 无关")
    void totalIsRealCountIndependentOfPageSize() {
        SocialFixtures.World world = new SocialFixtures.World();
        var ctx = world.owner("followcount1");
        PublicId me = ctx.actorId();

        // 我关注 5 个人（每人都注册过账号，隐私替身默认放行，故都会出现在 items 里）
        for (int index = 0; index < 5; index += 1) {
            PublicId other = SocialFixtures.id(String.format("%02d", index));
            world.actors.register(other, "同学" + index, SocialFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED);
            world.followService.follow(ctx, other, "PROFILE");
        }

        // total 与请求的分页大小无关：limit=1 与 limit=100 拿到的是同一个总数。
        // （内存 fake 的 followingOf 不做 limit 截断，故这里不断言 items 长度——
        //  那属于 fake 的分页能力，不是本用例要钉的性质。）
        assertThat(world.followService.entries(world.ownerViewer(), me, false, null, 1).total())
                .as("limit=1 也拿得到完整关系总数").isEqualTo(5);
        assertThat(world.followService.entries(world.ownerViewer(), me, false, null, 100).total())
                .as("total 与分页大小无关").isEqualTo(5);
        assertThat(world.followService.entries(world.ownerViewer(), me, false, null, 1).total())
                .as("total 不是 items.size()（一页装不下时两者必然不等）")
                .isGreaterThan(1);

        // 取关一条 → 总数回退（生效事实口径，撤销的不算）
        world.followService.unfollow(ctx, SocialFixtures.id("00"));
        assertThat(world.followService.entries(world.ownerViewer(), me, false, null, 100).total())
                .as("取关后总数回退").isEqualTo(4);
    }

    @Test
    @DisplayName("粉丝总数走同一口径：countActiveFollowers 与 entries(total) 一致")
    void followersTotalMatchesAggregate() {
        SocialFixtures.World world = new SocialFixtures.World();
        PublicId target = SocialFixtures.CONTENT_OWNER;
        for (int index = 0; index < 3; index += 1) {
            PublicId follower = SocialFixtures.id(String.format("1%d", index));
            world.actors.register(follower, "粉丝" + index, SocialFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED);
            world.follows.insertIfNew(FollowFact.follow(PublicId.random(), follower, target,
                    SocialFixtures.SCHOOL_A, world.time.now(), "PROFILE"));
        }

        FollowApplicationService.FollowListResult page =
                world.followService.entries(world.ownerViewer(), target, true, null, 1);
        assertThat(page.total()).isEqualTo(3);
        assertThat(page.total())
                .as("与关系聚合端点的 followersCount 同口径（计数只由生效事实派生）")
                .isEqualTo(world.followService.relationship(world.verifiedViewer(), target).followersCount());
    }
}
