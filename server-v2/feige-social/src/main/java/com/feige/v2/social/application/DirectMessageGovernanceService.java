package com.feige.v2.social.application;

import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.port.ConversationRepository;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import com.feige.v2.social.port.SocialActorQueryPort;

/**
 * 私信治理视角（管理端，2026-10-24）：管理员查看<b>指定用户</b>参与的会话列表与某个会话的
 * 消息正文（客诉取证/骚扰处置）。
 *
 * <p>治理口径对齐既有先例（二手订单聊天查看 {@code SECONDHAND_ORDER_CHAT_VIEW}）：
 * <ul>
 *   <li>理由必填由交付层（控制器）强制并落 operation_audit——本服务只提供读取，不做审计；</li>
 *   <li>消息正文经 {@link DirectMessageAdminReadPort} 解密；<b>已销毁消息只回元数据</b>，
 *       正文与附件标识永不物化（端口契约）；</li>
 *   <li>租户谓词由仓储实现强制，目标用户必须是会话参与者才允许读消息正文
 *       （"查看这个人的聊天记录"语义自带参与者绑定，防止借用户入口读任意会话）。</li>
 * </ul>
 */
public final class DirectMessageGovernanceService {

    /** 单次消息回读上限（与二手订单聊天查看同量级，防整库拉取）。 */
    private static final int MAX_MESSAGE_PAGE = 200;

    /** 单次会话页上限（IM 打磨 2026-10-24）：与 C 端 clamp(limit, 100) 同口径，防 reason 之外的整表扫。 */
    private static final int MAX_CONVERSATION_PAGE = 100;

    private final ConversationRepository conversations;
    private final SocialActorQueryPort actors;
    private final DirectMessageAdminReadPort messages;

    public DirectMessageGovernanceService(ConversationRepository conversations, SocialActorQueryPort actors,
                                          DirectMessageAdminReadPort messages) {
        this.conversations = Objects.requireNonNull(conversations, "conversations");
        this.actors = Objects.requireNonNull(actors, "actors");
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    /**
     * 指定用户参与的会话列表（治理视角 = 全部会话，含被接收方隐藏的请求会话）。
     * 目标用户不存在时 404（防止把"查无此人"渲染成"没有会话"两种事实混淆）。
     */
    public CursorPage<GovernanceConversation> conversationsOf(long tenantId, PublicId accountId,
                                                              String cursor, int limit) {
        Objects.requireNonNull(accountId, "accountId");
        requireAccountInTenant(tenantId, accountId);
        int bounded = Math.max(1, Math.min(limit, MAX_CONVERSATION_PAGE));
        CursorPage<Conversation> page = conversations.adminPageOfParticipant(tenantId, accountId, cursor, bounded);
        List<GovernanceConversation> items = page.items().stream()
                .map(conversation -> GovernanceConversation.of(conversation, accountId))
                .toList();
        return new CursorPage<>(items, page.nextCursor(), page.hasMore());
    }

    /**
     * 指定会话的消息正文（上限 {@link #MAX_MESSAGE_PAGE}）。三重绑定：
     * 租户一致、会话存在、目标用户确为参与者——缺一即拒，管理员不能借 A 的入口读 B 与 C 的会话。
     */
    public List<DirectMessageAdminReadPort.Message> messagesOf(long tenantId, PublicId accountId,
                                                               PublicId conversationId, int limit) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(conversationId, "conversationId");
        requireAccountInTenant(tenantId, accountId);
        Conversation conversation = conversations.findById(conversationId)
                .filter(existing -> existing.tenantId() == tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("会话不存在: " + conversationId.value()));
        if (!conversation.hasParticipant(accountId)) {
            throw ErrorCode.ACCESS_DENIED.of("该用户不是此会话的参与者");
        }
        return messages.pageOf(tenantId, conversationId, Math.max(1, Math.min(limit, MAX_MESSAGE_PAGE)));
    }

    private void requireAccountInTenant(long tenantId, PublicId accountId) {
        actors.findActor(accountId)
                .filter(actor -> actor.homeSchoolId() != null && actor.homeSchoolId() == tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在"));
    }

    /**
     * 会话行（契约 {@code AdminDmConversationView}）：counterpart 是从目标用户视角看的对方；
     * pending/hidden 是会话的请求态事实（V65），管理端如实下发，由前端翻中文。
     */
    public record GovernanceConversation(PublicId conversationId, PublicId counterpartId, boolean pendingRequest,
                                         boolean requestHidden, boolean targetIsOpener,
                                         java.time.Instant lastMessageAt, java.time.Instant createdAt) {

        static GovernanceConversation of(Conversation conversation, PublicId targetId) {
            return new GovernanceConversation(conversation.id(), conversation.otherParticipant(targetId),
                    conversation.pendingRequest(), conversation.requestHidden(), conversation.isOpener(targetId),
                    conversation.lastMessageAt(), conversation.createdAt());
        }
    }
}
