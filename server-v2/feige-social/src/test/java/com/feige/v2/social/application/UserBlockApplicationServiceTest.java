package com.feige.v2.social.application;

import java.util.Set;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.SocialFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 用户拉黑用例（V55，DM 作用域 v1）：双向静默——任一方向拉黑即双向禁发，
 * 文案区分是谁拉的；解除后 DM 恢复；自拉黑 400；重复拉黑幂等返回既有关系。
 */
@DisplayName("用户拉黑（DM 双向静默）")
class UserBlockApplicationServiceTest {

    private static SocialCommandContext ctx(PublicId actorId, String key) {
        return SocialFixtures.World.ctx(actorId, ActorRole.STUDENT, SocialFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A, key);
    }

    @Test
    @DisplayName("拉黑后双向 DM 禁发：拉黑方发送提示'你已拉黑对方'，被拉黑方提示'对方已将你拉黑'")
    void blockSilencesDmInBothDirections() {
        SocialFixtures.World world = new SocialFixtures.World();
        PublicId alice = PublicId.random();
        PublicId bob = PublicId.random();
        // DM 参与者解析要查账号别名：随机 ID 先注册（拉黑守卫在 open 之前，但解除后的正向发送要走完 open）
        world.actors.register(alice, "alice", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        world.actors.register(bob, "bob", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        world.userBlockService.block(ctx(alice, "blk-alice-01"), bob);

        // 拉黑方发送：被拒且文案区分方向
        assertThatThrownBy(() -> world.messageService.send(ctx(alice, "dm-alice-01"), bob, "在吗", null))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("你已拉黑对方");
        // 被拉黑方发送：同样被拒
        assertThatThrownBy(() -> world.messageService.send(ctx(bob, "dm-bob-0001"), alice, "回我", null))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("对方已将你拉黑");

        // 解除后 DM 恢复
        world.userBlockService.unblock(ctx(alice, "unblk-alice-1"), bob);
        var receipt = world.messageService.send(ctx(alice, "dm-alice-02"), bob, "解除了，在吗", null);
        assertThat(receipt.messageId()).isNotNull();
    }

    @Test
    @DisplayName("重复拉黑幂等返回既有关系；自拉黑 400；listMine 只出自己的拉黑清单")
    void blockIsIdempotentAndSelfBlockRejected() {
        SocialFixtures.World world = new SocialFixtures.World();
        PublicId alice = PublicId.random();
        PublicId bob = PublicId.random();
        // DM 参与者解析要查账号别名：随机 ID 先注册（拉黑守卫在 open 之前，但解除后的正向发送要走完 open）
        world.actors.register(alice, "alice", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        world.actors.register(bob, "bob", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        var first = world.userBlockService.block(ctx(alice, "blk-key-01"), bob);
        var second = world.userBlockService.block(ctx(alice, "blk-key-02"), bob);
        assertThat(second.id()).isEqualTo(first.id());

        assertThatThrownBy(() -> world.userBlockService.block(ctx(alice, "blk-self-01"), alice))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("不能拉黑自己");

        var mine = world.userBlockService.listMine(
                new com.feige.v2.contracts.access.ViewerAccess(alice, ActorRole.STUDENT,
                        SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A, 1L),
                SocialFixtures.SCHOOL_A, null, 20);
        assertThat(mine.items()).hasSize(1);
        assertThat(mine.items().get(0).blockedId()).isEqualTo(bob);
        // 双向查询口径：blockedBetween 两个方向都判真
        assertThat(world.userBlockService.blockedBetween(SocialFixtures.SCHOOL_A, alice, bob)).isTrue();
        assertThat(world.userBlockService.blockedBetween(SocialFixtures.SCHOOL_A, bob, alice)).isTrue();
        // 解除：行被删（delete 返回 true），再删幂等 false
        assertThat(world.userBlockService.unblock(ctx(alice, "unblk-key-1"), bob)).isTrue();
        assertThat(world.userBlockService.unblock(ctx(alice, "unblk-key-2"), bob)).isFalse();
        assertThat(world.userBlockService.blockedBetween(SocialFixtures.SCHOOL_A, alice, bob)).isFalse();
    }

    @Test
    @DisplayName("拉黑不存在的目标 → 404（论坛审查 2026-10-12 P3-1：此前任意 UUID 都建关系行并 201）")
    void blockNonExistentTargetIsNotFound() {
        SocialFixtures.World world = new SocialFixtures.World();
        PublicId alice = PublicId.random();
        world.actors.register(alice, "alice", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);

        assertThatThrownBy(() -> world.userBlockService.block(ctx(alice, "blk-ghost-01"), PublicId.random()))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND);
    }
}
