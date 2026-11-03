package com.feige.v2.bootstrap.event;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository;
import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository.PendingCommentEncryption;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 存量明文重加密（台账 O-04）：批内逐行加密、清空后不再返回、并发 0 行不会无限重试；
 * 单行失败不拖垮整批（try 收进单行），失败行落跳过表、下一轮扫描不再取回。
 */
@DisplayName("评价正文存量重加密作业")
class SecondhandCommentEncryptionBackfillWorkerTest {

    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");

    private final SecondhandTransactionRatingRepository ratings =
            mock(SecondhandTransactionRatingRepository.class);
    private final TimeProvider time = TimeProvider.fixed(NOW);

    @Test
    @DisplayName("按批取待加密行，逐行加密；不足一批即收工")
    void encryptsPendingRowsInBatches() {
        PendingCommentEncryption first = new PendingCommentEncryption(PublicId.random(), "好评");
        PendingCommentEncryption second = new PendingCommentEncryption(PublicId.random(), "一般");
        when(ratings.pendingCommentEncryption(2)).thenReturn(List.of(first, second), List.of());
        when(ratings.encryptComment(first.ratingId(), first.plaintext())).thenReturn(true);
        when(ratings.encryptComment(second.ratingId(), second.plaintext())).thenReturn(true);

        new SecondhandCommentEncryptionBackfillWorker(ratings, time, 2, 10).backfill();

        verify(ratings).encryptComment(first.ratingId(), first.plaintext());
        verify(ratings).encryptComment(second.ratingId(), second.plaintext());
    }

    @Test
    @DisplayName("整批都 0 行更新（其他副本已处理）：轮数受上限约束，不无限循环")
    void zeroRowUpdatesStopAtRoundLimit() {
        PendingCommentEncryption row = new PendingCommentEncryption(PublicId.random(), "并发行");
        when(ratings.pendingCommentEncryption(1)).thenReturn(List.of(row));
        when(ratings.encryptComment(row.ratingId(), row.plaintext())).thenReturn(false);

        new SecondhandCommentEncryptionBackfillWorker(ratings, time, 1, 3).backfill();

        verify(ratings, times(3)).pendingCommentEncryption(1);
        // CAS 0 行 = 已被其他副本处理，不是失败：不得记入跳过表
        verify(ratings, never()).markEncryptionFailed(any(), anyString(), any());
    }

    @Test
    @DisplayName("单行失败不拖垮整批：同一批内后续行照常加密（旧实现的队头阻塞复现判据）")
    void singleRowFailureDoesNotBlockRestOfTick() {
        PendingCommentEncryption poisoned = new PendingCommentEncryption(PublicId.random(), "坏行");
        PendingCommentEncryption healthy = new PendingCommentEncryption(PublicId.random(), "好行");
        when(ratings.pendingCommentEncryption(2)).thenReturn(List.of(poisoned, healthy), List.of());
        when(ratings.encryptComment(poisoned.ratingId(), poisoned.plaintext()))
                .thenThrow(new IllegalStateException("密钥提供器抖动"));
        when(ratings.encryptComment(healthy.ratingId(), healthy.plaintext())).thenReturn(true);
        when(ratings.markEncryptionFailed(eq(poisoned.ratingId()), anyString(), eq(NOW))).thenReturn(true);

        new SecondhandCommentEncryptionBackfillWorker(ratings, time, 2, 10).backfill();

        // 旧实现 try 包在轮循环之外：poisoned 抛出后 healthy 永远得不到加密机会
        verify(ratings).encryptComment(healthy.ratingId(), healthy.plaintext());
    }

    @Test
    @DisplayName("单行失败落跳过表（带原因与观测时刻），轮循环不因该行终止")
    void failedRowIsRecordedInSkipTable() {
        PendingCommentEncryption poisoned = new PendingCommentEncryption(PublicId.random(), "坏行");
        when(ratings.pendingCommentEncryption(1))
                .thenReturn(List.of(poisoned), List.of(poisoned), List.of());
        when(ratings.encryptComment(poisoned.ratingId(), poisoned.plaintext()))
                .thenThrow(new IllegalStateException("AAD 不匹配"));
        // 第一轮新登记 true；第二轮（替身在 mock 世界不真的过滤，仍返回该行）撞键 false
        when(ratings.markEncryptionFailed(eq(poisoned.ratingId()), anyString(), eq(NOW)))
                .thenReturn(true, false);

        new SecondhandCommentEncryptionBackfillWorker(ratings, time, 1, 10).backfill();

        verify(ratings, times(2)).markEncryptionFailed(eq(poisoned.ratingId()),
                eq("IllegalStateException: AAD 不匹配"), eq(NOW));
        // 三轮都跑完（失败行不终止轮循环）：第三轮取到空批才收工
        verify(ratings, times(3)).pendingCommentEncryption(1);
    }

    @Test
    @DisplayName("跳过表写入自身失败只落日志：批内其余行与下一 tick 不受影响")
    void skipMarkFailureDoesNotAbortBatch() {
        PendingCommentEncryption poisoned = new PendingCommentEncryption(PublicId.random(), "坏行");
        PendingCommentEncryption healthy = new PendingCommentEncryption(PublicId.random(), "好行");
        when(ratings.pendingCommentEncryption(2)).thenReturn(List.of(poisoned, healthy), List.of());
        when(ratings.encryptComment(poisoned.ratingId(), poisoned.plaintext()))
                .thenThrow(new IllegalStateException("行锁等待超时"));
        when(ratings.encryptComment(healthy.ratingId(), healthy.plaintext())).thenReturn(true);
        when(ratings.markEncryptionFailed(eq(poisoned.ratingId()), anyString(), eq(NOW)))
                .thenThrow(new IllegalStateException("连接中断"));

        new SecondhandCommentEncryptionBackfillWorker(ratings, time, 2, 10).backfill();

        verify(ratings).encryptComment(healthy.ratingId(), healthy.plaintext());
    }

    @Test
    @DisplayName("整页拉取失败终止本 tick（无法继续扫描），已加密行数不丢")
    void fetchFailureEndsTickWithoutAbortingEarlierWork() {
        PendingCommentEncryption done = new PendingCommentEncryption(PublicId.random(), "第一批");
        when(ratings.pendingCommentEncryption(1)).thenReturn(List.of(done))
                .thenThrow(new IllegalStateException("库抖动"));
        when(ratings.encryptComment(done.ratingId(), done.plaintext())).thenReturn(true);

        new SecondhandCommentEncryptionBackfillWorker(ratings, time, 1, 10).backfill();

        verify(ratings).encryptComment(done.ratingId(), done.plaintext());
        verify(ratings, times(2)).pendingCommentEncryption(1);
    }
}
