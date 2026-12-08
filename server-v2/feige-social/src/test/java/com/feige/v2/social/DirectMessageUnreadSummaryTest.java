package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.contracts.access.ActionDecision;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 跨会话未读总览（IM 打磨 2026-10-24 R-3，契约 {@code GET /api/v2/dm/unread-summary}）：
 * tabBar 红点 = totalUnread + pendingRequests 任一非零。谓词三闸：
 * <ol>
 *   <li><b>隐藏请求不计</b>：接收方隐藏的请求会话不打扰（隐藏即静默，Threads 同口径）；</li>
 *   <li><b>限制对端不计</b>（V68）：被我限制的人发的消息不进任何提醒面；</li>
 *   <li><b>pendingRequests</b>：等待我处理的请求（请求态、我是接收方、未隐藏）单独计数，
 *       与 totalUnread 分开——红点亮不亮取并集，请求 Tab 角标只看它。</li>
 * </ol>
 */
@DisplayName("私信未读总览：隐藏请求/限制对端不打扰，待处理请求单独计数")
class DirectMessageUnreadSummaryTest {

    private final SocialFixtures.World world = new SocialFixtures.World();

    @Test
    @DisplayName("常规未读计入 totalUnread；读完即出数")
    void normalUnreadCountedUntilRead() {
        world.messageService.send(world.sender("dm-sum-1"), SocialFixtures.DM_RECEIVER, "没读的", null);
        var receiver = world.receiver("dm-sum-r1");

        var summary = world.messageService.unreadSummary(receiver);
        assertThat(summary.totalUnread()).isEqualTo(1);

        world.messageService.markRead(receiver,
                world.conversations.firstConversationIdOf(SocialFixtures.DM_RECEIVER).orElseThrow());
        assertThat(world.messageService.unreadSummary(world.receiver("dm-sum-r3")).totalUnread()).isZero();
    }

    @Test
    @DisplayName("请求态消息计入 totalUnread 且 pendingRequests=1；接收方隐藏请求后两者都清零")
    void hiddenRequestIsSilent() {
        world.messageService.send(world.sender("dm-sum-req"), SocialFixtures.DM_RECEIVER, "请求第一条", null);
        var receiver = world.receiver("dm-sum-r4");
        var conversationId = world.conversations.firstConversationIdOf(SocialFixtures.DM_RECEIVER).orElseThrow();

        var before = world.messageService.unreadSummary(receiver);
        assertThat(before.totalUnread()).as("请求态下对方的未读消息计入总数").isEqualTo(1);
        assertThat(before.pendingRequests()).as("等待我处理的请求 = 1").isEqualTo(1);

        // 接收方隐藏请求（V65）：红点与请求角标全部静默
        world.messageService.hideRequest(receiver, conversationId);
        var after = world.messageService.unreadSummary(receiver);
        assertThat(after.totalUnread()).isZero();
        assertThat(after.pendingRequests()).isZero();
    }

    @Test
    @DisplayName("我限制的对端（V68）：消息照落库但不出现在任何提醒面")
    void restrictedPeerIsSilent() {
        world.messageService.send(world.sender("dm-sum-restrict"), SocialFixtures.DM_RECEIVER, "被限制者的消息", null);
        var receiver = world.receiver("dm-sum-r5");
        world.restrictService.restrict(receiver, SocialFixtures.DM_SENDER);

        var summary = world.messageService.unreadSummary(receiver);
        assertThat(summary.totalUnread()).as("被限制对端的消息不进红点").isZero();
    }

    @Test
    @DisplayName("撤销商品聊天历史读权后，总未读和待处理请求不再包含该商品会话")
    void revokedListingHistoryDoesNotLeakIntoSummary() {
        var sender = world.sender("dm-sum-listing-sender");
        var receiver = world.receiver("dm-sum-listing-receiver");
        var links = new java.util.HashMap<PublicId, PublicId>();
        world.messageService.setListingLinks(new com.feige.v2.social.port.ConversationListingLinkPort() {
            public boolean hasMultipleOrdersForConversation(long school, PublicId conversation) { return false; }
                public boolean bind(long school, PublicId conversation, PublicId id) {
                return links.put(conversation, id) == null;
            }
            public java.util.Map<PublicId, PublicId> listingIds(long school, java.util.List<PublicId> ids) {
                return java.util.Map.copyOf(links);
            }
        });
        world.messageService.send(sender, receiver.actorId(), "论坛私信", null);
        var listing = world.messageService.openListingView(sender, receiver.actorId(), PublicId.random());
        world.messageService.sendIn(world.sender("dm-sum-listing-message"), listing.conversationId(),
                "商品咨询", null);
        var before = world.messageService.unreadSummary(receiver);
        assertThat(before.totalUnread()).isEqualTo(2);
        assertThat(before.pendingRequests()).isEqualTo(2);

        world.messageService.setActionDecisions(request -> new ActionDecision(request.action().key,
                request.action() == BusinessAction.SECONDHAND_DM_HISTORY
                        && listing.conversationId().equals(request.objectId())
                        ? ActionDecision.Outcome.DENIED : ActionDecision.Outcome.CONTINUE,
                request.action().verified, 7));
        var summary = world.messageService.unreadSummary(receiver);
        assertThat(summary.totalUnread()).isEqualTo(1);
        assertThat(summary.unreadConversations()).isEqualTo(1);
        assertThat(summary.pendingRequests()).isEqualTo(1);
    }

    @Test
    @DisplayName("同一对用户的两件商品独立判权；被撤权且静音的会话只扣一次")
    void mutedDeniedListingDoesNotReduceOtherConversation() {
        var sender = world.sender("dm-sum-pair-sender");
        var receiver = world.receiver("dm-sum-pair-receiver");
        var links = new java.util.HashMap<PublicId, PublicId>();
        world.messageService.setListingLinks(new com.feige.v2.social.port.ConversationListingLinkPort() {
            public boolean hasMultipleOrdersForConversation(long school, PublicId conversation) { return false; }
                public boolean bind(long school, PublicId conversation, PublicId id) {
                return links.put(conversation, id) == null;
            }
            public java.util.Map<PublicId, PublicId> listingIds(long school, java.util.List<PublicId> ids) {
                return java.util.Map.copyOf(links);
            }
        });
        var blocked = world.messageService.openListingView(sender, receiver.actorId(), PublicId.random());
        var allowed = world.messageService.openListingView(sender, receiver.actorId(), PublicId.random());
        world.messageService.sendIn(world.sender("dm-sum-pair-blocked"), blocked.conversationId(), "被撤权商品", null);
        world.messageService.sendIn(world.sender("dm-sum-pair-allowed"), allowed.conversationId(), "仍可读商品", null);
        world.messageService.muteConversation(receiver, blocked.conversationId());
        world.messageService.setActionDecisions(request -> new ActionDecision(request.action().key,
                request.action() == BusinessAction.SECONDHAND_DM_HISTORY
                        && blocked.conversationId().equals(request.objectId())
                        ? ActionDecision.Outcome.DENIED : ActionDecision.Outcome.CONTINUE,
                request.action().verified, 7));

        var summary = world.messageService.unreadSummary(receiver);
        assertThat(summary.totalUnread()).isEqualTo(1);
        assertThat(summary.unreadConversations()).isEqualTo(1);
        assertThat(summary.pendingRequests()).isEqualTo(1);
    }
}
