package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.media.MediaPolicy;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.DurableJobRepository;
import com.feige.v2.platform.port.MediaObjectRepository;
import com.feige.v2.platform.port.ModerationQueueRepository;
import com.feige.v2.platform.port.VirusScanGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 媒体回收调度器回归（P2-35）：把"物理删除已过回收期的对象"这条一直<b>没有生产调用方</b>
 * 的用例接进 {@code @EnableScheduling} 的调度循环。
 *
 * <p>锁住四件事：① 到期对象被物理删除（行 + 字节），未到期的不动；② 单轮会取尽积压
 * （批满则续批、不满则收工）；③ 并发下 {@code purge} 返回 0 的候选不再删字节（防把别人
 * 已删对象的 key 再删一次）；④ 单轮异常被吸收，worker 不外抛。
 */
class MediaReclaimWorkerTest {

    private static final Instant T0 = Instant.parse("2026-10-14T02:00:00Z");
    private static final int BATCH = 200;

    private MediaObjectRepository media;
    private BlobStorageGateway storage;
    private MediaApplicationService service;
    private MediaReclaimWorker worker;

    @BeforeEach
    void setUp() {
        media = mock(MediaObjectRepository.class);
        storage = mock(BlobStorageGateway.class);
        service = new MediaApplicationService(media, storage, mock(VirusScanGateway.class),
                mock(ModerationQueueRepository.class), mock(DurableJobRepository.class),
                mock(ContentAccessGateway.class), MediaPolicy.defaults(), TimeProvider.mutable(T0),
                mock(com.feige.v2.platform.port.MediaIdempotencyLog.class));
        worker = new MediaReclaimWorker(service);
    }

    @Test
    @DisplayName("到期对象被物理删除：行 purge + 字节 delete 成对发生")
    void reclaimsExpiredObject() {
        MediaObject expired = reclaimed("photos/expired.jpg", T0.minus(Duration.ofDays(1)));
        when(media.findReclaimable(any(), anyInt())).thenReturn(List.of(expired));
        when(media.claimDeletion(eq(expired.id()), any(), any(), eq(null), any())).thenReturn(true);
        when(media.completeDeletion(eq(expired.id()), any(), any(), eq(null))).thenReturn(true);

        worker.reclaim();

        verify(media).completeDeletion(eq(expired.id()), any(), any(), eq(null));
        verify(storage).delete("photos/expired.jpg");
    }

    @Test
    @DisplayName("purge 返回 0（并发已删）时不删字节：同一 key 只被删一次")
    void doesNotDeleteBytesWhenPurgeLosesRace() {
        MediaObject raced = reclaimed("photos/raced.jpg", T0.minus(Duration.ofHours(1)));
        when(media.findReclaimable(any(), anyInt())).thenReturn(List.of(raced));
        when(media.claimDeletion(eq(raced.id()), any(), any(), eq(null), any())).thenReturn(false);

        worker.reclaim();

        verify(media).claimDeletion(eq(raced.id()), any(), any(), eq(null), any());
        verify(storage, never()).delete(any());
    }

    @Test
    @DisplayName("单轮续批取尽积压：批满（回收满额）则续批、不满则收工（3 批满 + 1 批空 = 4 次取批）")
    void drainsBacklogWithinOnePass() {
        when(media.findReclaimable(any(), anyInt()))
                .thenReturn(fullBatch(), fullBatch(), fullBatch(), List.of());
        when(media.claimDeletion(any(), any(), any(), eq(null), any())).thenReturn(true);
        when(media.completeDeletion(any(), any(), any(), eq(null))).thenReturn(true);

        worker.reclaim();

        // 前 3 批各回收满 200（续批），第 4 批无候选即回收 0（收工）。
        verify(media, times(4)).findReclaimable(any(), eq(BATCH));
    }

    @Test
    @DisplayName("候选全被并发删掉（回收 0）时收工而不是空转到批数上限：剩余候选留给下一轮")
    void stopsWhenNothingReclaimed() {
        when(media.findReclaimable(any(), anyInt())).thenReturn(fullBatch());
        when(media.claimDeletion(any(), any(), any(), eq(null), any())).thenReturn(false);

        worker.reclaim();

        // 回收数为 0 无法与"没有候选"区分，两者都收工。这不是漏删——剩余候选仍在库里等下一轮。
        verify(media, times(1)).findReclaimable(any(), eq(BATCH));
    }

    @Test
    @DisplayName("首轮不满额即收工：只有一次取批，不会空转到批数上限")
    void stopsAfterPartialBatch() {
        when(media.findReclaimable(any(), anyInt())).thenReturn(List.of());

        worker.reclaim();

        verify(media, times(1)).findReclaimable(any(), eq(BATCH));
    }

    @Test
    @DisplayName("回收期未过的对象不被删：reclaimableAt 双保险拦住（SQL 谓词被绕过也不删）")
    void keepsObjectsStillInRetention() {
        MediaObject stillRetained = retained("photos/kept.jpg", T0.plus(Duration.ofDays(2)));
        when(media.findReclaimable(any(), anyInt())).thenReturn(List.of(stillRetained));

        worker.reclaim();

        verify(media, never()).claimDeletion(any(), any(), any(), any(), any());
        verify(storage, never()).delete(any());
    }

    @Test
    @DisplayName("单轮异常被吸收：worker 不外抛，下一轮按同一谓词续扫")
    void swallowsRoundFailure() {
        when(media.findReclaimable(any(), anyInt())).thenThrow(new IllegalStateException("数据库抖动"));

        assertThatCode(() -> worker.reclaim()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("构造期拒绝空依赖")
    void constructorGuards() {
        assertThatThrownBy(() -> new MediaReclaimWorker(null)).isInstanceOf(NullPointerException.class);
    }

    // ------------------------------------------------------------------ 行桩

    private static List<MediaObject> fullBatch() {
        return java.util.stream.IntStream.range(0, BATCH).mapToObj(i -> reclaimed("bulk/" + i, T0)).toList();
    }

    /** 已过回收期的候选（{@code deletedAt != null} 且 {@code retentionUntil <= now}）。 */
    private static MediaObject reclaimed(String objectKey, Instant retentionUntil) {
        return new MediaObject(PublicId.random(), 42L, PublicId.random(), objectKey, "image/jpeg", 1024L,
                "sha", "jpeg", MediaObject.APPROVED, true, retentionUntil, T0.minus(Duration.ofDays(30)),
                T0.minus(Duration.ofDays(2)), false, 3L);
    }

    /** 逻辑删除但回收期未到（不该被物理删除）。 */
    private static MediaObject retained(String objectKey, Instant retentionUntil) {
        return new MediaObject(PublicId.random(), 42L, PublicId.random(), objectKey, "image/jpeg", 1024L,
                "sha", "jpeg", MediaObject.APPROVED, true, retentionUntil, T0.minus(Duration.ofDays(30)),
                T0.minus(Duration.ofHours(1)), false, 3L);
    }
}
