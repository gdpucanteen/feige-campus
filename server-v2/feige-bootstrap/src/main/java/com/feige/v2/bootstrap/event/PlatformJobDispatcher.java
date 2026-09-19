package com.feige.v2.bootstrap.event;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.platform.jobs.DurableJobRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 平台任务分发循环：对<b>已登记业务处理器</b>的 job_type 逐类调
 * {@link DurableJobRunner#runBatch}。
 *
 * <p>与 {@link MoneyJobDispatcher} 同一条纪律：<b>没有处理器的类型不领取</b>——
 * 领进来就地结单会把真实差异洗成 SUCCEEDED，留在队列里反而可数、可告警。
 * 处理器清单由装配处传入（每个条目 = 一个有真实用例出口的任务类型），本类不猜。
 * 未登记但已知的排产类型（media.transcode 等，执行出口随 Task 10 落地）在构造时打一条
 * WARN，让"哪类任务还无人消费"在启动日志里一眼可见。
 *
 * <p>单类失败不影响其它类（数据库抖动降级为 ERROR 日志）：一个坏类型不得卡死整个队列。
 * 被领到却没回填的行停在 RUNNING，租约到期后被接管，重复执行由任务自身的 businessKey
 * 幂等承担。
 */
public final class PlatformJobDispatcher {

    private static final Logger log = LoggerFactory.getLogger(PlatformJobDispatcher.class);

    private final DurableJobRunner runner;
    private final String workerId;
    private final int batchSize;
    private final Map<String, DurableJobRunner.JobHandler> handlers;
    private final List<String> handlerOrder = new ArrayList<>();

    public PlatformJobDispatcher(DurableJobRunner runner, String workerId, int batchSize,
                                 Map<String, DurableJobRunner.JobHandler> handlers,
                                 List<String> knownButUnhandledTypes) {
        this.runner = Objects.requireNonNull(runner, "runner");
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("平台任务 workerId 不能为空：多副本租约互斥依赖它");
        }
        this.workerId = workerId;
        if (batchSize < 1) {
            throw new IllegalArgumentException("平台任务 batch-size 必须 >= 1");
        }
        this.batchSize = batchSize;
        this.handlers = Map.copyOf(Objects.requireNonNull(handlers, "handlers"));
        this.handlerOrder.addAll(handlers.keySet());
        java.util.Collections.sort(this.handlerOrder);
        if (!knownButUnhandledTypes.isEmpty()) {
            log.warn("平台任务类型 {} 有排产路径但没有业务处理器，worker 不领取（留在 durable_job 队列里可见）："
                    + "补齐对应用例前不要指望它们自动推进", knownButUnhandledTypes);
        }
    }

    /** 租约署名：日志与 {@code durable_job.lease_owner} 里的同一个值。 */
    public String workerId() {
        return workerId;
    }

    @Scheduled(fixedDelayString = "${feige.v2.events.jobs.poll-interval:1s}")
    public void drainDueJobs() {
        for (String jobType : handlerOrder) {
            try {
                DurableJobRunner.BatchResult result =
                        runner.runBatch(jobType, workerId, batchSize, handlers.get(jobType));
                if (result.claimed() > 0) {
                    log.info("平台任务批次完成 workerId={} type={} claimed={} succeeded={} progressing={} "
                                    + "retrying={} failed={} blocked={} lost={}",
                            workerId, result.jobType(), result.claimed(), result.succeeded(),
                            result.progressing(), result.retrying(), result.failed(), result.blocked(),
                            result.lost());
                }
                if (!result.healthy()) {
                    log.warn("平台任务批次出现需要人工介入的终态 type={} failed={} blocked={} lost={}",
                            result.jobType(), result.failed(), result.blocked(), result.lost());
                }
            } catch (RuntimeException ex) {
                log.error("平台任务批次失败 workerId={} type={}：已领取的行保持 RUNNING，租约到期后被接管",
                        workerId, jobType, ex);
            }
        }
    }
}
