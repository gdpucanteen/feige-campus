package com.feige.v2.social.port;

import java.time.Instant;
import java.util.List;

import com.feige.v2.kernel.id.PublicId;

/**
 * Read-only admin projection boundary for direct messages.
 *
 * <p>Implementations must check the trusted tenant before reading a conversation. Destroyed
 * messages are represented by metadata only; their body and attachment identifiers must never
 * be materialized or decrypted.
 */
public interface DirectMessageAdminReadPort {
    List<Message> pageOf(long tenantId, PublicId conversationId, int limit);

    /**
     * {@code senderId} 是发送者用户 ID（{@code direct_message.sender_id}）：管理端"谁发了什么给谁"
     * 的归属格。销毁的消息仍然带它——销毁只封正文与附件（见类注释），发送者属于会话事实。
     */
    record Message(PublicId id, PublicId senderId, String body, Instant sentAt, Instant readAt,
                   String contentState, boolean attachmentPresent, Instant destroyedAt) {
    }
}