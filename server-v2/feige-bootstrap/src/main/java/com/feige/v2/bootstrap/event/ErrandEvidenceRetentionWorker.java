package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.feige.v2.commerce.application.ErrandEvidenceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 跑腿证据保留期收口循环（P2-34）。
 *
 * <p>{@code errand_evidence.expires_at} 在提交时就按 {@code evidenceRetentionDays} 写好，
 * {@code visibility} 恒写 {@code PARTICIPANTS}——但这两个字段此前<b>全仓没有任何读取点</b>：
 * 保留期承诺不执行（照片永久对参与方可见），可见范围形同虚设（{@code ADMIN} 与
 * {@code PARTICIPANTS} 无差别）。本类把到期证据收窄成仅管理员可见，让"这条过期了"
 * 成为数据里可查询的事实。
 *
 * <p><b>与读路径的分工</b>：{@code ErrandEvidenceService#visibleEvidence} 自己也判
 * {@code expiresAt} 与 {@code visibility}——所以即便本 worker 没跑、或跑挂了，
 * 参与方也不会看到过期证据。本类不承担"访问控制"职责，只负责把状态落成事实
 * （管理员翻看时能看到"这条已过期收窄"，而不是靠时间戳重新推演）。
 *
 * <p>与 {@link ContentIdempotencyPurgeWorker} 同款薄壳：谓词、CAS 与领域规则都在服务与仓储里，
 * 这里只按节拍调用。单轮失败降级为 ERROR 日志后下一轮重扫（谓词的 {@code visibility} 条件
 * 保证已收窄的行不会被重复处理）。
 */
public final class ErrandEvidenceRetentionWorker {

    private static final Logger log = LoggerFactory.getLogger(ErrandEvidenceRetentionWorker.class);

    /** 单轮批量：与其它扫尾循环同量级。 */
    private static final int BATCH_SIZE = 200;

    private final ErrandEvidenceService evidence;

    public ErrandEvidenceRetentionWorker(ErrandEvidenceService evidence) {
        this.evidence = Objects.requireNonNull(evidence, "evidence");
    }

    /** 固定延迟轮询（默认 1 小时一轮，启动后 5 分钟首跑），上一轮完成才开始下一轮。 */
    @Scheduled(fixedDelayString = "${feige.v2.commerce.evidence-retention.interval-ms:3600000}",
            initialDelayString = "${feige.v2.commerce.evidence-retention.initial-delay-ms:300000}")
    public void restrictExpired() {
        try {
            int restricted = evidence.restrictExpiredEvidence(BATCH_SIZE);
            if (restricted > 0) {
                log.info("跑腿证据保留期收口：过保留期的证据 {} 条收窄为仅管理员可见", restricted);
            }
        } catch (RuntimeException failure) {
            log.error("跑腿证据保留期收口失败，下一轮按同一谓词重扫", failure);
        }
    }
}
