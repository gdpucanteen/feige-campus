package com.feige.v2.platform.ai;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code ai_conversation} 行（V7 + V24 scene/context 三列）。
 *
 * <p>列对应：{@code id / tenant_id / account_id / title / school_context / state / created_at / version /
 * scene(V24) / context_target_type(V24) / context_target_id(V24)}。
 *
 * <p>{@link #schoolContext()} 是"能否检索校内内容"的开关：关闭时 RAG 只能引用不受学校范围限制的
 * 公开内容。该收窄由 {@link com.feige.v2.platform.port.PolicyFilter#narrowedToUnscopedOnly()} 表达，
 * AI 侧不自行判断读者认证状态。
 *
 * <p>{@link #scene()} 取值域由交付层按契约枚举（SUMMARY/RAG_QA/SEARCH_EXPAND/MODERATION_ASSIST）校验；
 * {@code contextTargetType/Id} 当前版本只存事实——按目标类型收窄 RAG 的检索通道未实现，
 * 开会话用例会拒绝非 NONE 的绑定（fail-closed，不制造"以为限定了范围"的假事实）。
 */
public record AiConversation(
        PublicId id,
        long tenantId,
        PublicId accountId,
        String title,
        boolean schoolContext,
        String state,
        Instant createdAt,
        long version,
        String scene,
        String contextTargetType,
        PublicId contextTargetId) {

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
        return new AiConversation(id, tenantId, accountId, title, schoolContext, ACTIVE, createdAt, 1L,
                null, null, null);
    }

    /** V24: 带场景的开设（contextTarget 仅支持 NONE —— 绑定通道未实现前拒绝落地）。 */
    public static AiConversation open(PublicId id, long tenantId, PublicId accountId, String scene,
                                      String title, boolean schoolContext, Instant createdAt) {
        return new AiConversation(id, tenantId, accountId, title, schoolContext, ACTIVE, createdAt, 1L,
                scene, null, null);
    }

    public boolean usable() {
        return ACTIVE.equals(state);
    }
}
