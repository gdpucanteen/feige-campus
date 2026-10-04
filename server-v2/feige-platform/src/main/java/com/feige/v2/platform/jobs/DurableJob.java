package com.feige.v2.platform.jobs;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * 持久任务：所有外部调用与批处理都必须任务化，取代 {@code afterCommit} 的进程内回调。
 *
 * <p>{@code businessKey} 唯一约束即任务幂等；游标（cursor）让大批次可以暂停/续跑。
 */
public final class DurableJob {

    public enum State {
        READY, RUNNING, RETRY, SUCCEEDED, FAILED, BLOCKED
    }

    private final String id;
    private final String jobType;
    private final String businessKey;
    private State state;
    private Instant runAfter;
    private int attempts;
    private final int maxAttempts;
    private String cursor;
    private String leaseOwner;
    private Instant leaseUntil;
    private final int timeoutSeconds;
    private String lastError;
    private Instant finishedAt;
    private long version;

    public DurableJob(String id, String jobType, String businessKey, State state, Instant runAfter,
                      int attempts, int maxAttempts, String cursor, int timeoutSeconds, long version) {
        this.id = Objects.requireNonNull(id, "id");
        this.jobType = Objects.requireNonNull(jobType, "jobType");
        this.businessKey = Objects.requireNonNull(businessKey, "businessKey");
        this.state = Objects.requireNonNull(state, "state");
        this.runAfter = Objects.requireNonNull(runAfter, "runAfter");
        this.attempts = attempts;
        this.maxAttempts = maxAttempts < 1 ? 8 : maxAttempts;
        this.cursor = cursor;
        this.timeoutSeconds = timeoutSeconds < 1 ? 60 : timeoutSeconds;
        this.version = version;
    }

    public static DurableJob schedule(String id, String jobType, String businessKey, Instant runAfter) {
        return new DurableJob(id, jobType, businessKey, State.READY, runAfter, 0, 8, null, 60, 1L);
    }

    public String id() {
        return id;
    }

    public String jobType() {
        return jobType;
    }

    public String businessKey() {
        return businessKey;
    }

    public State state() {
        return state;
    }

    public Instant runAfter() {
        return runAfter;
    }

    public int attempts() {
        return attempts;
    }

    public String cursor() {
        return cursor;
    }

    public String leaseOwner() {
        return leaseOwner;
    }

    public Instant leaseUntil() {
        return leaseUntil;
    }

    public int timeoutSeconds() {
        return timeoutSeconds;
    }

    public String lastError() {
        return lastError;
    }

    public Instant finishedAt() {
        return finishedAt;
    }

    public long version() {
        return version;
    }

    public boolean due(Instant now) {
        if (state == State.BLOCKED || state == State.FAILED || state == State.SUCCEEDED) {
            return false;
        }
        if (now.isBefore(runAfter)) {
            return false;
        }
        if (state == State.RUNNING) {
            return leaseUntil != null && !leaseUntil.isAfter(now);
        }
        return true;
    }

    public DurableJob claim(String workerId, Instant now, Duration lease) {
        if (!due(now)) {
            throw new V2Exception(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "任务 " + businessKey + " 不可抢占");
        }
        if (state == State.RUNNING) {
            // 租约到期接管（D-B26-006）：上一个持有者已死、执行结果未知——与 OutboxEvent.claim
            // 同一条纪律，只增加 attempts 供重试预算判断。不增的话，进程反复被硬杀（OOM）的
            // 任务会被无限接管，FAILED/BLOCKED 的预算永远不前进。
            this.attempts++;
        }
        this.state = State.RUNNING;
        this.leaseOwner = Objects.requireNonNull(workerId, "workerId");
        this.leaseUntil = now.plus(lease);
        this.version++;
        return this;
    }

    public DurableJob addWork(Duration extra) {
        this.runAfter = this.runAfter.plus(extra);
        return this;
    }

    /** 一批处理完但仍有余量：推进游标并保持 RUNNING 之外的可重入状态。 */
    public DurableJob progressed(String newCursor, Instant nextRun) {
        this.cursor = newCursor;
        this.runAfter = Objects.requireNonNull(nextRun, "nextRun");
        this.state = State.READY;
        this.leaseOwner = null;
        this.leaseUntil = null;
        this.version++;
        return this;
    }

    public DurableJob succeed(Instant now) {
        requireRunning();
        this.state = State.SUCCEEDED;
        this.finishedAt = now;
        this.leaseOwner = null;
        this.leaseUntil = null;
        this.version++;
        return this;
    }

    public DurableJob fail(Instant now, Throwable error, Duration backoff) {
        requireRunning();
        this.attempts++;
        this.lastError = error == null ? "unknown" : error.getClass().getSimpleName() + ": " + error.getMessage();
        this.leaseOwner = null;
        this.leaseUntil = null;
        this.runAfter = now.plus(backoff);
        this.state = attempts >= maxAttempts ? State.FAILED : State.RETRY;
        this.version++;
        return this;
    }

    /** 需要人工介入（如资金对账差异）：任务停在 BLOCKED，绝不静默继续。 */
    public DurableJob block(Instant now, String reason) {
        requireRunning();
        this.state = State.BLOCKED;
        this.lastError = reason;
        this.leaseOwner = null;
        this.leaseUntil = null;
        this.finishedAt = now;
        this.version++;
        return this;
    }

    public DurableJob resume(String operatorId) {
        if (state != State.BLOCKED && state != State.FAILED) {
            throw new V2Exception(ErrorCode.CONFLICT, "只有 BLOCKED/FAILED 可人工恢复");
        }
        if (operatorId == null || operatorId.isBlank()) {
            throw new V2Exception(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL, "任务恢复必须留操作者");
        }
        this.state = State.READY;
        this.attempts = 0;
        this.version++;
        return this;
    }

    private void requireRunning() {
        if (state != State.RUNNING) {
            throw new V2Exception(ErrorCode.CONFLICT, "任务未处于 RUNNING，当前 " + state);
        }
    }
}
