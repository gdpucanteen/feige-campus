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

    /** 按时间升序取会话消息（游标为已读位点，保证补发顺序稳定）。 */
    CursorPage<DirectMessage> pageOf(PublicId conversationId, Instant after, String cursor, int limit);

    /** 未投递（离线）消息：实现方按 recipient + delivered_at is null 检索。 */
    List<DirectMessage> undeliveredFor(PublicId recipientId, int limit);

    long unreadCount(PublicId conversationId, PublicId participantId, Instant lastReadAt);

    /** 批量置已读：位点推进与消息状态由同一条 UPDATE 完成，避免两次写之间出现"未读但已读位点已前进"。 */
    int markConversationRead(PublicId conversationId, PublicId readerId, Instant readAt);
}
