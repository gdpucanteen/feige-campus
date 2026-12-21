package com.feige.v2.platform.event;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * 死信条目。资金与交易类（durable）事件的死信必须人工授权后才能重放（{@link #requestReplay}），
 * 因为重放会真实影响余额与履约。
 */
public final class DeadLetterEntry {

    public enum State {
        OPEN, REPLAYING, RESOLVED, ABANDONED
    }

    private final String id;
    private final String sourceTable;
    private final String eventId;
    private final String eventType;
    private final String consumerGroup;
    private final byte[] payload;
    private final String errorClass;
    private final String errorMessage;
    private final int attempts;
    private final Instant firstFailedAt;
    private final boolean durableEvent;
    private State state;
    private String replayedBy;
    private Instant replayedAt;
    private long version;

    public DeadLetterEntry(String id, String sourceTable, String eventId, String eventType, String consumerGroup,
                           byte[] payload, String errorClass, String errorMessage, int attempts,
                           Instant firstFailedAt, boolean durableEvent, State state, long version) {
        this(id, sourceTable, eventId, eventType, consumerGroup, payload, errorClass, errorMessage,
                attempts, firstFailedAt, durableEvent, state, version, null, null);
    }

    /** 读路径全量恢复重载：含授权人与授权时刻（重放台账的审计字段）。 */
    public DeadLetterEntry(String id, String sourceTable, String eventId, String eventType, String consumerGroup,
                           byte[] payload, String errorClass, String errorMessage, int attempts,
                           Instant firstFailedAt, boolean durableEvent, State state, long version,
                           String replayedBy, Instant replayedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.sourceTable = Objects.requireNonNull(sourceTable, "sourceTable");
        this.eventId = Objects.requireNonNull(eventId, "eventId");
        this.eventType = Objects.requireNonNull(eventType, "eventType");
        this.consumerGroup = consumerGroup;
        this.payload = payload == null ? new byte[0] : payload.clone();
        this.errorClass = Objects.requireNonNull(errorClass, "errorClass");
        this.errorMessage = Objects.requireNonNull(errorMessage, "errorMessage");
        this.attempts = attempts;
        this.firstFailedAt = Objects.requireNonNull(firstFailedAt, "firstFailedAt");
        this.durableEvent = durableEvent;
        this.state = Objects.requireNonNull(state, "state");
        this.version = version;
        this.replayedBy = replayedBy;
        this.replayedAt = replayedAt;
    }

    public String id() {
        return id;
    }

    public String sourceTable() {
        return sourceTable;
    }

    public String eventId() {
        return eventId;
    }

    public String eventType() {
        return eventType;
    }

    public String consumerGroup() {
        return consumerGroup;
    }

    public byte[] payload() {
        return payload.clone();
    }

    public String errorClass() {
        return errorClass;
    }

    public String errorMessage() {
        return errorMessage;
    }

    public int attempts() {
        return attempts;
    }

    public Instant firstFailedAt() {
        return firstFailedAt;
    }

    public boolean durableEvent() {
        return durableEvent;
    }

    public State state() {
        return state;
    }

    public String replayedBy() {
        return replayedBy;
    }

    public Instant replayedAt() {
        return replayedAt;
    }

    public long version() {
        return version;
    }

    /**
     * @param approverId 资金事件重放的授权人；非资金事件可传 null
     */
    public DeadLetterEntry requestReplay(Instant now, String approverId) {
        if (state != State.OPEN) {
            throw new V2Exception(ErrorCode.CONFLICT, "死信不处于 OPEN，当前 " + state);
        }
        if (durableEvent && (approverId == null || approverId.isBlank())) {
            throw new V2Exception(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL,
                    "资金或交易事件重放必须人工授权: " + eventType);
        }
        this.state = State.REPLAYING;
        this.replayedBy = approverId;
        this.replayedAt = now;
        this.version++;
        return this;
    }

    public DeadLetterEntry resolve(Instant now) {
        if (state != State.REPLAYING) {
            throw new V2Exception(ErrorCode.CONFLICT, "只有 REPLAYING 可标记完成");
        }
        this.state = State.RESOLVED;
        this.version++;
        return this;
    }

    public DeadLetterEntry abandon(String reason, Instant now) {
        if (reason == null || reason.isBlank()) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "放弃死信必须写明原因");
        }
        if (state != State.OPEN) {
            throw new V2Exception(ErrorCode.CONFLICT, "死信不处于 OPEN，当前 " + state);
        }
        if (durableEvent) {
            throw new V2Exception(ErrorCode.LEDGER_IMBALANCE, "资金或交易事件不得放弃，只能补偿");
        }
        this.state = State.ABANDONED;
        this.replayedAt = Objects.requireNonNull(now, "now");
        this.version++;
        return this;
    }

    /**
     * 重放未成行（DLQ 里找不到原消息 / redrive 抛传输异常）：回退到 OPEN 继续等待人工处置。
     * 只有 REPLAYING 可回退；授权人与授权时刻一并清除——下一次授权重新记录，
     * 审计上"谁授权过"以最终成功的那次为准。
     */
    public DeadLetterEntry revertReplay() {
        if (state != State.REPLAYING) {
            throw new V2Exception(ErrorCode.CONFLICT, "只有 REPLAYING 可回退，当前 " + state);
        }
        this.state = State.OPEN;
        this.replayedBy = null;
        this.replayedAt = null;
        this.version++;
        return this;
    }
}
