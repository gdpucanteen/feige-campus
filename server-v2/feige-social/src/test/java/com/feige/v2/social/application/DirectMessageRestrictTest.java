/**
 * 用户限制静默闸用例（V68，Threads restrict 同型的 DM 作用域 v1）：
 * 被限制方的消息——不进收件箱（落请求视角）、不自动接受请求态、不产生推送通知；
 * 发送不被拒绝（对方全程无感知）；解除后按会话自身状态恢复。
 */
package com.feige.v2.social.application;

import com.feige.v2.social.SocialFixtures;
import com.feige.v2.social.domain.ConversationListScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DirectMessageRestrictTest {

    private SocialFixtures.World world;

    @BeforeEach
    void wire() {
        world = new SocialFixtures.World();
    }

    @Test
    @DisplayName("限制后：对方消息发送不被拒（静默），但不进我的收件箱、落请求视角、无通知、不自动接受")
    void restrictedSenderIsSilentlyFiltered() {
        var sender = world.sender("dm-restrict-send");
        var receiver = world.receiver("dm-restrict-recv");

        // 首条消息（陌生人）：会话进请求态（对方未关注发起方），照常产生通知
        world.messageService.send(sender, SocialFixtures.DM_RECEIVER, "你好", null);
        assertThat(world.messageService.conversationViews(receiver, ConversationListScope.REQUESTS, null, 20, null)
                .items()).hasSize(1);
        assertThat(world.notifications.size()).as("限制前的首条消息照常通知").isEqualTo(1);

        // 接收方限制发送方
        world.restrictService.restrict(receiver, SocialFixtures.DM_SENDER);

        // 被限制方继续发消息：发送成功（对方无感知），不自动接受、不产生新通知
        world.messageService.send(world.sender("dm-restrict-second"), SocialFixtures.DM_RECEIVER, "第二条", null);
        assertThat(world.notifications.size()).as("限制后的消息不再通知").isEqualTo(1);

        // 收件箱看不到；请求视角能看到
        assertThat(world.messageService.conversationViews(receiver, ConversationListScope.INBOX, null, 20, null).items())
                .isEmpty();
        assertThat(world.messageService.conversationViews(receiver, ConversationListScope.REQUESTS, null, 20, null)
                .items()).hasSize(1);

        // 会话仍处请求态（未被"回复即接受"吞掉）
        var view = world.messageService.conversationViews(receiver, ConversationListScope.REQUESTS, null, 20, null)
                .items().get(0);
        assertThat(view.pendingRequest()).isTrue();
    }

    @Test
    @DisplayName("解除限制：会话按自身状态恢复（陌生人请求回请求视角；限制视角过滤消失）")
    void unrestrictRestoresVisibility() {
        var sender = world.sender("dm-unrestrict-send");
        var receiver = world.receiver("dm-unrestrict-recv");

        world.messageService.send(sender, SocialFixtures.DM_RECEIVER, "你好", null);
        world.restrictService.restrict(receiver, SocialFixtures.DM_SENDER);
        assertThat(world.messageService.conversationViews(receiver, ConversationListScope.INBOX, null, 20, null).items())
                .isEmpty();

        // 解除：会话自身的请求态仍在（陌生人请求），回到 REQUESTS 视角
        assertThat(world.restrictService.unrestrict(receiver, SocialFixtures.DM_SENDER)).isTrue();
        assertThat(world.messageService.conversationViews(receiver, ConversationListScope.REQUESTS, null, 20, null)
                .items()).hasSize(1);
    }
}
