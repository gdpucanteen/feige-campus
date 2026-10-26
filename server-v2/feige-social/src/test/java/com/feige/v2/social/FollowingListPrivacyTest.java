package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.FollowFact;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 隐私开关 {@code showFollowingList} 的执行点（P1-32）。
 *
 * <p>开关此前只写库、无读取方：关闭"公开我的关注列表"后，任何人仍能通过
 * {@code /api/v2/follows?userId=...} 拿到目标用户的完整关注/粉丝集合。
 */
@DisplayName("关注列表公开开关：关闭后他人被拒、本人与管理员不受影响（P1-32）")
class FollowingListPrivacyTest {

    @Test
    @DisplayName("关闭后他人 403，本人与管理员仍可读")
    void closedListDeniesOthersButNotSelfOrAdmin() {
        SocialFixtures.World world = new SocialFixtures.World();
        PublicId target = SocialFixtures.CONTENT_OWNER;
        world.follows.insertIfNew(FollowFact.follow(PublicId.random(), target,
                SocialFixtures.VERIFIED_COMMENTER, SocialFixtures.SCHOOL_A, world.time.now(), "PROFILE"));

        assertThat(world.followService.entries(world.verifiedViewer(), target, false, null, 20).total())
                .as("默认公开时他人可读").isEqualTo(1);

        world.profilePrivacy.followingListVisible(target, SocialFixtures.SCHOOL_A, false);

        assertThatThrownBy(() -> world.followService.entries(world.verifiedViewer(), target, false, null, 20))
                .as("关闭公开后他人读取必须被拒")
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));

        assertThat(world.followService.entries(world.ownerViewer(), target, false, null, 20).total())
                .as("本人读自己的列表不受影响").isEqualTo(1);

        ViewerAccess adminViewer = new ViewerAccess(SocialFixtures.id("ad"), ActorRole.SCHOOL_ADMIN,
                SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A, 1L);
        assertThat(world.followService.entries(adminViewer, target, false, null, 20).total())
                .as("管理端读取不受影响").isEqualTo(1);
    }
}
