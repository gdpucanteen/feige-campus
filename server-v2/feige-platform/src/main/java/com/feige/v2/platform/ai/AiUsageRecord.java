package com.feige.v2.platform.ai;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * {@code ai_usage_record} 行（V7）：一个 AI 回合唯一的计量与计费事实。
 *
 * <p>列对应：{@code id / tenant_id / account_id / provider / model / prompt_tokens / completion_tokens /
 * charged_minor / currency / state / business_event_id / failure_reason / created_at /
 * conversation_id(V24) / message_id(V24)}，
 * 且 {@code UNIQUE KEY uk_ai_usage_event (business_event_id)}。
 *
 * <p>状态机（表注释："失败必须自动回补，回补走账本 SettlementCommand"）：
 * <pre>
 *   CHARGED ──失败──▶ REFUND_PENDING ──回补成功──▶ FAILED_REFUNDED
 *      └────────────────失败直接回补成功──────────▶ FAILED_REFUNDED
 * </pre>
 * 回补只能从非终态进入 {@code FAILED_REFUNDED}，且更新带 version CAS，
 * 所以"重放两次失败"不会产生第二次回补。
 */
public record AiUsageRecord(
        PublicId id,
        long tenantId,
        PublicId accountId,
        String provider,
        String model,
        int promptTokens,
        int completionTokens,
        long chargedMinor,
        String currency,
        String state,
        String businessEventId,
        String failureReason,
        Instant createdAt,
        Instant lastActivityAt,
        long version,
        PublicId conversationId,
        PublicId messageId,
        PublicId walletAccountId,
        String requestFingerprint) {

    public static final String CHARGED = "CHARGED";
    public static final String PENDING_CHARGE = "PENDING_CHARGE";
    public static final String CHARGE_REJECTED = "CHARGE_REJECTED";
    public static final String REFUND_PENDING = "REFUND_PENDING";
    public static final String FAILED_REFUNDED = "FAILED_REFUNDED";

    /**
     * Compatibility constructor for facts written before the recovery lease column existed.
     * Existing callers treat creation as the first activity timestamp.
     */
    public AiUsageRecord(PublicId id, long tenantId, PublicId accountId, String provider, String model,
                         int promptTokens, int completionTokens, long chargedMinor, String currency,
                         String state, String businessEventId, String failureReason, Instant createdAt,
                         long version, PublicId conversationId, PublicId messageId, PublicId walletAccountId,
                         String requestFingerprint) {
        this(id, tenantId, accountId, provider, model, promptTokens, completionTokens, chargedMinor, currency,
                state, businessEventId, failureReason, createdAt, createdAt, version, conversationId, messageId,
                walletAccountId, requestFingerprint);
    }

    public AiUsageRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(lastActivityAt, "lastActivityAt");
        if (businessEventId == null || businessEventId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("AI 计量事实必须携带幂等键 business_event_id");
        }
        if (chargedMinor < 0 || promptTokens < 0 || completionTokens < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("AI 计量值不得为负");
        }
    }

    public static AiUsageRecord charged(PublicId id, long tenantId, PublicId accountId, String provider,
                                        String model, Money charged, String businessEventId, Instant at) {
        return charged(id, tenantId, accountId, provider, model, charged, null, businessEventId, at);
    }

    public static AiUsageRecord pendingCharge(PublicId id, long tenantId, PublicId accountId, String provider,
                                              String model, Money estimate, PublicId conversationId,
                                              String businessEventId, Instant at, PublicId walletAccountId,
                                              String requestFingerprint) {
        return new AiUsageRecord(id, tenantId, accountId, provider, model, 0, 0, estimate.minor(),
                estimate.currency(), PENDING_CHARGE, businessEventId, null, at, 1L, conversationId, null,
                Objects.requireNonNull(walletAccountId), Objects.requireNonNull(requestFingerprint));
    }

    public boolean pendingCharge() {
        return PENDING_CHARGE.equals(state);
    }

    public boolean chargeRejected() {
        return CHARGE_REJECTED.equals(state);
    }

    public AiUsageRecord markedChargeRejected() {
        if (!pendingCharge()) {
            throw ErrorCode.CONFLICT.of("Only a pending AI charge can be rejected");
        }
        return new AiUsageRecord(id, tenantId, accountId, provider, model, promptTokens, completionTokens,
                chargedMinor, currency, CHARGE_REJECTED, businessEventId, "charge_rejected", createdAt,
                lastActivityAt, version + 1, conversationId, messageId, walletAccountId, requestFingerprint);
    }

    public AiUsageRecord markedCharged() {
        if (!pendingCharge()) {
            throw ErrorCode.CONFLICT.of("只有待扣费 AI 回合可确认扣费，当前 " + state);
        }
        return new AiUsageRecord(id, tenantId, accountId, provider, model, promptTokens, completionTokens,
                chargedMinor, currency, CHARGED, businessEventId, failureReason, createdAt,
                lastActivityAt, version + 1, conversationId, messageId, walletAccountId, requestFingerprint);
    }

    /** V24: 带会话归属的计量事实（conversationId 支撑契约 AiUsageRecord.conversationId）。 */
    public static AiUsageRecord charged(PublicId id, long tenantId, PublicId accountId, String provider,
                                        String model, Money charged, PublicId conversationId,
                                        String businessEventId, Instant at) {
        return new AiUsageRecord(id, tenantId, accountId, provider, model, 0, 0, charged.minor(),
                charged.currency(), CHARGED, businessEventId, null, at, 1L, conversationId, null, null, null);
    }

    public boolean charged() {
        return CHARGED.equals(state);
    }

    public boolean refundPending() {
        return REFUND_PENDING.equals(state);
    }

    /** 已回补：终态，任何再次回补都必须被拒绝（幂等由状态 + CAS + 账本唯一键三重保证）。 */
    public boolean refunded() {
        return FAILED_REFUNDED.equals(state);
    }

    public boolean refundable() {
        return charged() || refundPending();
    }

    public Money chargedAmount() {
        return Money.ofMinor(chargedMinor, currency);
    }

    public AiUsageRecord withTokens(int prompt, int completion) {
        return new AiUsageRecord(id, tenantId, accountId, provider, model, prompt, completion, chargedMinor,
                currency, state, businessEventId, failureReason, createdAt, lastActivityAt, version + 1,
                conversationId, messageId, walletAccountId, requestFingerprint);
    }

    /** 实际用量与预估不符时的差额调整（正数补扣、负数退回）。 */
    public AiUsageRecord withCharged(Money amount) {
        return new AiUsageRecord(id, tenantId, accountId, provider, model, promptTokens, completionTokens,
                amount.minor(), amount.currency(), state, businessEventId, failureReason, createdAt,
                lastActivityAt, version + 1, conversationId, messageId, walletAccountId, requestFingerprint);
    }

    public AiUsageRecord markedRefundPending(String reason) {
        if (!charged()) {
            throw ErrorCode.CONFLICT.of("只有 CHARGED 可进入待回补，当前 " + state);
        }
        return new AiUsageRecord(id, tenantId, accountId, provider, model, promptTokens, completionTokens,
                chargedMinor, currency, REFUND_PENDING, businessEventId, reason, createdAt, lastActivityAt,
                version + 1, conversationId, messageId, walletAccountId, requestFingerprint);
    }

    public AiUsageRecord markedRefunded(String reason) {
        if (!refundable()) {
            throw ErrorCode.CONFLICT.of("回合已处于 " + state + "，不得重复回补");
        }
        return new AiUsageRecord(id, tenantId, accountId, provider, model, promptTokens, completionTokens,
                chargedMinor, currency, FAILED_REFUNDED, businessEventId, reason, createdAt, lastActivityAt,
                version + 1, conversationId, messageId, walletAccountId, requestFingerprint);
    }

    /** 回补幂等键：由扣费键派生，重放时同键，账本侧唯一键天然吸收重复。 */
    public String refundBusinessEventId() {
        return businessEventId + ":REFUND";
    }

    public String reconciliationBusinessEventId() {
        return businessEventId + ":RECONCILE";
    }

    public String overageBusinessEventId() {
        return businessEventId + ":OVERAGE";
    }

    /** V24: 回补归属会话（conversation_id 支撑契约 AiUsageRecord.conversationId）。 */
    public AiUsageRecord withConversation(PublicId conversation) {
        return new AiUsageRecord(id, tenantId, accountId, provider, model, promptTokens, completionTokens,
                chargedMinor, currency, state, businessEventId, failureReason, createdAt, lastActivityAt, version,
                conversation, messageId, walletAccountId, requestFingerprint);
    }

    /** V24: 回填 assistant 消息 id（completeTurn 落库 assistant 消息后回填）。 */
    public AiUsageRecord withMessage(PublicId messageId) {
        return new AiUsageRecord(id, tenantId, accountId, provider, model, promptTokens, completionTokens,
                chargedMinor, currency, state, businessEventId, failureReason, createdAt, lastActivityAt,
                version + 1, conversationId, messageId, walletAccountId, requestFingerprint);
    }

    /** Persisted lease heartbeat. The version bump is the recovery claim CAS. */
    public AiUsageRecord withActivityAt(Instant activityAt) {
        Objects.requireNonNull(activityAt, "activityAt");
        return new AiUsageRecord(id, tenantId, accountId, provider, model, promptTokens, completionTokens,
                chargedMinor, currency, state, businessEventId, failureReason, createdAt, activityAt,
                version + 1, conversationId, messageId, walletAccountId, requestFingerprint);
    }

    public int totalTokens() {
        return Math.addExact(promptTokens, completionTokens);
    }
}
