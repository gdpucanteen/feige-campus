package com.feige.v2.social;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.domain.ProfilePrivacySettings.DirectMessagePolicy;
import com.feige.v2.contracts.access.VerificationStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 论坛审查 P1-7：转发与 send/open 同闸（收件人准入策略 + dmEnabled 总开关）。 */
@DisplayName("私信转发双闸（P1-7）")
class DirectMessageForwardGateTest {

    private final SocialFixtures.World world = new SocialFixtures.World();

    private static final PublicId PEER_C = SocialFixtures.id("a8");

    /** 源会话 A→B 一条消息 + 目标会话 B→C（转发人 = DM_RECEIVER）。 */
    private SendPair sourceAndTarget(String keyPrefix) {
        var source = world.messageService.send(world.sender(keyPrefix + "-src"), SocialFixtures.DM_RECEIVER,
                "源消息", null);
        world.actors.register(PEER_C, "同学丙", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        var target = world.messageService.send(world.receiver(keyPrefix + "-tgt"), PEER_C, "先聊一句", null);
        return new SendPair(source.messageId(), target.conversationId());
    }

    private record SendPair(PublicId messageId, PublicId conversationId) {
    }

    @Test
    void replayForwardAtRequestLimitUsesOriginalMessage() {
        SendPair pair = sourceAndTarget("fwd-third");
        world.messageService.sendIn(world.receiver("fwd-second-send"), pair.conversationId(), "second", null);
        var ctx = world.receiver("fwd-third-send");
        var original = world.messageService.forward(ctx, pair.messageId(), List.of(pair.conversationId()));
        int count = world.events.published.size();
        assertThat(world.messageService.forward(ctx, pair.messageId(), List.of(pair.conversationId())))
                .extracting(DirectMessageApplicationService.MessageView::messageId)
                .containsExactly(original.getFirst().messageId());
        assertThat(world.events.published).hasSize(count);
    }

    @Test
    @DisplayName("转发尊重收件人准入策略：NONE 时拒绝（与 open/send 同口径）")
    void forwardHonorsRecipientPolicy() {
        SendPair pair = sourceAndTarget("fwd-policy");
        world.profilePrivacy.policyOf(PEER_C, SocialFixtures.SCHOOL_A, DirectMessagePolicy.NONE);

        assertThatThrownBy(() -> world.messageService.forward(world.receiver("fwd-policy-go"),
                pair.messageId(), List.of(pair.conversationId())))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("转发尊重私信总开关：dmEnabled=0 时拒绝；开闸时不误伤")
    void forwardHonorsDmEnabled() {
        SendPair pair = sourceAndTarget("fwd-dm");
        // 组第二服务实例：settings 供给器可变，world.messageService 的 supplier 读的是固定 settings
        var settingsRef = new AtomicReference<>(new SocialOperationSettings(20, 10, 3,
                Duration.ofMinutes(5), Duration.ofDays(90), 50, 5, 0, 0, 0, 1, 1));
        var forwarder = new DirectMessageApplicationService(world.conversations, world.messages,
                world.contentAccess, world.contentSummaries, world.realtime, world.actors,
                world.notificationService, world.events, settingsRef::get, world.time,
                world.privacySettingsService, world.userBlockService, world.restrictService, world.follows,
                world.prefs, UnitOfWork.passthrough());

        var ok = forwarder.forward(world.receiver("fwd-dm-ok"), pair.messageId(),
                List.of(pair.conversationId()));
        assertThat(ok).hasSize(1);
        assertThat(world.conversations.findById(pair.conversationId()).orElseThrow().lastMessageAt())
                .as("开闸时转发真实落库").isNotNull();

        settingsRef.set(new SocialOperationSettings(20, 10, 3, Duration.ofMinutes(5), Duration.ofDays(90), 50, 5,
                0, 0, 0, 1, 0));
        assertThatThrownBy(() -> forwarder.forward(world.receiver("fwd-dm-off"), pair.messageId(),
                List.of(pair.conversationId())))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }
}
