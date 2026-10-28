package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.domain.ConversationListScope;
import com.feige.v2.social.port.ConversationRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 并发首开与请求态 3 条硬闸（IM 打磨 2026-10-24）。
 *
 * <p>行锁（{@code findBetweenForUpdate}）的 SQL 正确性由 jOOQ 仓储测试断言，这里验收锁读之上的
 * <b>控制流</b>：
 * <ol>
 *   <li><b>并发首开 get-or-create</b>：对方事务先提交同一对会话时，本方 insert 撞
 *       {@code uk_conversation_pair} 分类的 CONFLICT，必须取回既有会话而不是把 409 甩给用户；
 *       非唯一键冲突的插入错误必须原样上抛（不能把真实故障吞成"复用会话"）；</li>
 *   <li><b>3 条硬闸</b>：请求态发起方第 4 条必须 {@code DM_REQUEST_LIMIT}；接收方回复（自动接受）
 *       后恢复自由收发。</li>
 * </ol>
 */
@DisplayName("私信并发首开与 3 条请求硬闸")
class DirectMessageOpenRaceTest {

    private final SocialFixtures.World world = new SocialFixtures.World();

    @Test
    @DisplayName("并发首开撞唯一键：取回对方已提交的会话，而不是 409")
    void concurrentFirstOpenReusesExistingConversation() {
        Conversation rival = Conversation.open(PublicId.random(), SocialFixtures.SCHOOL_A,
                SocialFixtures.DM_SENDER, SocialFixtures.DM_RECEIVER, world.time.now(), true);
        var service = serviceOverRacedRepo(rival);

        Conversation opened = service.open(world.sender("dm-race-01"), SocialFixtures.DM_RECEIVER);

        assertThat(opened.id()).as("撞键后按 get-or-create 语义取回既有会话").isEqualTo(rival.id());
        assertThat(world.conversations.size()).as("不得留下第二个会话行").isZero();
    }

    @Test
    @DisplayName("非唯一键冲突的插入错误原样上抛：不能把真实故障吞成\"复用会话\"")
    void nonDuplicateInsertFailurePropagates() {
        AtomicInteger lockReads = new AtomicInteger();
        ConversationRepository failing = new DelegatingConversationRepository(world.conversations) {
            @Override
            public Optional<Conversation> findBetweenForUpdate(PublicId first, PublicId second, long tenantId) {
                // 首开路径：锁读恒空（没有既有会话），insert 直接失败
                return Optional.empty();
            }

            @Override
            public void insert(Conversation conversation) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("模拟非唯一键插入失败");
            }
        };
        var service = serviceOver(failing);

        assertThatThrownBy(() -> service.open(world.sender("dm-race-other"), SocialFixtures.DM_RECEIVER))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("请求态 3 条硬闸：第 4 条 DM_REQUEST_LIMIT，接收方回复后恢复自由收发")
    void requestLimitGateThenAutoAccept() {
        for (int i = 1; i <= Conversation.REQUEST_MESSAGE_LIMIT; i++) {
            world.messageService.send(world.sender("dm-limit-" + i), SocialFixtures.DM_RECEIVER,
                    "第 " + i + " 条", null);
        }
        assertThatThrownBy(() -> world.messageService.send(world.sender("dm-limit-4"),
                SocialFixtures.DM_RECEIVER, "第 4 条", null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.DM_REQUEST_LIMIT);

        // 接收方回复即接受（同 Threads）：请求态摘除，双方回到正常收发
        world.messageService.send(world.receiver("dm-reply"), SocialFixtures.DM_SENDER, "回复即接受", null);
        var receipt = world.messageService.send(world.sender("dm-limit-after"), SocialFixtures.DM_RECEIVER,
                "接受后的第 4 条", null);
        assertThat(receipt.replay()).as("接受后同一条消息必须正常落库").isFalse();
    }

    // ------------------------------------------------------------------ 测试台

    /** 模拟并发首开的仓储：首次锁读看不到对方未提交的行；insert 撞键；重读取回既有会话。 */
    private DirectMessageApplicationService serviceOverRacedRepo(Conversation rival) {
        AtomicInteger lockReads = new AtomicInteger();
        ConversationRepository racing = new DelegatingConversationRepository(world.conversations) {
            @Override
            public Optional<Conversation> findBetweenForUpdate(PublicId first, PublicId second, long tenantId) {
                return lockReads.incrementAndGet() == 1 ? Optional.empty() : Optional.of(rival);
            }

            @Override
            public void insert(Conversation conversation) {
                throw ErrorCode.CONFLICT.of("会话已存在（participant 对唯一键冲突）");
            }
        };
        return serviceOver(racing);
    }

    private DirectMessageApplicationService serviceOver(ConversationRepository conversations) {
        return new DirectMessageApplicationService(conversations, world.messages, world.contentAccess,
                world.contentSummaries, world.realtime, world.actors, world.notificationService, world.events,
                () -> world.settings, world.time, world.privacySettingsService, world.userBlockService,
                world.restrictService, world.follows, world.prefs, UnitOfWork.passthrough());
    }

    /** 逐方法委托的装饰器：匿名子类只覆写竞态相关方法。 */
    private abstract static class DelegatingConversationRepository implements ConversationRepository {

        private final ConversationRepository delegate;

        private DelegatingConversationRepository(ConversationRepository delegate) {
            this.delegate = delegate;
        }

        @Override
        public void insert(Conversation conversation) {
            delegate.insert(conversation);
        }

        @Override
        public void update(Conversation conversation, long expectedLockVersion) {
            delegate.update(conversation, expectedLockVersion);
        }

        @Override
        public void touchLastMessageAt(PublicId conversationId, java.time.Instant lastMessageAt) {
            delegate.touchLastMessageAt(conversationId, lastMessageAt);
        }

        @Override
        public Optional<Conversation> findById(PublicId conversationId) {
            return delegate.findById(conversationId);
        }

        @Override
        public Optional<Conversation> findBetween(PublicId first, PublicId second, long tenantId) {
            return delegate.findBetween(first, second, tenantId);
        }

        @Override
        public Optional<Conversation> findBetweenForUpdate(PublicId first, PublicId second, long tenantId) {
            return delegate.findBetweenForUpdate(first, second, tenantId);
        }

        @Override
        public CursorPage<Conversation> pageOf(PublicId participantId, long tenantId,
                                               ConversationListScope scope,
                                               java.util.Set<PublicId> peersRestrictedByViewer,
                                               String cursor, int limit, String query) {
            return delegate.pageOf(participantId, tenantId, scope, peersRestrictedByViewer, cursor, limit, query);
        }

        @Override
        public CursorPage<Conversation> adminPageOfParticipant(long tenantId, PublicId accountId, String cursor,
                                                               int limit) {
            return delegate.adminPageOfParticipant(tenantId, accountId, cursor, limit);
        }
    }
}
