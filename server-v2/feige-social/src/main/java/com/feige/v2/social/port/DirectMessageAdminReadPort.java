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

    record Message(PublicId id, String body, Instant sentAt, Instant readAt,
                   String contentState, boolean attachmentPresent, Instant destroyedAt) {
    }
}