package com.feige.v2.bootstrap.event;

import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository;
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
 */
@Component
public final class SecondhandCommentEncryptionBackfillWorker {

    private static final Logger log = LoggerFactory.getLogger(SecondhandCommentEncryptionBackfillWorker.class);

    private final SecondhandTransactionRatingRepository ratings;
    private final int batchSize;
    private final int maxRounds;

    public SecondhandCommentEncryptionBackfillWorker(
            SecondhandTransactionRatingRepository ratings,
            @Value("${feige.v2.commerce.comment-backfill.batch-size:200}") int batchSize,
            @Value("${feige.v2.commerce.comment-backfill.max-rounds:10}") int maxRounds) {
        this.ratings = Objects.requireNonNull(ratings, "ratings");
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
        try {
            for (int round = 0; round < maxRounds; round++) {
                List<SecondhandTransactionRatingRepository.PendingCommentEncryption> pending =
                        ratings.pendingCommentEncryption(batchSize);
                if (pending.isEmpty()) {
                    break;
                }
                for (SecondhandTransactionRatingRepository.PendingCommentEncryption row : pending) {
                    if (ratings.encryptComment(row.ratingId(), row.plaintext())) {
                        encrypted++;
                    }
                }
                if (pending.size() < batchSize) {
                    break;
                }
            }
        } catch (RuntimeException ex) {
            log.error("评价正文重加密批次失败：本轮已处理 {} 行，下一轮继续", encrypted, ex);
        }
        if (encrypted > 0) {
            log.info("评价正文重加密：本轮清理存量明文 {} 行", encrypted);
        }
    }
}
