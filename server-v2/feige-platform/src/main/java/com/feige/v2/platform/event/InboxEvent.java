package com.feige.v2.platform.event;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * Inbox 行：消费幂等的永久事实。
 *
 * <p>Redis TTL 到期后消息再次到达会被重复处理，因此幂等判定只能依赖本表；
 * 同一 eventId 出现不同 payloadHash 说明重放被篡改，必须拒绝并告警。
 */
public final class InboxEvent {

    public enum State {
        /** 已登记但业务未完成：崩溃在这里时重启必须重跑业务（业务侧自身幂等）。 */
        RECEIVED,
        PROCESSED,
        FAILED
    }

    private final String eventId;
    private final String consumerGroup;
    private final String eventType;
    private final String payloadHash;
    private final String aggregateType;
    private final String aggregateId;
    private State state;
    private int attempts;
    private Instant processedAt;
    private String resultSummary;

    public InboxEvent(String eventId, String consumerGroup, String eventType, String payloadHash,
                      String aggregateType, String aggregateId, State state, int attempts) {
        this.eventId = Objects.requireNonNull(eventId, "eventId");
        this.consumerGroup = Objects.requireNonNull(consumerGroup, "consumerGroup");
        this.eventType = Objects.requireNonNull(eventType, "eventType");
        this.payloadHash = Objects.requireNonNull(payloadHash, "payloadHash");
        this.aggregateType = Objects.requireNonNull(aggregateType, "aggregateType");
        this.aggregateId = Objects.requireNonNull(aggregateId, "aggregateId");
        this.state = Objects.requireNonNull(state, "state");
        this.attempts = attempts;
    }

    public static InboxEvent received(String eventId, String consumerGroup, String eventType, String payloadHash,
                                      String aggregateType, String aggregateId) {
        return new InboxEvent(eventId, consumerGroup, eventType, payloadHash, aggregateType, aggregateId,
                State.RECEIVED, 0);
    }

    public String eventId() {
        return eventId;
    }

    public String consumerGroup() {
        return consumerGroup;
    }

    public String eventType() {
        return eventType;
    }

    public String aggregateType() {
        return aggregateType;
    }

    public String aggregateId() {
        return aggregateId;
    }

    public String payloadHash() {
        return payloadHash;
    }

    public State state() {
        return state;
    }

    public int attempts() {
        return attempts;
    }

    public Instant processedAt() {
        return processedAt;
    }

    public String resultSummary() {
        return resultSummary;
    }

    public boolean alreadyProcessed() {
        return state == State.PROCESSED;
    }

    public void assertSamePayload(String incomingHash) {
        if (!payloadHash.equals(incomingHash)) {
            throw new V2Exception(ErrorCode.EVENT_ALREADY_CONSUMED,
                    "事件 " + eventId + " 重复到达但负载哈希不一致，疑似重放被篡改");
        }
    }

    public InboxEvent markProcessed(String summary, Instant now) {
        if (state == State.PROCESSED) {
            throw new V2Exception(ErrorCode.EVENT_ALREADY_CONSUMED, "事件已消费: " + eventId);
        }
        this.state = State.PROCESSED;
        this.processedAt = now;
        this.resultSummary = summary;
        return this;
    }

    public InboxEvent markFailed(Throwable error) {
        this.state = State.FAILED;
        this.attempts++;
        this.resultSummary = error == null ? "unknown" : error.getClass().getSimpleName();
        return this;
    }

    /** 失败后重试必须从 FAILED 回到 RECEIVED，保持"业务未完成"语义。 */
    public InboxEvent retry() {
        if (state != State.FAILED) {
            throw new V2Exception(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "只有 FAILED 可重试");
        }
        this.state = State.RECEIVED;
        return this;
    }
}
