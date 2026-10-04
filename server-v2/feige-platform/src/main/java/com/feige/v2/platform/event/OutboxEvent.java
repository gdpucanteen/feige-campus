package com.feige.v2.platform.event;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * Outbox 行：与业务事实同事务提交的投递凭证。
 *
 * <p>投递语义是 at-least-once；"只发生一次业务副作用"由消费侧 Inbox 的 eventId 唯一键保证，
 * 不是由这里保证。租约让多副本 worker 可以并行而不重复抢占，进程崩溃后租约到期自动可被接手。
 */
public final class OutboxEvent {

    private final String id;
    private final DomainEventEnvelope<?> envelope;
    private final String payloadHash;
    private final String queueName;
    private OutboxState state;
    private int attempts;
    private final int maxAttempts;
    private Instant nextRetryAt;
    private String leaseOwner;
    private Instant leaseUntil;
    private Instant publishedAt;
    private String lastError;
    private long version;

    public OutboxEvent(String id,
                       DomainEventEnvelope<?> envelope,
                       String payloadHash,
                       int maxAttempts,
                       Instant nextRetryAt,
                       long version) {
        this.id = Objects.requireNonNull(id, "id");
        this.envelope = Objects.requireNonNull(envelope, "envelope");
        this.payloadHash = Objects.requireNonNull(payloadHash, "payloadHash");
        this.queueName = envelope.kind().queueName();
        this.state = OutboxState.PENDING;
        this.attempts = 0;
        this.maxAttempts = maxAttempts < 1 ? 8 : maxAttempts;
        this.nextRetryAt = Objects.requireNonNull(nextRetryAt, "nextRetryAt");
        this.version = version;
    }

    /** 事务内新建：业务事实与本行必须同 commit，否则不允许出现在 outbox。 */
    public static OutboxEvent pending(DomainEventEnvelope<?> envelope, String payloadHash, Instant now) {
        return new OutboxEvent(envelope.eventId() + "@pending", envelope, payloadHash, 8, now, 1L);
    }

    public String id() {
        return id;
    }

    public DomainEventEnvelope<?> envelope() {
        return envelope;
    }

    public String eventId() {
        return envelope.eventId();
    }

    public String payloadHash() {
        return payloadHash;
    }

    public String queueName() {
        return queueName;
    }

    public OutboxState state() {
        return state;
    }

    public int attempts() {
        return attempts;
    }

    public Instant nextRetryAt() {
        return nextRetryAt;
    }

    public String leaseOwner() {
        return leaseOwner;
    }

    public Instant leaseUntil() {
        return leaseUntil;
    }

    public Instant publishedAt() {
        return publishedAt;
    }

    public String lastError() {
        return lastError;
    }

    public long version() {
        return version;
    }

    /**
     * 是否可被 worker 抢占：可抢占状态且到了退避时间，或 PUBLISHING 但租约已过期。
     *
     * <p>租约过期必须能被重新抢占，否则进程在"已发送未落终态"之间崩溃后，
     * 事件会永久卡在 PUBLISHING —— 那是不可接受的静默丢失。
     */
    public boolean due(Instant now) {
        boolean leaseFree = leaseUntil == null || !leaseUntil.isAfter(now);
        if (state == OutboxState.PUBLISHING) {
            return leaseFree;
        }
        return state.claimable() && !now.isBefore(nextRetryAt) && leaseFree;
    }

    public OutboxEvent claim(String workerId, Instant now, Duration lease) {
        if (workerId == null || workerId.isBlank()) {
            throw new V2Exception(ErrorCode.INTERNAL_ERROR, "workerId 不能为空");
        }
        if (!due(now)) {
            throw new V2Exception(ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                    "事件 " + eventId() + " 不可抢占（状态 " + state + "）");
        }
        if (state == OutboxState.PUBLISHING) {
            // 上一个持有者已死：结果未知，按"可能已发出"处理，只增加 attempts 供退避判断。
            this.attempts++;
        }
        this.state = OutboxState.PUBLISHING;
        this.leaseOwner = workerId;
        this.leaseUntil = now.plus(lease);
        this.version++;
        return this;
    }

    public OutboxEvent markPublished(String workerId, Instant now) {
        requireLease(workerId);
        if (state != OutboxState.PUBLISHING) {
            throw new V2Exception(ErrorCode.PAYMENT_STATE_TRANSITION_DENIED,
                    "只有 PUBLISHING 可标记已发布，当前 " + state);
        }
        this.state = OutboxState.PUBLISHED;
        this.publishedAt = now;
        this.leaseOwner = null;
        this.leaseUntil = null;
        this.version++;
        return this;
    }

    /**
     * 失败后按指数退避回到可抢占状态；超过重试预算进入 DEAD，必须人工重放。
     *
     * <p>预算取自调用方按事件类别选择的 {@code policy}（D-B26-005：MONEY/TRADE 是 12 次，
     * 其余默认 8）——本行旧实现读的是仓储配置字段，导致类别化预算从不生效。
     */
    public OutboxEvent markFailed(String workerId, Instant now, Throwable error, RetryPolicy policy) {
        requireLease(workerId);
        this.attempts++;
        this.lastError = error == null ? "unknown" : error.getClass().getSimpleName() + ": " + error.getMessage();
        this.leaseOwner = null;
        this.leaseUntil = null;
        this.state = attempts >= policy.maxAttempts() ? OutboxState.DEAD : OutboxState.FAILED;
        this.nextRetryAt = state == OutboxState.DEAD ? now : now.plus(policy.backoff(attempts));
        this.version++;
        return this;
    }

    /** 不可重试的失败（负载非法、路由不存在）直接进死信，不做无意义退避。 */
    public OutboxEvent markRejected(String workerId, Instant now, Throwable error) {
        requireLease(workerId);
        this.attempts++;
        this.lastError = error == null ? "unknown" : error.getClass().getSimpleName() + ": " + error.getMessage();
        this.leaseOwner = null;
        this.leaseUntil = null;
        this.state = OutboxState.DEAD;
        this.nextRetryAt = now;
        this.version++;
        return this;
    }

    /** 租约过期回收：不增加 attempts，因为投递结果未知（可能已发出但未确认）。 */
    public OutboxEvent reclaimExpiredLease(Instant now) {
        if (state != OutboxState.PUBLISHING || leaseUntil == null || leaseUntil.isAfter(now)) {
            throw new V2Exception(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "租约未过期，不能回收");
        }
        this.state = OutboxState.FAILED;
        this.leaseOwner = null;
        this.leaseUntil = null;
        this.nextRetryAt = now;
        this.version++;
        return this;
    }

    private void requireLease(String workerId) {
        if (state != OutboxState.PUBLISHING || !Objects.equals(leaseOwner, workerId)) {
            throw new V2Exception(ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                    "事件 " + eventId() + " 未被 " + workerId + " 持有");
        }
    }

    /**
     * 仓储重装配专用：把从数据库读出的行状态灌回聚合，业务代码不得调用。
     *
     * <p>之所以不开一堆 setter：聚合内部状态只允许通过迁移方法变化，
     * 唯一的例外是从存储加载，因此这里做成一次性整体赋值。
     */
    public OutboxEvent restoreFrom(OutboxState restoredState, int restoredAttempts, String restoredLeaseOwner,
                                   Instant restoredLeaseUntil, Instant restoredPublishedAt, String restoredLastError) {
        this.state = Objects.requireNonNull(restoredState, "restoredState");
        this.attempts = restoredAttempts;
        this.leaseOwner = restoredLeaseOwner;
        this.leaseUntil = restoredLeaseUntil;
        this.publishedAt = restoredPublishedAt;
        this.lastError = restoredLastError;
        return this;
    }
}
