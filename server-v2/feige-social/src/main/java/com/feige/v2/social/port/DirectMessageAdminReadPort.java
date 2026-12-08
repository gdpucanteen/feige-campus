package com.feige.v2.social.port;

import java.time.Instant;
import java.util.List;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * Read-only admin projection boundary for direct messages.
 *
 * <p>Implementations must check the trusted tenant before reading a conversation. Destroyed
 * messages are represented by metadata only; their body and attachment identifiers must never
 * be materialized or decrypted.
 */
public interface DirectMessageAdminReadPort {
    /** Read exactly one message after a case has authorized access; tenant must be checked in SQL. */
    default java.util.Optional<Message> findById(long tenantId, PublicId messageId) {
        return java.util.Optional.empty();
    }

    CursorPage<Message> pageOf(long tenantId, PublicId conversationId, PublicId before, int limit);

    /** Messages explicitly attributed to this order; legacy/unattributed rows are excluded. */
    CursorPage<Message> pageOfOrder(long tenantId, PublicId orderId, PublicId conversationId,
                                    PublicId before, int limit);

    default List<Message> pageOf(long tenantId, PublicId conversationId, int limit) {
        return pageOf(tenantId, conversationId, null, limit).items();
    }

    /**
     * 只读消息元数据的有界最新页。实现不得选择或解密 body_ciphertext，也不得返回附件 ID。
     * 供不需要正文的 360 档案使用，避免为了展示状态而读取敏感正文。
     */
    List<Metadata> metadataPageOf(long tenantId, PublicId conversationId, int limit);

    /**
     * {@code senderId} 是发送者用户 ID（{@code direct_message.sender_id}）：管理端"谁发了什么给谁"
     * 的归属格。销毁的消息仍然带它——销毁只封正文与附件（见类注释），发送者属于会话事实。
     */
    record Message(PublicId id, PublicId senderId, String body, Instant sentAt, Instant readAt,
                   String contentState, boolean attachmentPresent, Instant destroyedAt) {
    }

    /** 无正文、无附件 ID 的安全档案投影。 */
    record Metadata(PublicId id, Instant sentAt, Instant readAt, String contentState,
                    boolean attachmentPresent, Instant destroyedAt) {
    }
}
