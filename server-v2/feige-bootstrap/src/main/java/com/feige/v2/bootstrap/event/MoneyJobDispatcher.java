package com.feige.v2.bootstrap.event;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.port.DurableJobPort.Kind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 资金任务分发循环：按 {@link MoneyDurableJobWorker#ownedKinds()} 逐类领取并执行。
 *
 * <p>与 {@link OutboxDispatcher} 同款刻意薄壳：批次、租约、退避、终态判定全在
 * {@link MoneyDurableJobWorker} 与它的仓储里，这里不复制任何一条规则，也不判定业务。
 *
 * <p><b>一种类型失败不影响其它类型</b>：单类抛出异常（通常是数据库抖动）时降级为 ERROR 日志后继续
 * 下一类——否则一个坏掉的类型会把整个资金队列卡死。被领到却没回填的行停在 RUNNING，
 * 租约到期后被重新接管，重复执行由用例自身的幂等键兜住；调度本身不能停。
 *
 * <p>类型顺序按 {@link Kind} 声明序固定，不按 {@code Set} 的迭代序：日志与测试断言要能预测先后。
 */
public final class MoneyJobDispatcher {

    private static final Logger log = LoggerFactory.getLogger(MoneyJobDispatcher.class);

    private final MoneyDurableJobWorker worker;
    private final String workerId;
    private final int batchSize;
    private final Duration lease;
    private final List<Kind> ownedInDeclarationOrder;

    public MoneyJobDispatcher(MoneyDurableJobWorker worker, String workerId, int batchSize, Duration lease) {
        this.worker = Objects.requireNonNull(worker, "worker");
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("资金任务 workerId 不能为空：多副本租约互斥依赖它");
        }
        this.workerId = workerId;
        if (batchSize < 1) {
            throw new IllegalArgumentException("资金任务 batch-size 必须 >= 1");
        }
        this.batchSize = batchSize;
        if (lease == null || lease.isNegative() || lease.isZero()) {
            throw new IllegalArgumentException("资金任务 lease 必须为正时长：它决定崩溃后多久能被接管");
        }
        this.lease = lease;
        this.ownedInDeclarationOrder = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            if (worker.ownedKinds().contains(kind)) {
                ownedInDeclarationOrder.add(kind);
            }
        }
        if (!worker.unownedKinds().isEmpty()) {
            log.warn("资金任务类型 {} 没有领域出口，worker 不领取（任务会留在 durable_job 队列里可见）："
                    + "补齐对应用例前不要指望它们自动推进", worker.unownedKinds());
        }
    }

    /** 租约署名：日志与 {@code durable_job.lease_owner} 里的同一个值，排障时按它定位副本。 */
    public String workerId() {
        return workerId;
    }

    @Scheduled(fixedDelayString = "${feige.v2.events.jobs.poll-interval:1s}")
    public void drainDueJobs() {
        for (Kind kind : ownedInDeclarationOrder) {
            try {
                MoneyDurableJobWorker.DrainOutcome outcome = worker.drain(kind, workerId, batchSize, lease);
                if (outcome.claimed() > 0) {
                    log.info("资金任务批次完成 workerId={} kind={} claimed={} succeeded={} retried={}",
                            workerId, kind, outcome.claimed(), outcome.succeeded(), outcome.retried());
                }
            } catch (RuntimeException ex) {
                log.error("资金任务批次失败 workerId={} kind={}：已领取的行保持 RUNNING，租约到期后被接管",
                        workerId, kind, ex);
            }
        }
    }
}
