package com.feige.v2.platform.ai;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code ai_message} 行（V7）。
 *
 * <p>列对应：{@code id / tenant_id / conversation_id / role / content_ciphertext / usage_record_id / created_at}。
 * 密文列由仓储负责加解密，本模型只承载明文（应用层内部），绝不进入日志。
 */
public record AiMessage(
        PublicId id,
        long tenantId,
        PublicId conversationId,
        String role,
        String content,
        PublicId usageRecordId,
        Instant createdAt) {

    public static final String ROLE_USER = "user";
    public static final String ROLE_ASSISTANT = "assistant";

    public AiMessage {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(role, "role");
        if (content == null) {
            throw new IllegalArgumentException("message content 不可为 null");
        }
    }
}
