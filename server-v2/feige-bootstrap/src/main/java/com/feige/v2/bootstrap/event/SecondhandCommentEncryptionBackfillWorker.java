package com.feige.v2.bootstrap.event;

import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository;
import com.feige.v2.kernel.time.TimeProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 二手评价正文的存量明文重加密作业（V110 的收尾）。
 *
 * <p>V110 只保证"新写入落密文"，历史行的 {@code comment_text} 仍是明文。本作业按批扫描
 * {@code comment_ciphertext IS NULL AND comment_text IS NOT NULL} 的行，用同一把 AES-GCM
 * 与同一 AAD（评价 ID）加密后条件更新，并把明文列清空。条件更新保证多副本并发只有一个成功；
 * 单轮有圈数上限，避免持续失败的脏行把一次调度卡死。
 *
 * <p>迁移无法在 SQL 里完成这件事（密钥与 AAD 只在应用侧），所以这必须是常驻作业而不是一次性脚本。
 *
 * <p>台账 O-04 收口后的两条纪律（此前 try 包在轮循环之外 + 无跳过面 + 零观测）：
 * <ul>
 *   <li><b>try 收进单行</b>：一行抛 RuntimeException 只淘汰那一行，本轮剩余行与剩余轮次照常推进——
 *       旧的"任一行失败终止本轮所有轮次"会让 {@code ORDER BY created_at, ID} 的确定性队首
 *       把整个回填永久钉死在第一批（队头阻塞）；</li>
 *   <li><b>失败行落跳过表</b>：单行失败调 {@code markEncryptionFailed} 在 durable_job 记一条
 *       BLOCKED（job_type {@code SECONDHAND_COMMENT_ENCRYPT_SKIP}），后续扫描经 NOT EXISTS
 *       不再取回该行——不重撞同一批坏行。行本身保持明文，等人工修数后清理跳过行重放。
 *       跳过行会进 {@code feige_v2_durable_job_state{state="BLOCKED"}}（消费方
 *       {@code V2DurableJobFailedOrBlocked}）。跳过登记自身失败只落 ERROR（下一轮重撞该行），
 *       不得拖垮批内其余行。</li>
 * </ul>
 *
 * <p>残余明文总量由 {@code SecondhandCommentPlaintextGauges} 以
 * {@code feige_v2_secondhand_comment_plaintext_backlog} 暴露（消费告警
 * {@code V2SecondhandCommentPlaintextRemaining}）：gauge 含跳过行——跳过不是清完，
 * 「存量明文已清完」这个 V110 声称在 N&gt;0 时都不成立。
 */
@Component
public final class SecondhandCommentEncryptionBackfillWorker {

    private static final Logger log = LoggerFactory.getLogger(SecondhandCommentEncryptionBackfillWorker.class);

    private final SecondhandTransactionRatingRepository ratings;
    private final TimeProvider time;
    private final int batchSize;
    private final int maxRounds;

    public SecondhandCommentEncryptionBackfillWorker(
            SecondhandTransactionRatingRepository ratings,
            TimeProvider time,
            @Value("${feige.v2.commerce.comment-backfill.batch-size:200}") int batchSize,
            @Value("${feige.v2.commerce.comment-backfill.max-rounds:10}") int maxRounds) {
        this.ratings = Objects.requireNonNull(ratings, "ratings");
        this.time = Objects.requireNonNull(time, "time");
        if (batchSize < 1 || maxRounds < 1) {
            throw new IllegalArgumentException("评价重加密批大小与轮数上限必须 >= 1");
        }
        this.batchSize = batchSize;
        this.maxRounds = maxRounds;
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.comment-backfill.interval-ms:600000}",
            initialDelayString = "${feige.v2.commerce.comment-backfill.initial-delay-ms:60000}")
    public void backfill() {
        int encrypted = 0;
        int newlySkipped = 0;
        for (int round = 0; round < maxRounds; round++) {
            List<SecondhandTransactionRatingRepository.PendingCommentEncryption> pending;
            try {
                pending = ratings.pendingCommentEncryption(batchSize);
            } catch (RuntimeException ex) {
                // 整页拉取失败（连接/库抖动）无法继续本轮，降级为 ERROR 等下一 tick；
                // 与单行失败分开：单行失败不拖垮本轮剩余行，这里才允许终止。
                log.error("评价正文重加密：拉取待处理批失败，本轮已加密 {} 行，下一 tick 继续", encrypted, ex);
                break;
            }
            if (pending.isEmpty()) {
                break;
            }
            for (SecondhandTransactionRatingRepository.PendingCommentEncryption row : pending) {
                try {
                    if (ratings.encryptComment(row.ratingId(), row.plaintext())) {
                        encrypted++;
                    }
                } catch (RuntimeException ex) {
                    // 单行失败只淘汰这一行：落跳过表后下一轮扫描不再取回，批内其余行继续。
                    newlySkipped += recordSkip(row, ex);
                }
            }
            if (pending.size() < batchSize) {
                break;
            }
        }
        if (encrypted > 0) {
            log.info("评价正文重加密：本轮清理存量明文 {} 行", encrypted);
        }
        if (newlySkipped > 0) {
            log.warn("评价正文重加密：{} 行确定性失败已记入跳过表（durable_job BLOCKED，"
                            + "job_type=SECONDHAND_COMMENT_ENCRYPT_SKIP），等待人工修数；"
                            + "跳过行仍是明文，计入 feige_v2_secondhand_comment_plaintext_backlog",
                    newlySkipped);
        }
    }

    /**
     * 把一行确定性失败记入跳过表。@return 新登记的行数（0 或 1）。
     * 登记自身失败只落 ERROR——下一轮会重撞该行，但不得拖垮批内其余行。
     */
    private int recordSkip(SecondhandTransactionRatingRepository.PendingCommentEncryption row,
                           RuntimeException cause) {
        String reason = cause.getClass().getSimpleName()
                + (cause.getMessage() == null || cause.getMessage().isBlank()
                        ? "" : (": " + cause.getMessage()));
        try {
            if (ratings.markEncryptionFailed(row.ratingId(), reason, time.now())) {
                log.error("评价正文重加密单行失败，已记入跳过表 ratingId={} reason={}",
                        row.ratingId().value(), reason);
                return 1;
            }
            log.error("评价正文重加密单行失败（跳过表已有该行，未重复登记） ratingId={} reason={}",
                    row.ratingId().value(), reason);
            return 0;
        } catch (RuntimeException markEx) {
            log.error("评价正文重加密：跳过表写入失败 ratingId={}（下一轮会重撞同一行）",
                    row.ratingId().value(), markEx);
            return 0;
        }
    }
}
