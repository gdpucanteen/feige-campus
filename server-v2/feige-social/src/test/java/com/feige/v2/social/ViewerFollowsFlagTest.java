package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.FollowApplicationService;
import com.feige.v2.social.domain.FollowFact;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 契约 Follow.viewerFollows 的领域语义（走查 2026-11-27）。
 *
 * <p>此前契约不带查看者关注态：粉丝列表「回关/已关注」初始状态只能在前端会话内本地标记，
 * 重进页面已回关的粉丝又显示「回关」。本测试把真实口径钉进领域层：FOLLOWERS 列表逐条
 * 返回查看者是否已回关，一次集合查询批量判定（不在循环里逐个 findActive，避免 N 次查询）。
 */
@DisplayName("Follow.viewerFollows: 列表逐条给出查看者的真实关注态")
class ViewerFollowsFlagTest {

    @Test
    @DisplayName("FOLLOWERS 列表：已回关的粉丝 viewerFollows=true，未回关为 false")
    void followersListCarriesViewerFollows() {
        SocialFixtures.World world = new SocialFixtures.World();
        PublicId target = SocialFixtures.CONTENT_OWNER;
        PublicId fb = SocialFixtures.id("fb");
        PublicId pending = SocialFixtures.id("de");
        world.follows.insertIfNew(FollowFact.follow(PublicId.random(), fb, target,
                SocialFixtures.SCHOOL_A, world.time.now(), "PROFILE"));
        world.follows.insertIfNew(FollowFact.follow(PublicId.random(), pending, target,
                SocialFixtures.SCHOOL_A, world.time.now(), "PROFILE"));
        world.follows.insertIfNew(FollowFact.follow(PublicId.random(), target, fb,
                SocialFixtures.SCHOOL_A, world.time.now(), "PROFILE"));

        var page = world.followService.entries(targetViewer(target), target, true, null, 20);

        var byUser = new java.util.HashMap<String, Boolean>();
        for (FollowApplicationService.FollowEntry e : page.items()) {
            byUser.put(e.userId().value(), e.viewerFollows());
        }
        assertThat(byUser.get(fb.value())).as("已回关的粉丝 viewerFollows").isTrue();
        assertThat(byUser.get(pending.value())).as("未回关的粉丝 viewerFollows").isFalse();
    }

    @Test
    @DisplayName("FOLLOWING 列表（本人视角）：每一条都是我关注的人，viewerFollows 恒 true")
    void followingListIsAllTrue() {
        SocialFixtures.World world = new SocialFixtures.World();
        PublicId target = SocialFixtures.CONTENT_OWNER;
        world.follows.insertIfNew(FollowFact.follow(PublicId.random(), target,
                SocialFixtures.VERIFIED_COMMENTER, SocialFixtures.SCHOOL_A, world.time.now(), "PROFILE"));

        var page = world.followService.entries(targetViewer(target), target, false, null, 20);

        assertThat(page.items()).isNotEmpty();
        assertThat(page.items()).allSatisfy(e -> assertThat(e.viewerFollows()).isTrue());
    }

    private static ViewerAccess targetViewer(PublicId target) {
        return new ViewerAccess(target, ActorRole.STUDENT, SocialFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A, 1L);
    }
}