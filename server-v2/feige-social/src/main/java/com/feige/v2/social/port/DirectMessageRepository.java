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
     * 会话内某发送方已发出的消息数（含撤回、不含已销毁）：陌生消息请求态的 3 条硬闸计数
     * （{@code ErrorCode.DM_REQUEST_LIMIT}）。撤回不释放名额（Threads 口径：已发出的请求不因
     * 撤回返还，防止骚扰者撤回重发绕过限制）；90 天销毁的消息历史事实已清除才不计入。
     */
    long countActiveBySender(PublicId conversationId, PublicId senderId);

    /** 会话最新一条消息（列表预览用，按 ID 倒序取一；无消息为 empty）。 */
    Optional<DirectMessage> latestFor(PublicId conversationId);
}
