package com.feige.v2.bootstrap.event;

import com.feige.v2.platform.push.AdminPushTaskWorker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 运营推送 worker 的调度壳：驱动 {@link AdminPushTaskWorker} 两件事——
 * 执行到期的 PENDING 任务、回收崩溃遗留的 RUNNING（按租约陈旧重排队）。
 *
 * <p>与 {@link AdminExportJobDispatcher} 同一条纪律：循环只做时钟，状态机与幂等在
 * worker 与仓储 CAS 里（多副本同时跑本循环，同一任务只有一个 CAS 赢家）。
 */
public final class AdminPushTaskDispatcher {

    private static final Logger log = LoggerFactory.getLogger(AdminPushTaskDispatcher.class);

    private final AdminPushTaskWorker worker;
    private final String workerId;
    private final int batchSize;

    public AdminPushTaskDispatcher(AdminPushTaskWorker worker, String workerId, int batchSize) {
        this.worker = worker;
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("推送 workerId 不能为空：多副本占有关依赖它");
        }
        this.workerId = workerId.trim();
        if (batchSize < 1) {
            throw new IllegalArgumentException("推送 batch-size 必须 >= 1");
        }
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${feige.v2.admin.push.poll-interval:5s}")
    public void drain() {
        try {
            var summary = worker.runDueBatch(workerId, batchSize);
            if (summary.claimed() > 0) {
                log.info("运营推送批次完成 workerId={} claimed={} succeeded={} failed={}",
                        workerId, summary.claimed(), summary.succeeded(), summary.failed());
            }
        } catch (RuntimeException ex) {
            log.error("运营推送批次失败 workerId={}", workerId, ex);
        }
        try {
            int requeued = worker.reclaimStale();
            if (requeued > 0) {
                log.warn("回收陈旧推送任务 workerId={} requeued={}（持有人在租约内未完成，重排队）",
                        workerId, requeued);
            }
        } catch (RuntimeException ex) {
            log.error("运营推送陈旧回收失败 workerId={}", workerId, ex);
        }
    }
}
