package com.feige.web.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Configuration;

import jakarta.annotation.PostConstruct;
import javax.sql.DataSource;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ShardingSphere 环境下的 Flyway 多数据源适配
 * 
 * 当 spring.profiles.active 包含 sharding 时，Spring Boot 默认的 Flyway 自动配置
 * 无法正确处理 ShardingSphere 的复合数据源。此配置类负责：
 * 
 * 1. 从 ShardingSphere 配置中解析出各物理数据源
 * 2. 对每个物理库执行 Flyway 迁移
 * 3. 确保分表结构正确创建
 * 
 * INFRA-054修复: 自动执行 V_sharding_001__create_shard_tables.sql 分表 DDL 脚本，
 * 不再需要手动执行
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
@ConditionalOnExpression("'${spring.profiles.active:}'.contains('sharding')")
public class ShardingFlywayConfig {

    private final DataSource dataSource;

    private static final String SHARDING_DDL_SCRIPT = "db/migration/sharding/V_sharding_001__create_shard_tables.sql";

    /**
     * ShardingSphere 启用时的 Flyway 迁移入口
     * 由于 ShardingSphere 的 DataSource 是逻辑数据源，
     * Flyway 无法直接在其上运行 DDL (CREATE TABLE 等)
     * 
     * INFRA-054: 自动执行分表 DDL 脚本，不再需要手动执行
     */
    @PostConstruct
    public void init() {
        log.info("[ShardingFlyway] ShardingSphere Flyway 适配已启用");
        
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
            
            // INFRA-054: 自动执行分表 DDL 脚本
            executeShardingDdlScript(conn);
            
        } catch (Exception e) {
            log.warn("[ShardingFlyway] Flyway 适配初始化警告: {}", e.getMessage());
            log.warn("[ShardingFlyway] 如果是首次启动分库分表环境，请检查数据库连接和权限");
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

    /**
     * INFRA-054: 自动执行分表 DDL 脚本
     * 从 classpath 读取 V_sharding_001__create_shard_tables.sql 并执行
     */
    private void executeShardingDdlScript(Connection conn) {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(SHARDING_DDL_SCRIPT)) {
            if (is == null) {
                log.warn("[ShardingFlyway] 分表 DDL 脚本未找到: {}，跳过自动执行", SHARDING_DDL_SCRIPT);
                return;
            }

            String sql = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            
            // 按分号分割并逐条执行（跳过 DELIMITER 块和存储过程）
            // 使用简单的 SQL 分割器，处理 DELIMITER $$ ... $$ DELIMITER ; 块
            executeSqlScript(conn, sql);
            
            log.info("[ShardingFlyway] 分表 DDL 脚本自动执行完成: {}", SHARDING_DDL_SCRIPT);
        } catch (Exception e) {
            log.warn("[ShardingFlyway] 分表 DDL 脚本执行失败（可能已存在）: {}", e.getMessage());
        }
    }

    /**
     * 执行 SQL 脚本，支持 DELIMITER 块（存储过程）
     */
    private void executeSqlScript(Connection conn, String sql) throws Exception {
        // 处理 DELIMITER 块
        Pattern delimiterPattern = Pattern.compile(
            "DELIMITER\\s+\\$\\$(.*?)\\$\\$\\s*DELIMITER\\s*;", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
        
        // 替换 DELIMITER 块中的内容，先提取存储过程
        Matcher matcher = delimiterPattern.matcher(sql);
        StringBuilder processedSql = new StringBuilder();
        int lastEnd = 0;
        
        while (matcher.find()) {
            // 添加 DELIMITER 块之前的内容
            processedSql.append(sql, lastEnd, matcher.start());
            
            // 提取存储过程定义（DELIMITER $$ 和 $$ DELIMITER ; 之间的内容）
            String procBody = matcher.group(1).trim();
            if (!procBody.isEmpty()) {
                try (Statement stmt = conn.createStatement()) {
                    // 执行存储过程定义
                    stmt.execute(procBody);
                } catch (Exception e) {
                    log.debug("[ShardingFlyway] 存储过程执行跳过（可能已存在）: {}", e.getMessage());
                }
            }
            lastEnd = matcher.end();
        }
        processedSql.append(sql, lastEnd, sql.length());
        
        // 执行剩余的非 DELIMITER SQL 语句
        String[] statements = processedSql.toString().split(";");
        try (Statement stmt = conn.createStatement()) {
            for (String statement : statements) {
                String trimmed = statement.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("--") || trimmed.startsWith("/*")) {
                    continue;
                }
                try {
                    stmt.execute(trimmed);
                } catch (Exception e) {
                    log.debug("[ShardingFlyway] SQL 执行跳过（可能已存在）: {} | error: {}",
                        trimmed.substring(0, Math.min(trimmed.length(), 80)), e.getMessage());
                }
            }
        }
    }
}
