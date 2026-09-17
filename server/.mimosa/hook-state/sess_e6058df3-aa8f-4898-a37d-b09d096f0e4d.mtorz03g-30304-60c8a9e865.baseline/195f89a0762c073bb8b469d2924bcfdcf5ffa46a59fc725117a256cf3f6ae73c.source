package com.feige.web.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;

/**
 * I12修复: 自定义健康检查 — 检查 DB/Redis/ES 连通性
 * 扩展 /actuator/health 端点，确保关键依赖可用
 */
@Slf4j
@Component("compositeHealthCheck")
@RequiredArgsConstructor
public class CompositeHealthIndicator implements HealthIndicator {

    private final DataSource dataSource;
    private final RedisConnectionFactory redisConnectionFactory;

    @Override
    public Health health() {
        Health.Builder builder = Health.up();
        boolean allHealthy = true;

        // 1. 检查数据库连通性
        try (Connection conn = dataSource.getConnection()) {
            if (conn.isValid(3)) {
                builder.withDetail("database", "UP");
            } else {
                builder.withDetail("database", "DOWN: connection invalid");
                allHealthy = false;
            }
        } catch (Exception e) {
            builder.withDetail("database", "DOWN: " + e.getMessage());
            allHealthy = false;
        }

        // 2. 检查Redis连通性 (修复连接泄漏: 使用try-with-resources关闭连接)
        try (var redisConn = redisConnectionFactory.getConnection()) {
            String pong = redisConn.ping();
            builder.withDetail("redis", "UP (" + pong + ")");
        } catch (Exception e) {
            builder.withDetail("redis", "DOWN: " + e.getMessage());
            allHealthy = false;
        }

        // 3. ES健康检查由EsSearchService.isAvailable()负责，此处不重复检查
        // 避免ES不可用时拖慢健康检查响应
        builder.withDetail("elasticsearch", "deferred to EsSearchService");

        if (!allHealthy) {
            return Health.down().withDetails(builder.build().getDetails()).build();
        }
        return builder.build();
    }
}
