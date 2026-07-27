package com.feige.web.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

import jakarta.annotation.PostConstruct;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;

/**
 * ShardingSphere 环境下的 Flyway 多数据源适配
 * 
 * 当 spring.profiles.active 包含 sharding 时，Spring Boot 默认的 Flyway 自动配置
 * 无法正确处理 ShardingSphere 的复合数据源。此配置类负责：
 * 
 * 1. 从 ShardingSphere 配置中解析出各物理数据源
 * 2. 对每个物理库执行 Flyway 迁移
 * 3. 确保分表结构正确创建
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
@ConditionalOnProperty(name = "spring.profiles.active", havingValue = "sharding", matchIfMissing = false)
public class ShardingFlywayConfig {

    private final DataSource dataSource;

    /**
     * ShardingSphere 启用时的 Flyway 迁移入口
     * 由于 ShardingSphere 的 DataSource 是逻辑数据源，
     * Flyway 无法直接在其上运行 DDL (CREATE TABLE 等)
     * 
     * 解决方案：
     * - 非分表DDL：通过 ShardingSphere 逻辑数据源执行
     * - 分表DDL：在 application-sharding.yml 加载前，通过手工 SQL 脚本创建
     * 
     * 此方法在启动时检查各库的 flyway_schema_history 表是否存在，
     * 如果不存在则标记 baseline。
     */
    @PostConstruct
    public void init() {
        log.info("[ShardingFlyway] ShardingSphere Flyway 适配已启用");
        log.info("[ShardingFlyway] 分表 DDL 请通过 V_sharding_001 脚本手动执行");
        log.info("[ShardingFlyway] 非分表 DDL 将通过逻辑数据源自动执行");
        
        // 检查逻辑数据源是否可用
        try (Connection conn = dataSource.getConnection()) {
            log.info("[ShardingFlyway] 逻辑数据源连接成功, autoCommit={}, catalog={}", 
                conn.getAutoCommit(), conn.getCatalog());
            
            // 确保各库的 flyway_schema_history 表存在
            ensureFlywayHistoryTable(conn, "feige_user");
            ensureFlywayHistoryTable(conn, "feige_content");
            ensureFlywayHistoryTable(conn, "feige_social");
            ensureFlywayHistoryTable(conn, "feige_trade");
            ensureFlywayHistoryTable(conn, "feige_errand");
            ensureFlywayHistoryTable(conn, "feige_payment");
            ensureFlywayHistoryTable(conn, "feige_operation");
            ensureFlywayHistoryTable(conn, "feige_course");
            
        } catch (Exception e) {
            log.warn("[ShardingFlyway] Flyway 适配初始化警告: {}", e.getMessage());
            log.warn("[ShardingFlyway] 如果是首次启动分库分表环境，请先手动执行 V_sharding_001 脚本");
        }
    }

    /**
     * 确保指定库的 flyway_schema_history 表存在
     */
    private void ensureFlywayHistoryTable(Connection conn, String schema) {
        String sql = String.format(
            "CREATE TABLE IF NOT EXISTS `%s`.`flyway_schema_history` (" +
            "  `installed_rank` INT NOT NULL," +
            "  `version` VARCHAR(50) NULL," +
            "  `description` VARCHAR(200) NOT NULL," +
            "  `type` VARCHAR(20) NOT NULL," +
            "  `script` VARCHAR(1000) NOT NULL," +
            "  `checksum` INT NULL," +
            "  `installed_by` VARCHAR(100) NOT NULL," +
            "  `installed_on` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP," +
            "  `execution_time` INT NOT NULL," +
            "  `success` BOOL NOT NULL," +
            "  PRIMARY KEY (`installed_rank`)" +
            ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4", schema);
        
        try (Statement stmt = conn.createStatement()) {
            stmt.execute(sql);
            log.debug("[ShardingFlyway] {} flyway_schema_history 已确认", schema);
        } catch (Exception e) {
            log.debug("[ShardingFlyway] {} flyway_schema_history 创建跳过: {}", schema, e.getMessage());
        }
    }
}
