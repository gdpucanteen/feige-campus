package com.feige.common.utils;

import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;

import java.util.Map;

/**
 * B2(可观测性审计)修复: 异步线程 MDC 透传装饰器（共享工具类，feige-web / feige-service 均可引用）。
 *
 * <p>把提交任务时所在线程的 MDC 上下文（traceId / requestId / userId / schoolId，
 * 由 feige-web 的 MdcRequestFilter 与 JwtAuthenticationFilter 写入）复制到池中执行线程，
 * 使 {@code @Async} 方法与自建线程池任务的日志不再丢失链路 ID。
 * 任务执行完毕后恢复执行线程原有 MDC，防止线程池复用导致上下文泄漏/串号。
 *
 * <p>接入点（共四处）：
 * <ul>
 *   <li>feige-web AsyncConfig#taskExecutor — {@code executor.setTaskDecorator(new MdcTaskDecorator())}</li>
 *   <li>feige-web AsyncConfig#ioExecutor — 同上</li>
 *   <li>feige-web AIController SSE 转发线程池（裸 ThreadPoolExecutor）— 提交时 {@link #wrap(Runnable)}</li>
 *   <li>feige-service AIChatSessionServiceImpl#persistExecutor（裸 ThreadPoolExecutor）— 同上</li>
 * </ul>
 */
public class MdcTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable runnable) {
        return wrap(runnable);
    }

    /**
     * 包装 Runnable：捕获提交线程 MDC → 执行前注入 → finally 恢复。
     * 供无法使用 Spring {@link TaskDecorator} 的裸 {@code ThreadPoolExecutor} 在提交处包装。
     */
    public static Runnable wrap(Runnable runnable) {
        Map<String, String> callerContext = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            if (callerContext != null) {
                MDC.setContextMap(callerContext);
            } else {
                MDC.clear();
            }
            try {
                runnable.run();
            } finally {
                if (previous != null) {
                    MDC.setContextMap(previous);
                } else {
                    MDC.clear();
                }
            }
        };
    }
}
