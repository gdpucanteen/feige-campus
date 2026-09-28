package com.feige.v2.platform.ai;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.search.SearchHit;

/**
 * 一次进行中的 AI 回合：持有流式句柄、已下发文本、RAG 候选与终态。
 *
 * <p>刻意把"是否拿到终止帧"作为一等状态（{@link #doneSeen()}），因为
 * 断流但看起来"有内容"是 V1 的扣费黑洞：正文已经吐给用户、供应商已经计费，
 * 但业务侧没记下失败也就没回补。这里没有终止帧一律按失败处理。
 *
 * <p>{@link #ragHits()} 保存的是**已通过策略判定**的可读命中项，回合成功时按此落
 * {@code ai_rag_citation}；被脱敏的条目早在服务层就被排除，不会出现在这里。
 */
public final class AiTurnSession {

    public enum Phase {
        /** 已扣费，尚未开始流式 */
        CHARGED,
        STREAMING,
        /** 收到 done 终止帧 */
        COMPLETED,
        /** 已判定失败（含自动回补完成） */
        FAILED
    }

    private final AiUsageRecord usage;
    private final AiGatewayPort.Turn turn;
    private final List<SearchHit> ragHits;
    private final PublicId conversationId;
    private final PublicId walletAccountId;
    private final ViewerAccess viewer;
    private final long tenantId;
    private final Instant startedAt;
    private final StringBuilder text = new StringBuilder();
    private Phase phase;
    private boolean doneSeen;
    private String failureReason;
    private int chunksDelivered;

    AiTurnSession(AiUsageRecord usage, AiGatewayPort.Turn turn, List<SearchHit> ragHits,
                  PublicId conversationId, PublicId walletAccountId, ViewerAccess viewer,
                  long tenantId, Instant startedAt) {
        this.usage = Objects.requireNonNull(usage, "usage");
        this.turn = turn;
        this.ragHits = ragHits == null ? List.of() : List.copyOf(ragHits);
        this.conversationId = Objects.requireNonNull(conversationId, "conversationId");
        this.walletAccountId = walletAccountId;
        this.viewer = viewer;
        this.tenantId = tenantId;
        this.startedAt = startedAt;
        this.phase = Phase.CHARGED;
    }

    /** 幂等重放命中的会话：不再打开供应商连接，也不重复落引用。 */
    static AiTurnSession replayed(AiUsageRecord usage, PublicId conversationId, ViewerAccess viewer,
                                 long tenantId) {
        return replayed(usage, conversationId, viewer, tenantId, List.of());
    }

    /**
     * Replayed turns may carry a fresh, policy-filtered RAG candidate list solely
     * to repair a citation write that was interrupted after the answer committed.
     * The provider is never opened again and the candidate list is never sent to
     * the model.
     */
    static AiTurnSession replayed(AiUsageRecord usage, PublicId conversationId, ViewerAccess viewer,
                                 long tenantId, List<SearchHit> ragHits) {
        return new AiTurnSession(usage, null, ragHits, conversationId, null, viewer, tenantId,
                usage.createdAt());
    }

    public AiUsageRecord usage() {
        return usage;
    }

    public AiGatewayPort.Turn turn() {
        return turn;
    }

    public List<SearchHit> ragHits() {
        return ragHits;
    }

    public PublicId conversationId() {
        return conversationId;
    }

    public PublicId walletAccountId() {
        return walletAccountId;
    }

    public ViewerAccess viewer() {
        return viewer;
    }

    public long tenantId() {
        return tenantId;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Phase phase() {
        return phase;
    }

    public boolean replayed() {
        return turn == null;
    }

    public boolean doneSeen() {
        return doneSeen;
    }

    public boolean failed() {
        return phase == Phase.FAILED;
    }

    public boolean settled() {
        return phase == Phase.COMPLETED || phase == Phase.FAILED;
    }

    public String failureReason() {
        return failureReason;
    }

    public String accumulatedText() {
        return text.toString();
    }

    public int chunksDelivered() {
        return chunksDelivered;
    }

    void markStreaming() {
        if (phase == Phase.CHARGED) {
            phase = Phase.STREAMING;
        }
    }

    void append(String delta) {
        text.append(delta);
    }

    void counted() {
        chunksDelivered++;
    }

    void markDone() {
        this.doneSeen = true;
        this.phase = Phase.COMPLETED;
    }

    void markFailed(String reason) {
        this.doneSeen = true;
        this.failureReason = reason == null ? "unknown" : reason;
        this.phase = Phase.FAILED;
    }
}
