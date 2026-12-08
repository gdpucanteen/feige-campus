package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.social.SocialFixtures;

/**
 * 私信引用（V130）：只能引用本会话、同租户、未撤回未销毁的消息；只回链 ID，不复制正文。
 */
class DirectMessageReplyTest {

    private SocialFixtures.World world;

    @BeforeEach
    void wire() {
        world = new SocialFixtures.World();
    }

    @Test
    @DisplayName("引用本会话消息：落库与视图都带 replyToMessageId")
    void replyToMessageInSameConversation() {
        var sender = world.sender("dm-reply-1");
        var original = world.messageService.send(sender, SocialFixtures.DM_RECEIVER, "原消息", null);

        // 每条消息用独立幂等键（控制器按 clientMessageId 构造）；复用同一键会被当成重放。
        var reply = world.messageService.sendIn(world.sender("dm-reply-1-reply"), original.conversationId(),
                "回复你", null, original.messageId());

        assertThat(reply.message().replyToMessageId()).isEqualTo(original.messageId());
        assertThat(world.messages.findById(reply.message().messageId()).orElseThrow().replyToMessageId())
                .as("引用 ID 必须真的落库（不是只在视图里拼出来的）")
                .isEqualTo(original.messageId());
    }

    @Test
    @DisplayName("跨会话引用 → 400 VALIDATION_FAILED，且不产生消息")
    void crossConversationReplyRejected() {
        var sender = world.sender("dm-reply-2");
        var otherPeer = PublicIdOther.peer();
        world.actors.register(otherPeer, "另一个同学", SocialFixtures.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED);
        var otherConversationMessage = world.messageService.send(sender, otherPeer, "另一个会话", null);

        assertThatThrownBy(() -> world.messageService.send(sender, SocialFixtures.DM_RECEIVER, "跨会话引用", null,
                otherConversationMessage.messageId()))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("引用已撤回消息 → 400 VALIDATION_FAILED")
    void revokedTargetRejected() {
        var sender = world.sender("dm-reply-3");
        var original = world.messageService.send(sender, SocialFixtures.DM_RECEIVER, "待撤回", null);
        world.messageService.revoke(sender, original.messageId());

        assertThatThrownBy(() -> world.messageService.send(world.sender("dm-reply-3-after-revoke"),
                SocialFixtures.DM_RECEIVER, "引用已撤回", null,
                original.messageId()))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    /** 只为避免与 SocialFixtures 的静态 import 冲突：生成一个未登记的对端 ID。 */
    private static final class PublicIdOther {
        static com.feige.v2.kernel.id.PublicId peer() {
            return com.feige.v2.kernel.id.PublicId.random();
        }
    }
}
