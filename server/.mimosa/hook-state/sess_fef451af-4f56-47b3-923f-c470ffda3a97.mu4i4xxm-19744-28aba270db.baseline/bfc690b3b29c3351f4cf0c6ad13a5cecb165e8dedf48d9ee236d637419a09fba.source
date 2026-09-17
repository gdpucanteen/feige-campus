package com.feige.service.config;

import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.redis.spring.RedisLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;

/**
 * ShedLock 定时任务分布式锁配置
 * <p>
 * #177修复: 多实例部署时，定时任务可能被多个 Pod 同时执行。
 * ShedLock 使用 Redis 作为锁存储，确保同一时刻只有一个实例执行定时任务。
 * <p>
 * 使用方式: 在 @Scheduled 方法上添加 @SchedulerLock 注解
 * <pre>
 * {@literal @}SchedulerLock(name = "syncLikeRecords", lockAtMostFor = "5m", lockAtLeastFor = "1m")
 * {@literal @}Scheduled(fixedDelay = 300000)
 * public void syncLikeRecordsToDb() { ... }
 * </pre>
 *
 * 兼容性修复: ShedLock 5.x 移除了 ReentrantRedisLockProvider，使用 RedisLockProvider 替代。
 */
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT30M")
public class ShedLockConfig {

    /**
     * Redis 锁提供者
     * 使用 Redis SET NX EX 实现分布式锁
     * 兼容性修复: ShedLock 5.x 使用 RedisLockProvider.Builder 构建
     */
    @Bean
    public LockProvider lockProvider(RedisConnectionFactory connectionFactory) {
        return new RedisLockProvider(connectionFactory, "feige:shedlock");
    }
}
