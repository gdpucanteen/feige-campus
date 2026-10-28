package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.DirectMessageApplicationService.DmConversationView;
import com.feige.v2.social.application.DirectMessageApplicationService.ReadStateView;
import com.feige.v2.social.domain.ConversationListScope;

/**
 * V125 会话置顶 / 免打扰 / 已读回执详情的领域行为验收。
 *
 * <p>只覆盖三档新语义：
 * <ol>
 *   <li>pin/unpin 按参与者维度写偏好，列表视图带 pinned 标记；</li>
 *   <li>mute/unmute 按参与者维度写偏好，免打扰会话新消息不进未读总览红点；</li>
 *   <li>readState 聚合"我发的消息对方读了多少、读到哪条了"。</li>
 * </ol>
 * 既有 IM 行为（消息收发/红点/会话列表）由既有 145 个测试守住，这里不重复。
 */
class DirectMessagePrefTest {

    private SocialFixtures.World worldWithPair() {
        SocialFixtures.World world = new SocialFixtures.World();
        PublicId receiver = SocialFixtures.DM_RECEIVER;
        world.actors.register(receiver, "收信人", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        return world;
    }

    @Test
    void pinAndUnpinArePerParticipant() {
        SocialFixtures.World world = worldWithPair();
        PublicId receiver = SocialFixtures.DM_RECEIVER;
        world.messageService.send(world.sender("v125-pin-send-001"), receiver, "hi", null);
        PublicId conversationId = world.conversations.firstConversationIdOf(SocialFixtures.DM_SENDER)
                .orElseThrow();

        DmConversationView pinned = world.messageService.pinConversation(world.sender("v125-pin-act-001"),
                conversationId);
        assertThat(pinned.pinned()).isTrue();

        DmConversationView receiverView = world.messageService.conversationViews(world.receiver("v125-pin-list-1"),
                ConversationListScope.INBOX, null, 20, null).items().get(0);
        assertThat(receiverView.pinned()).isFalse();

        DmConversationView unpinned = world.messageService.unpinConversation(world.sender("v125-pin-act-002"),
                conversationId);
        assertThat(unpinned.pinned()).isFalse();
    }

    @Test
    void muteKeepsConversationVisibleButDropsFromUnreadSummary() {
        SocialFixtures.World world = worldWithPair();
        PublicId receiver = SocialFixtures.DM_RECEIVER;
        world.messageService.send(world.sender("v125-mute-send-001"), receiver, "hi", null);
        PublicId conversationId = world.conversations.firstConversationIdOf(SocialFixtures.DM_SENDER)
                .orElseThrow();

        DmConversationView muted = world.messageService.muteConversation(world.receiver("v125-mute-act-001"),
                conversationId);
        assertThat(muted.muted()).isTrue();

        world.messageService.send(world.sender("v125-mute-send-002"), receiver, "second", null);
        // 两条消息接收方都没读（hi + second），会话行内未读仍是 2
        assertThat(world.messages.unreadCount(conversationId, receiver, null)).isEqualTo(2L);
        DmConversationView receiverView = world.messageService.conversationViews(world.receiver("v125-mute-list-1"),
                ConversationListScope.INBOX, null, 20, null).items().get(0);
        assertThat(receiverView.muted()).isTrue();
        // 免打扰会话不进未读总览红点
        assertThat(world.messageService.unreadSummary(world.receiver("v125-mute-sum-1")).totalUnread()).isZero();

        world.messageService.unmuteConversation(world.receiver("v125-mute-act-002"), conversationId);
        assertThat(world.messageService.unreadSummary(world.receiver("v125-mute-sum-2")).totalUnread())
                .isEqualTo(2L);
    }

    @Test
    void readStateAggregatesPeerReadOfMyMessages() {
        SocialFixtures.World world = worldWithPair();
        PublicId receiver = SocialFixtures.DM_RECEIVER;
        world.messageService.send(world.sender("v125-read-send-001"), receiver, "first", null);
        world.messageService.send(world.sender("v125-read-send-002"), receiver, "second", null);
        PublicId conversationId = world.conversations.firstConversationIdOf(SocialFixtures.DM_SENDER)
                .orElseThrow();

        ReadStateView before = world.messageService.readState(world.sender("v125-read-act-001"), conversationId);
        assertThat(before.readMessageCount()).isZero();
        assertThat(before.unreadByPeer()).isEqualTo(2L);
        assertThat(before.peerReadAt()).isNull();

        world.messageService.markRead(world.receiver("v125-read-act-002"), conversationId);

        ReadStateView after = world.messageService.readState(world.sender("v125-read-act-003"), conversationId);
        assertThat(after.readMessageCount()).isEqualTo(2L);
        assertThat(after.unreadByPeer()).isZero();
        assertThat(after.peerReadAt()).isNotNull();
    }
}
