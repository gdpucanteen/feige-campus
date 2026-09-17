package com.feige.service;

import com.feige.common.enums.ContentState;
import com.feige.service.ai.ManualReviewQueueWorker;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisTemplate;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ManualReviewQueueWorker 覆盖补齐：队列兜底置为待审核、空队列、
 * 帖子已删除出队丢弃、单条处理异常隔离、整体消费异常、批次上限
 */
@ExtendWith(MockitoExtension.class)
class ManualReviewQueueWorkerTest {

    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private ListOperations<String, Object> listOps;
    @Mock private ContentService contentService;

    private ManualReviewQueueWorker worker() {
        return new ManualReviewQueueWorker(redisTemplate, contentService);
    }

    private Content content(String id, int state) {
        Content c = new Content();
        c.setContentId(id);
        c.setContentState(state);
        return c;
    }

    @Test
    @DisplayName("队列为空时直接结束")
    void drain_emptyQueue() {
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.rightPop(anyString())).thenReturn(null);

        assertDoesNotThrow(() -> worker().drainManualReviewQueue());
        verify(contentService, never()).updateContentState(anyString(), anyInt());
    }

    @Test
    @DisplayName("正常状态帖子应兜底置为待审核")
    void drain_normalStateBecomesPendingReview() {
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.rightPop(anyString())).thenReturn("c1", (Object) null);
        when(contentService.getById("c1")).thenReturn(content("c1", ContentState.NORMAL.getCode()));

        worker().drainManualReviewQueue();
        verify(contentService).updateContentState("c1", ContentState.PENDING_REVIEW.getCode());
    }

    @Test
    @DisplayName("帖子已删除时出队丢弃不更新")
    void drain_deletedContentDropped() {
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.rightPop(anyString())).thenReturn("c1", (Object) null);
        when(contentService.getById("c1")).thenReturn(null);

        worker().drainManualReviewQueue();
        verify(contentService, never()).updateContentState(anyString(), anyInt());
    }

    @Test
    @DisplayName("非正常状态帖子不重复置为待审核")
    void drain_nonNormalStateSkipped() {
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.rightPop(anyString())).thenReturn("c1", (Object) null);
        when(contentService.getById("c1")).thenReturn(content("c1", ContentState.PENDING_REVIEW.getCode()));

        worker().drainManualReviewQueue();
        verify(contentService, never()).updateContentState(anyString(), anyInt());
    }

    @Test
    @DisplayName("单条处理异常应隔离继续")
    void drain_singleItemExceptionIsolated() {
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.rightPop(anyString())).thenReturn("bad", "c1", (Object) null);
        when(contentService.getById("bad")).thenThrow(new RuntimeException("boom"));
        when(contentService.getById("c1")).thenReturn(content("c1", ContentState.NORMAL.getCode()));

        worker().drainManualReviewQueue();
        verify(contentService).updateContentState("c1", ContentState.PENDING_REVIEW.getCode());
    }

    @Test
    @DisplayName("整体消费异常应被捕获不抛出")
    void drain_overallExceptionCaught() {
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.rightPop(anyString())).thenThrow(new RuntimeException("redis down"));

        assertDoesNotThrow(() -> worker().drainManualReviewQueue());
    }

    @Test
    @DisplayName("达到批次上限 200 条后停止")
    void drain_stopsAtBatchLimit() {
        AtomicInteger pops = new AtomicInteger();
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.rightPop(anyString())).thenAnswer(inv -> {
            if (pops.incrementAndGet() > 200) return null;
            return "c" + pops.get();
        });
        when(contentService.getById(anyString())).thenReturn(null); // 全部丢弃

        worker().drainManualReviewQueue();
        assertEquals(200, pops.get()); // 达到批次上限后停止
    }
}
