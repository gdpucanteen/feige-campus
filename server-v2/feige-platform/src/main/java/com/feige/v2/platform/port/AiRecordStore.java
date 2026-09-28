package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.ai.AiCitation;
import com.feige.v2.platform.ai.AiConversation;
import com.feige.v2.platform.ai.AiMessage;
import com.feige.v2.platform.ai.AiUsageRecord;

/**
 * AI 事实存储端口：对应 {@code ai_conversation / ai_message / ai_rag_citation / ai_usage_record} 四张表。
 *
 * <p>关键约束（V7__community_operation_course_ai.sql）：
 * <ul>
 *   <li>{@code ai_usage_record.business_event_id} 唯一 —— 一个回合只能有一条计量事实；</li>
 *   <li>{@code ai_usage_record.state} 迁移（CHARGED → FAILED_REFUNDED / REFUND_PENDING → FAILED_REFUNDED）
 *       必须以 version CAS 更新，重复回补因此天然不可能；</li>
 *   <li>{@code ai_rag_citation.policy_version} 非空 —— 引用生成时的策略版本必须可判定。</li>
 * </ul>
 */
public interface AiRecordStore {

    Optional<AiConversation> conversation(PublicId conversationId);

    boolean insertConversation(AiConversation conversation);

    boolean insertUsage(AiUsageRecord record);

    Optional<AiUsageRecord> usage(PublicId usageId);

    Optional<AiUsageRecord> usageByBusinessEventId(String businessEventId);

    /** @return false 表示版本冲突（已被其它重放处理），调用方必须放弃本次状态迁移 */
    boolean updateUsage(AiUsageRecord record, long expectedVersion);

    void appendMessage(AiMessage message);

    /**
     * Finds the assistant message durably associated with one usage record.
     *
     * <p>The lookup is deliberately keyed by the usage record rather than by a
     * caller-generated message id.  This closes the crash window between the
     * assistant insert and the usage-record link CAS: a retry can recover the
     * already persisted answer instead of charging or generating it again.
     */
    default Optional<AiMessage> messageByUsageRecordId(PublicId usageRecordId) {
        return Optional.empty();
    }

    List<AiMessage> messagesOf(PublicId conversationId, int limit);

    /** RAG 引用落库：同一条 message + content 只允许一条。 */
    boolean appendCitation(AiCitation citation);

    List<AiCitation> citationsOf(Collection<PublicId> messageIds);

    /** 学校上下文开关读取（{@code ai_conversation.school_context}）。 */
    default boolean schoolContextEnabled(PublicId conversationId) {
        return conversation(conversationId).map(AiConversation::schoolContext).orElse(false);
    }

    /**
     * V24: 按账号列用量（keyset 分页：{@code createdBefore + beforeId} 为上一页最后一行的
     * {@code created_at / id}）。{@code conversationId} 非空时追加会话过滤。
     * 结果按 {@code created_at DESC, id DESC} 排序，limit 上限由用例层钳制。
     */
    List<AiUsageRecord> usagesOfAccount(PublicId accountId, PublicId conversationId,
                                        Instant createdBefore, PublicId beforeId, int limit);

    /**
     * Returns usage facts whose durable activity lease has expired and which still need recovery.
     * Implementations backed by a durable store must override this method; the empty default keeps
     * in-memory adapters fail-closed until they explicitly opt into recovery.
     */
    default List<AiUsageRecord> staleUsages(Instant cutoff, int limit) {
        return List.of();
    }

    /** V24: 批量取会话（用量视图回显 scene 用，避免 N+1 逐条回查）。 */
    List<AiConversation> conversationsOf(Collection<PublicId> conversationIds);
}
