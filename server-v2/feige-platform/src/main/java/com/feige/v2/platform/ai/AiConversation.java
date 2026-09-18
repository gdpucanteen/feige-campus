package com.feige.v2.platform.ai;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code ai_conversation} 行（V7）。
 *
 * <p>列对应：{@code id / tenant_id / account_id / title / school_context / state / created_at / version}。
 *
 * <p>{@link #schoolContext()} 是"能否检索校内内容"的开关：关闭时 RAG 只能引用不受学校范围限制的
 * 公开内容。该收窄由 {@link com.feige.v2.platform.port.PolicyFilter#narrowedToUnscopedOnly()} 表达，
 * AI 侧不自行判断读者认证状态。
 */
public record AiConversation(
        PublicId id,
        long tenantId,
        PublicId accountId,
        String title,
        boolean schoolContext,
        String state,
        Instant createdAt,
        long version) {

    public static final String ACTIVE = "ACTIVE";
    public static final String ARCHIVED = "ARCHIVED";
    public static final String DELETED = "DELETED";

    public AiConversation {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(state, "state");
    }

    public static AiConversation open(PublicId id, long tenantId, PublicId accountId, String title,
                                     boolean schoolContext, Instant createdAt) {
        return new AiConversation(id, tenantId, accountId, title, schoolContext, ACTIVE, createdAt, 1L);
    }

    public boolean usable() {
        return ACTIVE.equals(state);
    }
}
