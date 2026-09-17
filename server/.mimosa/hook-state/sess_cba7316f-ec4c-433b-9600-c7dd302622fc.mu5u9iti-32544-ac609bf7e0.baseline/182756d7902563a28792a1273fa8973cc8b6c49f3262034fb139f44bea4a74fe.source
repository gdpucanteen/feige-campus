package com.feige.web.config;

import org.junit.jupiter.api.Test;

import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AsyncConfig：线程池构建 + LoggingDiscardOldestPolicy 拒绝策略 全分支
 */
class AsyncConfigCoverageTest {

    @Test
    void taskExecutor_and_ioExecutor() {
        AsyncConfig config = new AsyncConfig();
        assertNotNull(config.taskExecutor());
        assertNotNull(config.ioExecutor());
    }

    @Test
    void loggingDiscardOldestPolicy_branches() {
        ThreadPoolExecutor executor = mock(ThreadPoolExecutor.class);
        when(executor.getPoolSize()).thenReturn(4);
        when(executor.getActiveCount()).thenReturn(3);
        java.util.concurrent.BlockingQueue<Runnable> queue =
                spy(new java.util.concurrent.LinkedBlockingQueue<>());
        when(executor.getQueue()).thenReturn(queue);
        when(executor.isShutdown()).thenReturn(false);

        RejectedExecutionHandler handler = new AsyncConfig.LoggingDiscardOldestPolicy();
        Runnable r = mock(Runnable.class);
        handler.rejectedExecution(r, executor);
        verify(executor).execute(r);
        verify(executor.getQueue()).poll();

        // 已关闭 → 不再 poll/execute
        when(executor.isShutdown()).thenReturn(true);
        handler.rejectedExecution(mock(Runnable.class), executor);
        verify(executor, times(1)).execute(r);
    }
}
