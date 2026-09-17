package com.feige.web.config;

import com.feige.common.utils.MdcTaskDecorator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 异步线程池配置 — 提升并发处理能力
 * 
 * 核心线程数 = CPU核心数 * 2
 * 最大线程数 = CPU核心数 * 4
 * 队列容量 = 500
 * 拒绝策略 = CallerRunsPolicy（队列满时由调用线程执行）
 */
@Configuration
@EnableAsync
public class AsyncConfig {

    @Bean("taskExecutor")
    public Executor taskExecutor() {
        int cpuCores = Runtime.getRuntime().availableProcessors();
        
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(cpuCores * 2);
        executor.setMaxPoolSize(cpuCores * 4);
        executor.setQueueCapacity(500);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("feige-async-");
        // B2(可观测性审计)修复: @Async 任务透传 MDC（traceId/userId/schoolId），日志不再丢失链路 ID
        executor.setTaskDecorator(new MdcTaskDecorator());
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }

    // PERF-ASYNC-01修复: 增大队列容量至 2000，并添加注释说明
    // 注意: 关键 IO 操作（如支付回调、通知发送）应通过 MQ (RabbitMQ) 持久化，不依赖此线程池
    @Bean("ioExecutor")
    public Executor ioExecutor() {
        int cpuCores = Runtime.getRuntime().availableProcessors();

        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(cpuCores * 4);
        executor.setMaxPoolSize(cpuCores * 8);
        // PERF-ASYNC-01修复: 队列容量从 1000 增至 2000，减少极端高并发下的任务丢弃
        executor.setQueueCapacity(2000);
        executor.setKeepAliveSeconds(120);
        executor.setThreadNamePrefix("feige-io-");
        // B2(可观测性审计)修复: ioExecutor 任务同样透传 MDC
        executor.setTaskDecorator(new MdcTaskDecorator());
        // BUG-P2-45修复: ioExecutor 从 DiscardOldestPolicy 改为自定义 LoggingDiscardOldestPolicy
        // DiscardOldestPolicy 会静默丢弃最旧的任务，关键 IO 操作可能被静默丢弃
        // 修复: 丢弃时记录 WARN 日志，便于监控和排查
        executor.setRejectedExecutionHandler(new LoggingDiscardOldestPolicy());
        // O5/R12修复: ioExecutor添加优雅关闭配置，防止关闭时IO任务丢失
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(60);
        executor.initialize();
        return executor;
    }

    /**
     * BUG-P2-45修复: 自定义 DiscardOldestPolicy，丢弃任务时记录 WARN 日志
     * 避免关键 IO 操作（如异步写日志、发送通知）被静默丢弃
     */
    static class LoggingDiscardOldestPolicy implements RejectedExecutionHandler {
        private final AtomicLong discardCount = new AtomicLong(0);

        @Override
        public void rejectedExecution(Runnable r, ThreadPoolExecutor executor) {
            long count = discardCount.incrementAndGet();
            org.slf4j.LoggerFactory.getLogger(AsyncConfig.class)
                    .warn("ioExecutor队列已满，丢弃最旧任务 | discardCount={}, poolSize={}, queueSize={}, activeCount={}",
                            count, executor.getPoolSize(), executor.getQueue().size(), executor.getActiveCount());
            if (!executor.isShutdown()) {
                executor.getQueue().poll();
                executor.execute(r);
            }
        }
    }
}
