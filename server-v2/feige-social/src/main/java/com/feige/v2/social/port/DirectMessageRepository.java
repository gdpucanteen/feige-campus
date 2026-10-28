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
    List<DirectMessage> undeliveredFor(PublicId recipientId, int limit);

    /**
     * 指定会话内某参与者的未投递消息（按 ID 升序）：重连补发单会话时用，避免拉全用户所有会话的
     * 未投递消息再内存过滤（P4 性能优化）。语义同 {@link #undeliveredFor}，但 SQL 层直接
     * {@code conversation_id = ?} 收敛，不再 JOIN 会话表判断参与者。
     */
    List<DirectMessage> undeliveredInConversation(PublicId conversationId, PublicId recipientId, int limit);

    long unreadCount(PublicId conversationId, PublicId participantId, Instant lastReadAt);

    /** 批量置已读：位点推进与消息状态由同一条 UPDATE 完成，避免两次写之间出现"未读但已读位点已前进"。 */
    int markConversationRead(PublicId conversationId, PublicId readerId, Instant readAt);

    /**
     * 批量置已投递（IM 打磨 2026-10-24 R-2）：把该会话内"对方发的、尚未投递、未撤回"的消息
     * 一次置 delivered_at，与 {@link #markConversationRead} 同型（无版本谓词、只前进）。
     * delivered_at 是离线补发的真源（{@link #undeliveredFor}/{@link #undeliveredInConversation}
     * 均以 IS NULL 判定）——本地投递成功即落库；此前从不持久化，所有消息永远"未投递"，
     * 一旦补发接线就会全量重推。
     */
    int markConversationDelivered(PublicId conversationId, PublicId recipientId, Instant deliveredAt);

    /**
     * 会话内某发送方已发出的消息数（含撤回、不含已销毁）：陌生消息请求态的 3 条硬闸计数
     * （{@code ErrorCode.DM_REQUEST_LIMIT}）。撤回不释放名额（Threads 口径：已发出的请求不因
     * 撤回返还，防止骚扰者撤回重发绕过限制）；90 天销毁的消息历史事实已清除才不计入。
     */
    long countActiveBySender(PublicId conversationId, PublicId senderId);

    /** 会话最新一条消息（列表预览用，按 ID 倒序取一；无消息为 empty）。 */
    Optional<DirectMessage> latestFor(PublicId conversationId);

    /**
     * 会话内消息搜索（V113）：按 {@code body_search}（小写归一化正文副本）做 LIKE '%keyword%'，
     * 按 ID 倒序（最新优先），游标语义与 {@link #pageOf} 一致（{@code id < cursor} 取更早一页）。
     * 实现方必须按 {@code conversation_id} 收敛后再过滤；撤回/销毁的消息不参与搜索（与列表口径一致）。
     *
     * @param keyword 归一化后（小写、去首尾空白）的关键词；调用方保证非空
     */
    CursorPage<DirectMessage> searchInConversation(PublicId conversationId, String keyword, String cursor, int limit);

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

    /** {@link #unreadSummaryOf} 的结果投影（契约 {@code DmUnreadSummary}）。 */
    record UnreadSummary(long totalUnread, long pendingRequests) {
    }

    /**
     * 我在某会话发出的消息的已读聚合（V125，已读回执详情）。
     *
     * @param latestReadAt 我发的、对方已读的最新一条的 read_at；无已读消息为 null
     * @param readCount    我发的、对方已读、未撤回的消息数
     * @param unreadCount  我发的、对方尚未读、未撤回的消息数
     */
    record ReadStateAggregate(Instant latestReadAt, long readCount, long unreadCount) {
    }

    /**
     * 我发的消息的已读聚合（V125）：1:1 会话里 read_at 是对方置位的，所以
     * {@code senderId == me && read_at IS NOT NULL} 即"对方已读我的消息"。撤回消息不计入。
     */
    ReadStateAggregate readStateOfMine(PublicId conversationId, PublicId senderId);
}
