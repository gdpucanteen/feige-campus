package com.feige.v2.platform.jobs;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.DurableJobRepository;

/**
 * 任务执行器：批次、游标、租约、超时、重试、人工介入的统一入口。
 *
 * <p>处理器必须自身可重入（游标 + businessKey）；执行器不实现超时打断，只让租约到期后被其它
 * worker 接管，所以一次执行可能被重复投递 —— 幂等由任务自身的游标语义承担。
 */
public final class DurableJobRunner {

    /**
     * 一次执行的产出。
     *
     * @param cursor   推进后的游标，由处理器决定（执行器不猜业务排序键）
     * @param finished true 表示该任务已彻底完成，可以结单
     */
    public record Progress(int rows, String cursor, boolean finished) {

        public static Progress done() {
            return new Progress(0, null, true);
        }

        public static Progress done(int rows) {
            return new Progress(rows, null, true);
        }

        public static Progress more(int rows, String cursor) {
            return new Progress(rows, cursor, false);
        }
    }

    public interface JobHandler {
        Progress run(DurableJob job) throws Exception;
    }

    public record BatchResult(String jobType, int claimed, int succeeded, int progressing, int retrying,
                             int failed, int blocked, int lost) {

        /** 告警阈值判定：FAILED 与 BLOCKED 都需要人工介入，不得静默。 */
        public boolean healthy() {
            return failed == 0 && blocked == 0 && lost == 0;
        }
    }

    private final DurableJobRepository jobs;
    private final TimeProvider time;
    private final Duration lease;
    private final Duration backoff;
    private V2Metrics metrics = V2Metrics.noop();

    public void setMetrics(V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public DurableJobRunner(DurableJobRepository jobs, TimeProvider time, Duration lease, Duration backoff) {
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.time = Objects.requireNonNull(time, "time");
        this.lease = Objects.requireNonNull(lease, "lease");
        this.backoff = Objects.requireNonNull(backoff, "backoff");
    }

    public BatchResult runBatch(String jobType, String workerId, int limit, JobHandler handler) {
        Instant now = time.now();
        List<DurableJob> claimed = jobs.claimDue(jobType, workerId, now, limit, lease);
        int succeeded = 0;
        int progressing = 0;
        int retrying = 0;
        int failed = 0;
        int blocked = 0;
        int lost = 0;
        for (DurableJob job : claimed) {
            long heldVersion = job.version();
            Instant startedAt = time.now();
            try {
                Progress progress = handler.run(job);
                if (progress.finished()) {
                    job.succeed(time.now());
                    succeeded++;
                } else {
                    job.progressed(progress.cursor(), time.now());
                    progressing++;
                }
            } catch (DeferUntil ex) {
                job.progressed(job.cursor(), ex.resumeAt());
                progressing++;
            } catch (NeedsHumanIntervention ex) {
                job.block(time.now(), ex.getMessage());
                blocked++;
            } catch (Exception ex) {
                job.fail(time.now(), ex, backoff);
                if (job.state() == DurableJob.State.FAILED) {
                    failed++;
                } else {
                    retrying++;
                }
            }
            metrics.durableJobDuration(job.jobType(), Duration.between(startedAt, time.now()));
            if (!jobs.update(job, heldVersion)) {
                lost++;
            }
        }
        return new BatchResult(jobType, claimed.size(), succeeded, progressing, retrying, failed, blocked, lost);
    }

    /** 业务窗口尚未开放时延后同一任务，保留游标和失败重试预算。 */
    public static final class DeferUntil extends RuntimeException {
        private final Instant resumeAt;

        public DeferUntil(Instant resumeAt) {
            super("任务延后至 " + resumeAt);
            this.resumeAt = Objects.requireNonNull(resumeAt, "resumeAt");
        }

        public Instant resumeAt() {
            return resumeAt;
        }
    }

    /** 任务无法自动收敛（对账差异、渠道凭据失效）：BLOCKED + 告警，不得进入下一次重试。 */
    public static class NeedsHumanIntervention extends RuntimeException {
        public NeedsHumanIntervention(String message) {
            super(message);
        }

        public NeedsHumanIntervention(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
