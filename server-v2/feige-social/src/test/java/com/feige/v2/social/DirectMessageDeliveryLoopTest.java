package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.access.VerificationStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 投递事实闭环（IM 打磨 2026-10-24 R-2）：delivered_at 是离线补发的真源——
 * <ol>
 *   <li><b>在线送达即落库</b>：本地投递成功（DELIVERED_LOCAL）必须置 delivered_at，
 *       否则每条消息永远"未投递"，补发接线后会全量重推；</li>
 *   <li><b>重连补发</b>：离线期间的消息在重新上线（路由注册回来）后由
 *       {@code flushAllUndelivered} 跨会话一次补投并落 delivered_at；</li>
 *   <li><b>租户闸</b>：补发按当前令牌租户收口，切校令牌不补旧校会话。</li>
 * </ol>
 */
@DisplayName("私信投递闭环：送达落库 + 重连补发")
class DirectMessageDeliveryLoopTest {

    private final SocialFixtures.World world = new SocialFixtures.World();

    @Test
    @DisplayName("在线送达：DELIVERED_LOCAL 即置 delivered_at（补发真源不再恒空）")
    void localDeliveryMarksDeliveredAt() {
        world.realtime.routeTo(SocialFixtures.DM_RECEIVER, SocialFixtures.OWNER_INSTANCE, 1L);

        world.messageService.send(world.sender("dm-online-1"), SocialFixtures.DM_RECEIVER, "one", null);
        world.messageService.send(world.sender("dm-online-2"), SocialFixtures.DM_RECEIVER, "two", null);
        var first = world.realtime.pushes.getFirst().receipt();
        var second = world.realtime.pushes.getLast().receipt();
        assertThat(world.messages.byRecipient(SocialFixtures.DM_RECEIVER))
                .allMatch(message -> message.deliveredAt() == null);
        world.messageService.markDeliveredFromFanout(second);
        assertThat(world.messages.findById(first.messageId()).orElseThrow().deliveredAt()).isNull();
        assertThat(world.messages.findById(second.messageId()).orElseThrow().deliveredAt()).isNotNull();
    }

    @Test
    @DisplayName("重连补发：离线两条（两个会话）→ 上线 flushAllUndelivered 一次补投并全部落 delivered_at")
    void flushAllUndeliveredReplaysAcrossConversations() {
        // 离线：无路由 → 两条消息 OFFLINE_QUEUED，delivered_at 恒空
        world.messageService.send(world.sender("dm-off-a"), SocialFixtures.DM_RECEIVER, "离线一", null);
        world.messageService.send(world.ctx(SocialFixtures.VERIFIED_COMMENTER, ActorRole.STUDENT,
                SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A, "dm-off-b"),
                SocialFixtures.DM_RECEIVER, "离线二", null);
        assertThat(world.messages.byRecipient(SocialFixtures.DM_RECEIVER))
                .allMatch(message -> message.deliveredAt() == null);

        // 上线：路由注册回来，重连补发跨会话一次补投
        world.realtime.routeTo(SocialFixtures.DM_RECEIVER, SocialFixtures.OWNER_INSTANCE, 2L);
        int delivered = world.messageService.flushAllUndelivered(world.receiver("dm-flush-01"));

        world.realtime.pushes.stream().skip(2)
                .forEach(push -> world.messageService.markDeliveredFromFanout(push.receipt()));
        assertThat(delivered).as("两条离线消息全部补投").isEqualTo(2);
        assertThat(world.messages.byRecipient(SocialFixtures.DM_RECEIVER))
                .allMatch(message -> message.deliveredAt() != null);
        // 再次补发：真源已置位，无事可做（不重复推送）
        assertThat(world.messageService.flushAllUndelivered(world.receiver("dm-flush-02"))).isZero();
        assertThat(world.realtime.pushes).hasSize(4);
    }

    @Test
    @DisplayName("租户闸：切校令牌不补旧校会话（同 flushUndelivered 的 D-FA-020 口径）")
    void flushAllUndeliveredIsTenantScoped() {
        world.messageService.send(world.sender("dm-tenant-1"), SocialFixtures.DM_RECEIVER, "A 校消息", null);
        world.realtime.routeTo(SocialFixtures.DM_RECEIVER, SocialFixtures.OWNER_INSTANCE, 3L);

        // B 校令牌（receiver 的认证学校是 A，这里模拟持 B 校令牌的同人）→ 不得补投 A 校会话
        var schoolBCtx = world.ctx(SocialFixtures.DM_RECEIVER, ActorRole.STUDENT,
                SocialFixtures.SCHOOL_B, VerificationStatus.UNVERIFIED, null, "dm-flush-b1");
        assertThat(world.messageService.flushAllUndelivered(schoolBCtx)).isZero();
        assertThat(world.messages.byRecipient(SocialFixtures.DM_RECEIVER))
                .allMatch(message -> message.deliveredAt() == null);
    }
}
