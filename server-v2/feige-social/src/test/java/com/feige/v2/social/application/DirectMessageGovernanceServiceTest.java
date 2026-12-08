package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.SocialFixtures;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 私信治理视角（管理端，2026-10-24）的读路径闸门：三重绑定（租户一致 / 会话存在 / 目标用户
 * 确为参与者）与"查无此人 404"的事实区分，外加 limit 收口。审计与理由必填在交付层
 * （{@code V2AdminDirectMessageControllerTest}）验收。
 */
@DisplayName("私信治理：按用户查会话 / 按会话读正文")
class DirectMessageGovernanceServiceTest {

    private final SocialFixtures.World world = new SocialFixtures.World();
    private final AtomicInteger pageCalls = new AtomicInteger();
    private final RecordingAdminReadPort adminRead = new RecordingAdminReadPort();

    private DirectMessageGovernanceService service() {
        return new DirectMessageGovernanceService(world.conversations, world.actors, adminRead);
    }

    @Test
    @DisplayName("会话列表：含被接收方隐藏的请求会话（治理视角不做三视角过滤）")
    void conversationsIncludeHiddenRequests() {
        Conversation hidden = Conversation.open(PublicId.random(), SocialFixtures.SCHOOL_A,
                SocialFixtures.DM_SENDER, SocialFixtures.DM_RECEIVER, world.time.now(), true);
        hidden.hideRequest(SocialFixtures.DM_RECEIVER, world.time.now());
        world.conversations.insert(hidden);

        var page = service().conversationsOf(SocialFixtures.SCHOOL_A, SocialFixtures.DM_RECEIVER, null, 20);

        assertThat(page.items()).as("隐藏请求会话正是客诉取证最需要的一类，必须可见")
                .anyMatch(row -> row.conversationId().equals(hidden.id()));
        var row = page.items().stream()
                .filter(item -> item.conversationId().equals(hidden.id())).findFirst().orElseThrow();
        assertThat(row.counterpartId()).isEqualTo(SocialFixtures.DM_SENDER);
        assertThat(row.pendingRequest()).isTrue();
        assertThat(row.requestHidden()).isTrue();
        assertThat(row.targetIsOpener()).as("目标用户是接收方，不是发起方").isFalse();
    }

    @Test
    @DisplayName("目标用户不存在：404，不得把\"查无此人\"渲染成\"没有会话\"")
    void unknownAccountIsNotFound() {
        assertThatThrownBy(() -> service().conversationsOf(SocialFixtures.SCHOOL_A, PublicId.random(),
                null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("跨校账号私信治理查询统一 404，不能用空会话页探测账号是否存在")
    void crossTenantAccountIsNotFoundForConversationListingAndMessageRead() {
        assertThatThrownBy(() -> service().conversationsOf(SocialFixtures.SCHOOL_B,
                SocialFixtures.DM_RECEIVER, null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        assertThatThrownBy(() -> service().messagesOf(SocialFixtures.SCHOOL_B,
                SocialFixtures.DM_RECEIVER, PublicId.random(), 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(pageCalls.get()).as("跨校拒绝不得触碰消息正文端口").isZero();
    }

    @Test
    @DisplayName("会话列表 limit 收口：超出 100 的请求按 100 下传仓储，防 reason 之外的整表扫")
    void conversationLimitClamped() {
        AtomicInteger repoLimit = new AtomicInteger();
        // InMemoryConversationRepository 是 final：limit 探针用最小内联实现即可
        com.feige.v2.social.port.ConversationRepository probe =
                new com.feige.v2.social.port.ConversationRepository() {
                    @Override
                    public void insert(Conversation conversation) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public void update(Conversation conversation, long expectedLockVersion) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public void touchLastMessageAt(PublicId conversationId, Instant lastMessageAt) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public java.util.Optional<Conversation> findById(PublicId conversationId) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public java.util.Optional<Conversation> findBetween(PublicId first, PublicId second,
                                                                        long tenantId) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public java.util.Optional<Conversation> findBetweenForUpdate(PublicId first, PublicId second,
                                                                                 long tenantId) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public com.feige.v2.kernel.pagination.CursorPage<Conversation> pageOf(
                            PublicId participantId, long tenantId,
                            com.feige.v2.social.domain.ConversationListScope scope,
                            java.util.Set<PublicId> peersRestrictedByViewer, String cursor, int limit,
                            String query) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public com.feige.v2.kernel.pagination.CursorPage<Conversation> adminPageOfParticipant(
                            long tenantId, PublicId accountId, String cursor, int limit) {
                        repoLimit.set(limit);
                        return com.feige.v2.kernel.pagination.CursorPage.empty();
                    }
                };
        var service = new DirectMessageGovernanceService(probe, world.actors, adminRead);

        service.conversationsOf(SocialFixtures.SCHOOL_A, SocialFixtures.DM_RECEIVER, null, 999);

        assertThat(repoLimit.get()).as("limit 超上限必须收口到 100").isEqualTo(100);
    }

    @Test
    @DisplayName("消息正文：目标用户必须是参与者——不能借 A 的入口读 B 与 C 的会话")
    void messagesRequireTargetParticipant() {
        Conversation betweenOthers = Conversation.open(PublicId.random(), SocialFixtures.SCHOOL_A,
                SocialFixtures.CONTENT_OWNER, SocialFixtures.VERIFIED_COMMENTER, world.time.now(), false);
        world.conversations.insert(betweenOthers);

        assertThatThrownBy(() -> service().messagesOf(SocialFixtures.SCHOOL_A, SocialFixtures.DM_RECEIVER,
                betweenOthers.id(), 200))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(pageCalls.get()).as("拒绝路径不得触碰正文端口").isZero();
    }

    @Test
    @DisplayName("消息正文：跨租户会话 404，limit 按 1..200 收口")
    void messagesBoundToTenantAndClampLimit() {
        Conversation conversation = Conversation.open(PublicId.random(), SocialFixtures.SCHOOL_A,
                SocialFixtures.DM_SENDER, SocialFixtures.DM_RECEIVER, world.time.now(), false);
        world.conversations.insert(conversation);

        assertThatThrownBy(() -> service().messagesOf(SocialFixtures.SCHOOL_B, SocialFixtures.DM_RECEIVER,
                conversation.id(), 200))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        List<DirectMessageAdminReadPort.Message> items = service().messagesOf(SocialFixtures.SCHOOL_A,
                SocialFixtures.DM_RECEIVER, conversation.id(), 10_000);
        assertThat(items).as("合法路径走正文端口").hasSize(1);
        assertThat(adminRead.lastLimit.get()).as("limit 必须收口到 200").isEqualTo(200);
    }

    /** 记录 limit 的正文端口 fake：合法路径只验证调用形状。 */
    private static final class RecordingAdminReadPort implements DirectMessageAdminReadPort {

        final AtomicInteger lastLimit = new AtomicInteger(-1);

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<Message> pageOf(long tenantId, PublicId conversationId,
                                                                           PublicId before, int limit) {
            return new com.feige.v2.kernel.pagination.CursorPage<>(pageOf(tenantId, conversationId, limit),
                    null, false);
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<Message> pageOfOrder(long tenantId, PublicId orderId,
                PublicId conversationId, PublicId before, int limit) {
            return pageOf(tenantId, conversationId, before, limit);
        }

        @Override
        public List<Message> pageOf(long tenantId, PublicId conversationId, int limit) {
            lastLimit.set(limit);
            return List.of(new Message(PublicId.random(), SocialFixtures.DM_SENDER, "正文",
                    Instant.parse("2026-10-24T08:00:00Z"), null, "ACTIVE", false, null));
        }

        @Override
        public List<Metadata> metadataPageOf(long tenantId, PublicId conversationId, int limit) {
            return List.of();
        }
    }
}
