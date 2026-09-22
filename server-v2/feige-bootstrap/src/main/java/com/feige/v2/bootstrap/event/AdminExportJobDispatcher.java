package com.feige.v2.bootstrap.event;

import com.feige.v2.platform.operation.AdminExportJobWorker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 管理端导出 worker 的调度壳：驱动 {@link AdminExportJobWorker} 的三件事——
 * 执行到期的 QUEUED 任务、回收陈旧 RUNNING（worker 崩溃恢复）、把下载地址过期的任务转 EXPIRED。
 *
 * <p>与 {@link PlatformJobDispatcher} 同一条纪律：循环只做时钟，状态机与幂等在 worker 与
 * 仓储的 CAS 里（多副本同时跑本循环，同一任务只有一个 CAS 赢家）。单个任务失败不影响
 * 其它任务，也不打断回收与过期扫描。
 */
public final class AdminExportJobDispatcher {

    private static final Logger log = LoggerFactory.getLogger(AdminExportJobDispatcher.class);

    private final AdminExportJobWorker worker;
    private final String workerId;
    private final int batchSize;

    public AdminExportJobDispatcher(AdminExportJobWorker worker, String workerId, int batchSize) {
        this.worker = worker;
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("导出 workerId 不能为空：多副本占有关依赖它");
        }
        this.workerId = workerId.trim();
        if (batchSize < 1) {
            throw new IllegalArgumentException("导出 batch-size 必须 >= 1");
        }
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${feige.v2.admin.export.poll-interval:5s}")
    public void drain() {
        AdminExportJobWorker.BatchSummary summary;
        try {
            summary = worker.runDueBatch(workerId, batchSize);
        } catch (RuntimeException ex) {
            log.error("导出任务批次失败 workerId={}", workerId, ex);
            return;
        }
        if (summary.claimed() > 0 && (summary.succeeded() > 0 || summary.failed() > 0)) {
            log.info("导出任务批次完成 workerId={} claimed={} succeeded={} failed={}",
                    workerId, summary.claimed(), summary.succeeded(), summary.failed());
        }
        try {
            int requeued = worker.reclaimStale();
            if (requeued > 0) {
                log.warn("回收陈旧导出任务 workerId={} requeued={}（持有人在租约内未完成，重排队）",
                        workerId, requeued);
            }
        } catch (RuntimeException ex) {
            log.error("导出任务陈旧回收失败 workerId={}", workerId, ex);
        }
        try {
            int expired = worker.expireOverdue();
            if (expired > 0) {
                log.info("导出产物过期回收 workerId={} expired={}", workerId, expired);
            }
        } catch (RuntimeException ex) {
            log.error("导出任务过期扫描失败 workerId={}", workerId, ex);
        }
    }
}
