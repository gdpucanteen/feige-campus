package com.feige.v2.bootstrap.event;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository;
import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository.PendingCommentEncryption;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 存量明文重加密：批内逐行加密、清空后不再返回、并发 0 行不会无限重试。 */
@DisplayName("评价正文存量重加密作业")
class SecondhandCommentEncryptionBackfillWorkerTest {

    private final SecondhandTransactionRatingRepository ratings =
            mock(SecondhandTransactionRatingRepository.class);

    @Test
    @DisplayName("按批取待加密行，逐行加密；不足一批即收工")
    void encryptsPendingRowsInBatches() {
        PendingCommentEncryption first = new PendingCommentEncryption(PublicId.random(), "好评");
        PendingCommentEncryption second = new PendingCommentEncryption(PublicId.random(), "一般");
        when(ratings.pendingCommentEncryption(2)).thenReturn(List.of(first, second), List.of());
        when(ratings.encryptComment(first.ratingId(), first.plaintext())).thenReturn(true);
        when(ratings.encryptComment(second.ratingId(), second.plaintext())).thenReturn(true);

        new SecondhandCommentEncryptionBackfillWorker(ratings, 2, 10).backfill();

        verify(ratings).encryptComment(first.ratingId(), first.plaintext());
        verify(ratings).encryptComment(second.ratingId(), second.plaintext());
    }

    @Test
    @DisplayName("整批都 0 行更新（其他副本已处理）：轮数受上限约束，不无限循环")
    void zeroRowUpdatesStopAtRoundLimit() {
        PendingCommentEncryption row = new PendingCommentEncryption(PublicId.random(), "并发行");
        when(ratings.pendingCommentEncryption(1)).thenReturn(List.of(row));
        when(ratings.encryptComment(row.ratingId(), row.plaintext())).thenReturn(false);

        new SecondhandCommentEncryptionBackfillWorker(ratings, 1, 3).backfill();

        verify(ratings, times(3)).pendingCommentEncryption(1);
    }
}
