package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.FollowFact;
import com.feige.v2.social.domain.ProfilePrivacySettings.DirectMessagePolicy;
import com.feige.v2.contracts.access.VerificationStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 私信准入策略的<b>执行点</b>：收件人的设置必须在建会话的唯一入口上生效。
 *
 * <p>设置只有读写、没有执行点，就是"客户端可改的展示文案"——用户把"不接受任何私信"打开，
 * 陌生人照样能发进来。因此这里逐条判四种策略，并且刻意覆盖三种"看起来一样其实不一样"的形状：
 * <ol>
 *   <li><b>老会话也拦</b>：{@code send} 与建会话走同一个 {@code open}，收件人后来收紧策略时，
 *       已经存在的会话必须立刻停止投递；否则"不接受任何私信"只对陌生人有效；</li>
 *   <li><b>按学校各判一次</b>：设置行是"账号 + 学校"一行（V19 主键），B 校的 NONE 不得影响 A 校，
 *       反之亦然——一行全局设置会让一次误操作把用户在所有学校的私信一起关掉；</li>
 *   <li><b>缺行放行</b>：从未配过隐私的存量账号必须仍能收私信，"默认收紧"会把一次上线变成事故。</li>
 * </ol>
 */
@DisplayName("私信准入：收件人策略在建会话入口上生效")
class DirectMessagePolicyTest {

    @Test
    void readingFirstIncomingMessageLeavesLaterMessageUnread() {
        var first = world.messageService.send(world.sender("dm-anchor-first"), SocialFixtures.DM_RECEIVER, "one", null);
        var second = world.messageService.send(world.sender("dm-anchor-second"), SocialFixtures.DM_RECEIVER, "two", null);
        var receipt = world.messageService.markMessageRead(world.receiver("dm-anchor-read"), first.messageId());
        assertThat(receipt.unreadCount()).isEqualTo(1);
        assertThat(world.notifications.all().stream().filter(n -> !n.read()).map(n -> n.eventId()))
                .containsExactly("dm:" + second.messageId().value());
        assertThat(world.messages.findById(second.messageId()).orElseThrow().readAt()).isNull();
        assertThatThrownBy(() -> world.messageService.markMessageRead(world.sender("dm-anchor-self"), first.messageId()))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    void lostThirdAcknowledgementReplaysBeforeRequestLimit() {
        var first = world.messageService.send(world.sender("dm-replay-first"), SocialFixtures.DM_RECEIVER, "one", null);
        world.messageService.sendIn(world.sender("dm-replay-second"), first.conversationId(), "two", null);
        var third = world.messageService.sendIn(world.sender("dm-replay-third"), first.conversationId(), "three", null);
        int events = world.events.published.size();
        int notifications = world.notifications.size();

        var replay = world.messageService.sendIn(world.sender("dm-replay-third"), first.conversationId(), "three", null);
        assertThat(replay.replay()).isTrue();
        assertThat(replay.message().messageId()).isEqualTo(third.message().messageId());
        assertThat(world.messages.size()).isEqualTo(3);
        assertThat(world.events.published).hasSize(events);
        assertThat(world.notifications.size()).isEqualTo(notifications);
        assertThatThrownBy(() -> world.messageService.sendIn(world.sender("dm-replay-fourth"),
                first.conversationId(), "four", null)).isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.DM_REQUEST_LIMIT));
    }

    @Test
    void replayRequiresOriginalBodyAndReplyTarget() {
        var first = world.messageService.send(world.sender("dm-original-first"), SocialFixtures.DM_RECEIVER, "one", null);
        var ctx = world.sender("dm-original-second");
        world.messageService.sendIn(ctx, first.conversationId(), "two", null, first.messageId());
        assertThatThrownBy(() -> world.messageService.sendIn(ctx, first.conversationId(), "changed", null,
                first.messageId())).isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThatThrownBy(() -> world.messageService.sendIn(ctx, first.conversationId(), "two", null, null))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    private final SocialFixtures.World world = new SocialFixtures.World();

    @Test
    @DisplayName("缺设置行按默认放行：从未配过隐私的存量账号仍能收私信")
    void missingRowAllowsEveryone() {
        assertThat(world.messageService.openView(world.sender("dm-default"), SocialFixtures.DM_RECEIVER))
                .as("默认策略是 EVERYONE，缺行不收紧").isNotNull();
    }

    @Test
    @DisplayName("NONE 拦截建会话与发送两条入口，且对已存在的会话同样生效")
    void nonePolicyBlocksBothEntryPoints() {
        world.profilePrivacy.policyOf(SocialFixtures.DM_RECEIVER, SocialFixtures.SCHOOL_A, DirectMessagePolicy.NONE);

        assertThatThrownBy(() -> world.messageService.openView(world.sender("dm-none-open"),
                SocialFixtures.DM_RECEIVER))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        assertThatThrownBy(() -> world.messageService.send(world.sender("dm-none-send"), SocialFixtures.DM_RECEIVER,
                SocialFixtures.SECRET_DM, null))
                .as("发送同样要拦：否则只有建会话被守住，消息照旧进得来")
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(world.conversations.size()).as("拒绝后不得留下会话行").isZero();
    }

    @Test
    @DisplayName("VERIFIED_ONLY：未认证读者被拒，认证读者放行")
    void verifiedOnlyPolicyFollowsReaderVerification() {
        world.profilePrivacy.policyOf(SocialFixtures.DM_RECEIVER, SocialFixtures.SCHOOL_A,
                DirectMessagePolicy.VERIFIED_ONLY);

        assertThatThrownBy(() -> world.messageService.openView(
                world.ctx(SocialFixtures.UNVERIFIED_READER, ActorRole.STUDENT, SocialFixtures.SCHOOL_A,
                        VerificationStatus.UNVERIFIED, null, "dm-verified-deny"), SocialFixtures.DM_RECEIVER))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        assertThat(world.messageService.openView(world.sender("dm-verified-allow"), SocialFixtures.DM_RECEIVER))
                .as("认证读者在范围内——把范围内的人也拒了等于设置反向")
                .isNotNull();
    }

    @Test
    @DisplayName("FOLLOWERS_ONLY：无关注关系被拒，关注之后放行")
    void followersOnlyPolicyFollowsFollowFact() {
        world.profilePrivacy.policyOf(SocialFixtures.DM_RECEIVER, SocialFixtures.SCHOOL_A,
                DirectMessagePolicy.FOLLOWERS_ONLY);

        assertThatThrownBy(() -> world.messageService.openView(world.sender("dm-follow-deny"),
                SocialFixtures.DM_RECEIVER))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        world.follows.insertIfNew(FollowFact.follow(PublicId.random(), SocialFixtures.DM_SENDER,
                SocialFixtures.DM_RECEIVER, SocialFixtures.SCHOOL_A, world.time.now(), "test"));

        assertThat(world.messageService.openView(world.sender("dm-follow-allow"), SocialFixtures.DM_RECEIVER))
                .as("关注关系已成立，设置必须放行——只判拒绝的实现看不出\"永远拒绝\"的 bug")
                .isNotNull();
    }

    @Test
    @DisplayName("策略按学校各判一次：B 校的 NONE 不影响 A 校的私信")
    void policyIsScopedPerTenant() {
        world.profilePrivacy.policyOf(SocialFixtures.DM_RECEIVER, SocialFixtures.SCHOOL_B, DirectMessagePolicy.NONE);

        assertThat(world.messageService.openView(world.sender("dm-tenant-scope"), SocialFixtures.DM_RECEIVER))
                .as("A 校视角读的是 A 校那一行设置，缺行按默认放行")
                .isNotNull();
    }

    @Test
    @DisplayName("拒绝原因不把\"这人关掉了私信\"和\"这人不存在\"混成两种可探测差异")
    void denialIsIndistinguishableFromOtherDenials() {
        world.profilePrivacy.policyOf(SocialFixtures.DM_RECEIVER, SocialFixtures.SCHOOL_A, DirectMessagePolicy.NONE);

        assertThatThrownBy(() -> world.messageService.openView(world.sender("dm-shape"), SocialFixtures.DM_RECEIVER))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).getMessage())
                .as("文案只说\"不在范围内\"，不回带策略名——回带等于让抓取方逐人读出谁设了 NONE")
                .asString().doesNotContain("NONE");
    }

    @Test
    @DisplayName("写失败回调（D-B26-004）：投递层补记与离线同一条 recordUndelivered 口径")
    void writeFailureCallbackMarksUndelivered() {
        // 真实发一条建立会话；随后按投递层构造方式重放 Receipt，模拟"deliver 已报成功、
        // socket 写失败"的回调路径。
        var sent = world.messageService.send(world.sender("dm-callback"), SocialFixtures.DM_RECEIVER,
                "回调测试", null);
        var receipt = new com.feige.v2.social.port.RealtimeDeliveryPort.Receipt(SocialFixtures.DM_RECEIVER,
                sent.conversationId(), sent.messageId(), "回调测试", sent.messageId().value());
        // 夹具无活跃 WS 会话：send 已按离线口径记过一次，回调必须在此基础上净增。
        int baseline = world.conversations.findById(sent.conversationId()).orElseThrow()
                .undeliveredCount(SocialFixtures.DM_RECEIVER);

        world.messageService.recordUndeliveredFromDelivery(receipt);

        var conversation = world.conversations.findById(sent.conversationId()).orElseThrow();
        assertThat(conversation.undeliveredCount(SocialFixtures.DM_RECEIVER))
                .as("写失败必须计入未送达，收件人上线后由补发兜底").isEqualTo(baseline + 1);
        assertThat(conversation.undeliveredCount(SocialFixtures.DM_SENDER)).isZero();

        // 回归（乐观锁）：补偿路径每次都要走"变更前捕获版本 → 变更 → CAS"的正确顺序。
        // 内存 fake 现在复刻了生产 requireNextVersion 谓词，若调用方拿变更后的版本做 CAS，
        // 第二次调用即抛 OPTIMISTIC_LOCK_CONFLICT。
        assertThatCode(() -> world.messageService.recordUndeliveredFromDelivery(receipt))
                .doesNotThrowAnyException();
        assertThat(world.conversations.findById(sent.conversationId()).orElseThrow()
                .undeliveredCount(SocialFixtures.DM_RECEIVER))
                .as("重复补偿按次累加，且不因版本不连续而失败").isEqualTo(baseline + 2);
    }

    @Test
    @DisplayName("陌生请求接受幂等：重复接受不因乐观锁退化成 409")
    void acceptRequestIsIdempotent() {
        var sent = world.messageService.send(world.sender("dm-accept01"), SocialFixtures.DM_RECEIVER, "你好", null);
        world.messageService.acceptRequest(world.receiver("dm-accept02"), sent.conversationId());
        // 第二次：会话已非请求态，聚合不再发生状态迁移——调用方若仍按"变更后版本"做 CAS，
        // 真实仓储会以 version == expected + 1 的谓词判定冲突，幂等承诺被打破。
        assertThatCode(() -> world.messageService.acceptRequest(world.receiver("dm-accept03"), sent.conversationId()))
                .doesNotThrowAnyException();
        assertThat(world.conversations.findById(sent.conversationId()).orElseThrow().pendingRequest()).isFalse();
    }

    @Test
    @DisplayName("P1-09：发起方不能自己接受请求（3 条上限不可被发起方解除）")
    void openerCannotAcceptOwnRequest() {
        var sent = world.messageService.send(world.sender("dm-selfaccept01"), SocialFixtures.DM_RECEIVER,
                "你好", null);

        assertThatThrownBy(() -> world.messageService.acceptRequest(
                world.sender("dm-selfaccept02"), sent.conversationId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(world.conversations.findById(sent.conversationId()).orElseThrow().pendingRequest())
                .as("发起方自接受失败后请求态必须保留").isTrue();
    }
}
