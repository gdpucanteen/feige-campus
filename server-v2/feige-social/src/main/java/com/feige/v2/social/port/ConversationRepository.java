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

    /** 只读查询指定商品咨询会话，不回退到普通私信或其他商品。 */
    default Optional<Conversation> findBetween(PublicId first, PublicId second, long tenantId, PublicId listingId) {
        return findBetween(first, second, tenantId)
                .filter(conversation -> java.util.Objects.equals(conversation.listingId(), listingId));
    }

    /**
     * 悲观锁读取（IM 打磨 2026-10-24）：{@code SELECT ... FOR UPDATE} 语义，必须的事务内调用。
     * 两个用途：
     * <ol>
     *   <li><b>3 条请求硬闸的竞态收口</b>：门槛判定是 {@code countActiveBySender} 的 COUNT 再 INSERT，
     *       中间没有唯一键可兜底——同一会话的两个并发发送在 count=2 时都能通过，落成第 4 条。
     *       发送方先锁会话行再计数，并发发送在行锁上串行化，COUNT 与 INSERT 之间不再有窗口；</li>
     *   <li><b>并发首开同一对会话</b>：先锁读再 insert，后到者在 {@code uk_conversation_pair} 上
     *       撞 1062 后按 get-or-create 取回既有会话，而不是把 409 甩给用户。</li>
     * </ol>
     * 实现方必须带 tenant 谓词（与 {@link #findBetween} 同口径）。
     */
    Optional<Conversation> findBetweenForUpdate(PublicId first, PublicId second, long tenantId);

    /** null 商品 ID 只匹配普通会话；非空只匹配该商品的咨询会话。 */
    default Optional<Conversation> findBetweenForUpdate(PublicId first, PublicId second, long tenantId,
                                                        PublicId listingId) {
        return findBetweenForUpdate(first, second, tenantId)
                .filter(conversation -> java.util.Objects.equals(conversation.listingId(), listingId));
    }

    /**
     * 参与者视角的会话分页（{@code scope} 语义见 {@link ConversationListScope}）：
     * 请求态过滤发生在 SQL（V65 起有 pending_request/request_hidden/opener_id 列），游标仍按 ID 倒序。
     * {@code peersRestrictedByViewer}（V68）是被 viewer 限制的对端 ID 集：这些对端的会话不进 INBOX、
     * 并入 REQUESTS 视角；集合来自限制仓储（关系事实单源），实现方只做集合过滤不自行查询。
     *
     * @param query 可选（IM 打磨 2026-10-24 R-6b）：按对方昵称包含匹配（不区分大小写）服务端过滤——
     *              空白等价不过滤；实现方 JOIN account 取 peer 的 display_name
     */
    CursorPage<Conversation> pageOf(PublicId participantId, long tenantId, ConversationListScope scope,
                                    java.util.Set<PublicId> peersRestrictedByViewer,
                                    String cursor, int limit, String query);

    /**
     * 治理视角（管理端，2026-10-24）：该用户参与的<b>全部</b>会话，不套用 C 端三视角的
     * 隐藏/请求过滤（INBOX 会漏掉"接收方已隐藏的请求会话"，而那正是客诉取证最需要的一类）。
     * 实现方必须带 tenant 谓词；游标按 id 倒序。
     */
    CursorPage<Conversation> adminPageOfParticipant(long tenantId, PublicId accountId, String cursor, int limit);
}
