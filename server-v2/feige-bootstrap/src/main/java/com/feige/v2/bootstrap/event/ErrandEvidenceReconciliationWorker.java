package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.feige.v2.commerce.application.ErrandEvidenceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 跑腿证据审核回写循环（ER-4）。
 *
 * <p>证据在提交时按媒体<b>当时</b>的审核事实定状态——媒体尚未过审就落 {@code PENDING}。
 * 此后媒体审核（机器扫描或人工台）出结论时，全仓没有任何回写点，于是 {@code PENDING} 永不推进、
 * {@code REJECTED} 永不产生；REQUIRED 策略下阶段门槛永远不满足、订单卡死，
 * 且"证据被拒"这个事实在数据里根本不存在。本循环把 {@code reconcilePendingEvidence}
 * 接进调度节拍，按媒体对象当前事实推进证据状态。
 *
 * <p><b>与读路径的分工</b>：{@code ErrandEvidenceService#evaluate} 与
 * {@code #countAccepted} 只数 {@code ACCEPTED} 行——本循环负责把"媒体已出结论"落成证据事实，
 * 而不是让每个读点各自去查媒体对象（那会把一次扫描变成每请求 N 次跨上下文查询）。
 *
 * <p>与 {@link ErrandEvidenceRetentionWorker} 同款薄壳：谓词、三态口径、CAS 与领域规则都在服务与
 * 仓储里，这里只按节拍调用。单轮失败降级为 ERROR 日志后下一轮重扫（谓词的 {@code PENDING} 条件
 * 保证已回写的行不会被重复处理）。
 */
public final class ErrandEvidenceReconciliationWorker {

    private static final Logger log = LoggerFactory.getLogger(ErrandEvidenceReconciliationWorker.class);

    /** 单轮批量：与其它扫尾循环同量级。 */
    private static final int BATCH_SIZE = 200;

    private final ErrandEvidenceService evidence;

    public ErrandEvidenceReconciliationWorker(ErrandEvidenceService evidence) {
        this.evidence = Objects.requireNonNull(evidence, "evidence");
    }

    /** 固定延迟轮询（默认 2 分钟一轮，启动后 30 秒首跑），上一轮完成才开始下一轮。 */
    @Scheduled(fixedDelayString = "${feige.v2.commerce.evidence-reconcile.interval-ms:120000}",
            initialDelayString = "${feige.v2.commerce.evidence-reconcile.initial-delay-ms:30000}")
    public void reconcilePending() {
        try {
            int reconciled = evidence.reconcilePendingEvidence(BATCH_SIZE);
            if (reconciled > 0) {
                log.info("跑腿证据审核回写：本轮把 {} 条 PENDING 证据按媒体事实推进为合格/拒绝", reconciled);
            }
        } catch (RuntimeException failure) {
            log.error("跑腿证据审核回写失败，下一轮按同一谓词重扫", failure);
        }
    }
}
