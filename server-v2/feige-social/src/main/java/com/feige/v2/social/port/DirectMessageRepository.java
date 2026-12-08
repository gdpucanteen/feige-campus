package com.feige.v2.social.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.DirectMessage;

/**
 * 私信消息仓储端口。
 *
 * <p>{@link #insertIfNew} 以 (会话, 发送者, 幂等键) 唯一索引兜底：客户端在网络重试时
 * 会把同一条消息发两次，私信重复投递比列表重复更伤体验。
 */
public interface DirectMessageRepository {

    Optional<DirectMessage> insertIfNew(DirectMessage message);

    void update(DirectMessage message, long expectedLockVersion);

    Optional<DirectMessage> findById(PublicId messageId);

    /** 幂等重放时取回首次结果。 */
    Optional<DirectMessage> findByScope(String scopedKey);

    /**
     * 会话消息分页：<b>最新优先</b>（{@code order by id desc}），游标为回走位点
     * （{@code id < cursor} 取更早一页）。首页无游标时返回最新一页——IM 会话流进入即看最新，
     * "加载更早"逐页回走。与楼中楼 / 会话列表 / 通知同一约定。
     *
     * @param after 时间下界（可选，仅内部补发场景用；会话读路径传 {@code null}）
     */
    CursorPage<DirectMessage> pageOf(PublicId conversationId, Instant after, String cursor, int limit);

    /** 未投递（离线）消息：实现方按 recipient + delivered_at is null 检索。 */
    List<DirectMessage> undeliveredFor(PublicId recipientId, long tenantId, PublicId afterId, int limit);

    /**
     * 指定会话内某参与者的未投递消息（按 ID 升序）：重连补发单会话时用，避免拉全用户所有会话的
     * 未投递消息再内存过滤（P4 性能优化）。语义同 {@link #undeliveredFor}，但 SQL 层直接
     * {@code conversation_id = ?} 收敛，不再 JOIN 会话表判断参与者。
     */
    List<DirectMessage> undeliveredInConversation(PublicId conversationId, PublicId recipientId, int limit);

    long unreadCount(PublicId conversationId, PublicId participantId, Instant lastReadAt);

    /** 批量置已读：位点推进与消息状态由同一条 UPDATE 完成，避免两次写之间出现"未读但已读位点已前进"。 */
    default int markConversationRead(PublicId conversationId, PublicId readerId, Instant readAt) {
        return markReadThrough(conversationId, readerId, null, readAt);
    }

    int markReadThrough(PublicId conversationId, PublicId readerId, PublicId anchor, Instant readAt);

    /** 收件人的实际 socket 写出成功后，仅推进该行。 */
    int markDelivered(PublicId messageId, PublicId conversationId, long tenantId, PublicId recipient, Instant at);

    /**
     * 会话内某发送方已发出的消息数（含撤回、不含已销毁）：陌生消息请求态的 3 条硬闸计数
     * （{@code ErrorCode.DM_REQUEST_LIMIT}）。撤回不释放名额（Threads 口径：已发出的请求不因
     * 撤回返还，防止骚扰者撤回重发绕过限制）；90 天销毁的消息历史事实已清除才不计入。
     */
    long countActiveBySender(PublicId conversationId, PublicId senderId);

    /** 会话最新一条消息（列表预览用，按 ID 倒序取一；无消息为 empty）。 */
    List<DirectMessage> neighbours(PublicId conversationId, PublicId target, boolean older, int limit);

    Optional<DirectMessage> latestFor(PublicId conversationId);

    /** Inspect the latest send in the locked conversation's READ COMMITTED transaction without reading its body. */
    Optional<Instant> latestUnansweredConsultationAt(long tenantId, PublicId conversationId, PublicId listingId,
                                                     PublicId buyer, PublicId seller, Instant after);

    /**
     * 会话内消息搜索候选：只按会话、游标、撤回/销毁状态分页读取已加密正文，由应用层在内存解密后匹配。
     * 仓储查询不得读取或依赖明文搜索副本；结果按 ID 倒序，游标为更早一页。
     */
    default CursorPage<DirectMessage> searchCandidatesInConversation(PublicId conversationId, String cursor,
                                                                       int limit) {
        return pageOf(conversationId, null, cursor, limit);
    }

    /**
     * 跨会话未读总览（IM 打磨 2026-10-24 R-3）：tabBar 红点与消息页角标的聚合口径。
     * <ul>
     *   <li>{@code totalUnread}：我参与的会话里"对方发的、未读、未撤回、未销毁"的消息总数——
     *       排除<b>我隐藏的请求会话</b>（隐藏即不打扰，Threads 同口径）与我限制的对端的会话
     *       （V68 静默语义：不产生任何提醒面）；</li>
     *   <li>{@code pendingRequests}：等待我处理的陌生消息请求数（请求态、我是接收方、未隐藏）——
     *       请求 Tab 的角标事实。</li>
     * </ul>
     * 实现方必须带 tenant 谓词；限制集合由调用方传入（关系事实单源在限制仓储）。
     */
    UnreadSummary unreadSummaryOf(long tenantId, PublicId participantId,
                                  java.util.Set<PublicId> restrictedPeers);

    /** 商品咨询中有未读或待处理请求的会话级贡献；供一次批量权限判定后扣除红点。 */
    List<UnreadConsultationContribution> unreadConsultationContributions(long tenantId, PublicId participantId,
                                                                          java.util.Set<PublicId> restrictedPeers);

    /** 含普通私信与商品咨询的会话级未读贡献；摘要权限过滤必须覆盖所有 history action。 */
    List<UnreadConversationContribution> unreadConversationContributions(long tenantId, PublicId participantId,
                                                                          java.util.Set<PublicId> restrictedPeers);

    record UnreadConversationContribution(PublicId conversationId, PublicId peerId, long unreadCount,
                                           boolean pendingRequest, boolean consultation) { }

    record UnreadConsultationContribution(PublicId conversationId, PublicId peerId, long unreadCount,
                                          boolean pendingRequest) {
    }

    /** {@link #unreadSummaryOf} 的结果投影（契约 {@code DmUnreadSummary}）。 */
    record UnreadSummary(long totalUnread, long pendingRequests, long unreadConversations) {
    }

    /**
     * 我在某会话发出的消息的已读聚合（V125，已读回执详情）。
     *
     * @param latestReadAt 我发的、对方已读的最新一条的 read_at；无已读消息为 null
     * @param readCount    我发的、对方已读、未撤回的消息数
     * @param unreadCount  我发的、对方尚未读、未撤回的消息数
     */
    record ReadStateAggregate(Instant latestReadAt, long readCount, long unreadCount, PublicId readThrough) {
    }

    /**
     * 我发的消息的已读聚合（V125）：1:1 会话里 read_at 是对方置位的，所以
     * {@code senderId == me && read_at IS NOT NULL} 即"对方已读我的消息"。撤回消息不计入。
     */
    ReadStateAggregate readStateOfMine(PublicId conversationId, PublicId senderId);
}
