package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code feedback_ticket} 行（V7；V36 起补 reply/replied_at/idempotency_key 三格）。
 *
 * <p>列对应：{@code id / tenant_id / account_id / kind / detail_ciphertext / contact_ciphertext /
 * reply_ciphertext / replied_at / state / handler_id / created_at / closed_at / version}。
 *
 * <p>联系方式是密文列：{@link #contact()} 只允许在处理动作内部使用，
 * {@link #redacted()} 是列表/导出用的安全视图。{@code reply} 同为密文列，但它是
 * <b>要回显给用户的事实</b>（V36 落库前契约的 reply 一直没有落点），所以
 * {@link #redacted()} 保留它、只抹联系方式。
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
        PublicId handlerId,
        Instant createdAt,
        Instant closedAt,
        long version) {

    public static final String OPEN = "OPEN";
    public static final String HANDLING = "HANDLING";
    public static final String CLOSED = "CLOSED";

    public FeedbackTicket {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(state, "state");
        if (detail == null || detail.isBlank()) {
            throw new IllegalArgumentException("反馈正文不能为空");
        }
    }

    public static FeedbackTicket open(PublicId id, long tenantId, PublicId accountId, String kind, String detail,
                                      String contact, Instant createdAt) {
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, contact, null, null, OPEN, null,
                createdAt, null, 1L);
    }

    /** 状态机：OPEN → HANDLING → CLOSED，不允许跳过或回退。 */
    public FeedbackTicket startHandling(PublicId handler, Instant now) {
        return startHandling(handler, now, null);
    }

    /**
     * 受理并可选地携带回复文本。{@code replyText} 为空白时按"只受理不回复"处理，
     * 不产生一条"回复了空字符串"的假事实；非空时 {@code repliedAt} 固化为本次动作时刻。
     */
    public FeedbackTicket startHandling(PublicId handler, Instant now, String replyText) {
        if (!OPEN.equals(state)) {
            throw new IllegalStateException("只有 OPEN 可以受理，当前 " + state);
        }
        boolean replied = replyText != null && !replyText.isBlank();
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, contact,
                replied ? replyText.trim() : null, replied ? now : null,
                HANDLING, handler, createdAt, null, version + 1);
    }

    public FeedbackTicket close(PublicId handler, Instant now) {
        return close(handler, now, null);
    }

    /**
     * 结单并可选地补充回复文本。{@code replyText} 为空白时<b>保留</b>既有回复
     * （结单不该抹掉受理阶段已经写下的答复），非空时覆盖并刷新 {@code repliedAt}。
     */
    public FeedbackTicket close(PublicId handler, Instant now, String replyText) {
        if (!HANDLING.equals(state)) {
            throw new IllegalStateException("只有 HANDLING 可以结单，当前 " + state);
        }
        boolean replied = replyText != null && !replyText.isBlank();
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, contact,
                replied ? replyText.trim() : this.reply,
                replied ? now : this.repliedAt,
                CLOSED, handler, createdAt, now, version + 1);
    }

    /** 列表/导出安全视图：抹掉联系方式；reply 是要回显给用户的事实，保留。 */
    public FeedbackTicket redacted() {
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, null, reply, repliedAt, state,
                handlerId, createdAt, closedAt, version);
    }

    public boolean closed() {
        return CLOSED.equals(state);
    }
}
