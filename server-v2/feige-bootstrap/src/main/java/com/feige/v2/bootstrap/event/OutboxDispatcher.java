package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.feige.v2.platform.event.OutboxPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Outbox 分发循环（附录B Task 6 的 worker 落地）：轮询 → 经 {@link OutboxPublisher} 投递 → 标记终态。
 *
 * <p>它刻意只是编排：租约抢占、退避、死信、版本 CAS 全在 {@link OutboxPublisher} 与
 * {@code OutboxRepositoryJooq} 里，这里不复制任何一条规则。{@code fixedDelay} 保证同进程内
 * 上一批完成才开始下一批，不会自我堆积；多副本之间靠租约互斥，workerId 必须逐副本互异
 * （装配层保证，见 {@code V2OutboxDispatcherConfiguration}）。
 *
 * <p>批次抛出异常（通常是数据库抖动）时：已抢占的行停留在 PUBLISHING，租约到期后按
 * "可能已发出"接手重投，重复投递由消费侧 Inbox 吸收——这与 {@code OutboxCrashRecoveryTest}
 * 验证过的崩溃语义同一条路。调度本身不能停，所以异常在这里吞掉并降级为 ERROR 日志。
 */
public final class OutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);

    private final OutboxPublisher publisher;
    private final String workerId;
    private final int batchSize;

    public OutboxDispatcher(OutboxPublisher publisher, String workerId, int batchSize) {
        this.publisher = Objects.requireNonNull(publisher, "publisher");
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("Outbox workerId 不能为空：多副本租约互斥依赖它");
        }
        this.workerId = workerId;
        if (batchSize < 1) {
            throw new IllegalArgumentException("Outbox batch-size 必须 >= 1");
        }
        this.batchSize = batchSize;
    }

    /** 租约署名：日志与 outbox_event.lease_owner 里出现的同一个值，排障时按它定位副本。 */
    public String workerId() {
        return workerId;
    }

    /** 单轮最大抢占条数（{@code feige.v2.events.outbox.batch-size}）。 */
    public int batchSize() {
        return batchSize;
    }

    /** 供监控读取的批量结果；返回值同时让单测不必依赖日志。 */
    @Scheduled(fixedDelayString = "${feige.v2.events.outbox.poll-interval:500ms}")
    public OutboxPublisher.Outcome dispatchDue() {
        try {
            OutboxPublisher.Outcome outcome = publisher.publishBatch(workerId, batchSize);
            if (outcome.claimed() > 0) {
                if (outcome.healthy() && outcome.leaseLost() == 0) {
                    log.info("Outbox 批次完成 workerId={} claimed={} published={} retried={}",
                            workerId, outcome.claimed(), outcome.published(), outcome.retried());
                } else {
                    log.warn("Outbox 批次有异常终态 workerId={} claimed={} published={} retried={} dead={} leaseLost={}",
                            workerId, outcome.claimed(), outcome.published(), outcome.retried(),
                            outcome.dead(), outcome.leaseLost());
                }
            }
            return outcome;
        } catch (RuntimeException ex) {
            log.error("Outbox 分发批次失败 workerId={}：已抢占行保持 PUBLISHING，租约到期后被接手重投",
                    workerId, ex);
            return new OutboxPublisher.Outcome(0, 0, 0, 0, 0);
        }
    }
}
