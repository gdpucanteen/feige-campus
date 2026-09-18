package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code feedback_ticket} 行（V7）。
 *
 * <p>列对应：{@code id / tenant_id / account_id / kind / detail_ciphertext / contact_ciphertext /
 * state / handler_id / created_at / closed_at / version}。
 *
 * <p>联系方式是密文列：{@link #contact()} 只允许在处理动作内部使用，
 * {@link #redacted()} 是列表/导出用的安全视图。
 */
public record FeedbackTicket(
        PublicId id,
        long tenantId,
        PublicId accountId,
        String kind,
        String detail,
        String contact,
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
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, contact, OPEN, null, createdAt, null, 1L);
    }

    /** 状态机：OPEN → HANDLING → CLOSED，不允许跳过或回退。 */
    public FeedbackTicket startHandling(PublicId handler, Instant now) {
        if (!OPEN.equals(state)) {
            throw new IllegalStateException("只有 OPEN 可以受理，当前 " + state);
        }
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, contact, HANDLING, handler, createdAt,
                null, version + 1);
    }

    public FeedbackTicket close(PublicId handler, Instant now) {
        if (!HANDLING.equals(state)) {
            throw new IllegalStateException("只有 HANDLING 可以结单，当前 " + state);
        }
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, contact, CLOSED, handler, createdAt,
                now, version + 1);
    }

    /** 列表/导出安全视图：抹掉联系方式。 */
    public FeedbackTicket redacted() {
        return new FeedbackTicket(id, tenantId, accountId, kind, detail, null, state, handlerId, createdAt,
                closedAt, version);
    }

    public boolean closed() {
        return CLOSED.equals(state);
    }
}
