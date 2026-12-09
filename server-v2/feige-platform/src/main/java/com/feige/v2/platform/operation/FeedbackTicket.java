package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@code feedback_ticket} 行（V7；V36 起补 reply/replied_at/idempotency_key 三格，
 * V166 起补结单结论 outcome）。
 *
 * <p>列对应：{@code id / tenant_id / account_id / kind / detail_ciphertext / contact_ciphertext /
 * reply_ciphertext / replied_at / state / outcome / handler_id / created_at / closed_at / version}。
 *
 * <p>联系方式是密文列：{@link #contact()} 只允许在处理动作内部使用，
 * {@link #redacted()} 是列表/导出用的安全视图。{@code reply} 同为密文列，但它是
 * <b>要回显给用户的事实</b>（V36 落库前契约的 reply 一直没有落点），所以
 * {@link #redacted()} 保留它、只抹联系方式。
 *
 * <p>{@code state} 是状态机（OPEN、HANDLING、CLOSED），{@code outcome} 是结单结论。
 * 两者分开：管理员选"已解决"还是"已驳回"不该被压成同一个 CLOSED；只有结单行有
 * outcome，OPEN/HANDLING 行为 null。
 */
public record FeedbackTicket(
        PublicId id,
        long tenantId,
        PublicId accountId,
        String kind,
        String detail,
        String contact,
        String reply,
        Instant repliedAt,
        String state,
        String outcome,
        PublicId handlerId,
        Instant createdAt,
        Instant closedAt,
        long version,
        Instant responseDeadline,
        Instant resolutionDeadline) {

    public FeedbackTicket(PublicId id, long tenantId, PublicId accountId, String kind, String detail,
                          String contact, String reply, Instant repliedAt, String state, String outcome,
                          PublicId handlerId, Instant createdAt, Instant closedAt, long version) {
        this(id, tenantId, accountId, kind, detail, contact, reply, repliedAt, state, outcome, handlerId,
                createdAt, closedAt, version, null, null);
    }

    public static final String OPEN = "OPEN";
    public static final String HANDLING = "HANDLING";
    public static final String CLOSED = "CLOSED";

    /** 结单结论：问题已解决 / 建议已采纳。 */
    public static final String OUTCOME_RESOLVED = "RESOLVED";
    /** 结单结论：不予处理 / 申诉驳回。 */
    public static final String OUTCOME_REJECTED = "REJECTED";

    public FeedbackTicket {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(state, "state");
        if (detail == null || detail.isBlank()) {
            throw new IllegalArgumentException("反馈正文不能为空");
        }
        if (!CLOSED.equals(state) && outcome != null) {
            throw new IllegalArgumentException("只有 CLOSED 工单可以有结单结论，当前 " + state);
        }
        if (outcome != null && !OUTCOME_RESOLVED.equals(outcome) && !OUTCOME_REJECTED.equals(outcome)) {
            throw new IllegalArgumentException("结单结论必须是 RESOLVED 或 REJECTED，收到 " + outcome);
        }
    }

    public static FeedbackTicket open(PublicId id, long tenantId, PublicId accountId, String kind, String detail,
                                      String contact, Instant createdAt) {
        return open(id, tenantId, accountId, kind, detail, contact, createdAt, null, null);
    }

    public static FeedbackTicket open(PublicId id, long tenantId, PublicId accountId, String kind, String detail,
                                      String contact, Instant createdAt, Instant responseDeadline,
                                      Instant resolutionDeadline) {
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, contact, null, null, OPEN, null, null,
                createdAt, null, 1L, responseDeadline, resolutionDeadline);
    }

    /** 无回复受理只能将 OPEN 推进到 HANDLING。 */
    public FeedbackTicket startHandling(PublicId handler, Instant now) {
        return startHandling(handler, now, null);
    }

    /**
     * 受理并可选地携带回复文本。{@code replyText} 为空白时按"只受理不回复"处理，
     * 不产生一条"回复了空字符串"的假事实；非空时 {@code repliedAt} 固化为本次动作时刻。
     * 已受理且尚未回复的工单可以补发首响，并保持 HANDLING。
     */
    public FeedbackTicket startHandling(PublicId handler, Instant now, String replyText) {
        boolean replied = replyText != null && !replyText.isBlank();
        boolean awaitingFirstReply = HANDLING.equals(state) && repliedAt == null;
        if (!OPEN.equals(state) && !(awaitingFirstReply && replied)) {
            throw ErrorCode.CONFLICT.of("当前工单已回复或不可受理");
        }
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, contact,
                replied ? replyText.trim() : null, replied ? now : null,
                HANDLING, null, handler, createdAt, null, version + 1, responseDeadline, resolutionDeadline);
    }

    public FeedbackTicket close(PublicId handler, Instant now) {
        return close(handler, now, null, OUTCOME_RESOLVED);
    }

    public FeedbackTicket close(PublicId handler, Instant now, String replyText) {
        return close(handler, now, replyText, OUTCOME_RESOLVED);
    }

    /**
     * 对开放或已受理工单结单并记录结论。{@code replyText} 为空白时<b>保留</b>既有回复
     * （结单不该抹掉受理阶段已经写下的答复），非空时覆盖并刷新 {@code repliedAt}。
     * {@code outcome} 空白时按"已解决"处理，非 RESOLVED/REJECTED 直接拒绝。
     */
    public FeedbackTicket close(PublicId handler, Instant now, String replyText, String outcome) {
        if (!OPEN.equals(state) && !HANDLING.equals(state)) {
            throw ErrorCode.CONFLICT.of("当前工单不可结案");
        }
        String normalized = outcome == null || outcome.isBlank() ? OUTCOME_RESOLVED : outcome.trim();
        if (!OUTCOME_RESOLVED.equals(normalized) && !OUTCOME_REJECTED.equals(normalized)) {
            throw new IllegalArgumentException("结单结论必须是 RESOLVED 或 REJECTED，收到 " + outcome);
        }
        boolean replied = replyText != null && !replyText.isBlank();
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, contact,
                replied ? replyText.trim() : this.reply,
                replied ? now : this.repliedAt,
                CLOSED, normalized, handler, createdAt, now, version + 1, responseDeadline, resolutionDeadline);
    }

    /** 列表/导出安全视图：抹掉联系方式；reply 是要回显给用户的事实，保留。 */
    public FeedbackTicket redacted() {
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, null, reply, repliedAt, state, outcome,
                handlerId, createdAt, closedAt, version, responseDeadline, resolutionDeadline);
    }

    public boolean closed() {
        return CLOSED.equals(state);
    }

    public boolean overdueAt(Instant now) {
        return !closed() && ((repliedAt == null && responseDeadline != null && !now.isBefore(responseDeadline))
                || (resolutionDeadline != null && !now.isBefore(resolutionDeadline)));
    }

    public FeedbackTicket assignTo(PublicId handler) {
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, contact, reply, repliedAt, state, outcome,
                handler, createdAt, closedAt, version + 1, responseDeadline, resolutionDeadline);
    }
}
