package com.feige.v2.social.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.domain.ConversationListScope;

/**
 * 会话仓储端口。
 *
 * <p>{@link #findBetween} 必须走 (participant_a, participant_b) 规范化后的唯一索引，
 * 否则同一对用户会开出两个会话，未读位点与路由状态各说各话。
 */
public interface ConversationRepository {

    void insert(Conversation conversation);

    void update(Conversation conversation, long expectedLockVersion);

    /**
     * 单调推进"最后消息时刻"，无版本谓词（论坛 B2）：两个参与者同时发送时，后提交者的
     * CAS 会连已插入的消息行一起回滚（409 风暴）。位点真源是消息行本身，会话行只是
     * 列表排序投影——单调 UPDATE 让并发发送各走各的，位点只前进不回退。
     */
    void touchLastMessageAt(PublicId conversationId, java.time.Instant lastMessageAt);

    Optional<Conversation> findById(PublicId conversationId);

    Optional<Conversation> findBetween(PublicId first, PublicId second, long tenantId);

    /**
     * 参与者视角的会话分页（{@code scope} 语义见 {@link ConversationListScope}）：
     * 请求态过滤发生在 SQL（V65 起有 pending_request/request_hidden/opener_id 列），游标仍按 ID 倒序。
     * {@code peersRestrictedByViewer}（V68）是被 viewer 限制的对端 ID 集：这些对端的会话不进 INBOX、
     * 并入 REQUESTS 视角；集合来自限制仓储（关系事实单源），实现方只做集合过滤不自行查询。
     */
    CursorPage<Conversation> pageOf(PublicId participantId, long tenantId, ConversationListScope scope,
                                    java.util.Set<PublicId> peersRestrictedByViewer,
                                    String cursor, int limit);
}
