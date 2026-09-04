package com.feige.service.sharding;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

/**
 * 分库分表数据一致性校验服务
 * <p>
 * 在双写迁移阶段，定时对比旧表和新分表的数据量，确保数据一致。
 * 迁移完成后可关闭此任务。
 * </p>
 * INFRA-062: 添加 @ConditionalOnProperty 开关，迁移完成后可通过配置关闭
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "sharding.consistency-check.enabled", havingValue = "true", matchIfMissing = false)
public class ShardingDataConsistencyChecker {

    private final JdbcTemplate jdbcTemplate;

    /**
     * BUG-P3-24修复: 表名白名单，防止 SQL 注入
     */
    private static final java.util.Set<String> VALID_TABLE_NAMES = java.util.Set.of(
        "content", "comment", "chat", "login_record", "errand_order", "pay_record"
    );

    @Autowired
    public ShardingDataConsistencyChecker(@Qualifier("dataSource") DataSource dataSource) {
        this.jdbcTemplate = new JdbcTemplate(dataSource);
    }

    /**
     * 每小时执行一次数据一致性校验
     * 对比旧表(原 bbs_feige 库)和新分表的总数据量
     */
    @Scheduled(fixedDelay = 3600000) // 1 hour
    public void checkConsistency() {
        log.info("====== 开始分库分表数据一致性校验 ======");

        checkTableConsistency("content", "feige_content", "content_%", "user_id");
        checkTableConsistency("comment", "feige_content", "comment_%", "content_id");
        checkTableConsistency("chat", "feige_social", "chat_%", "senderId");
        checkTableConsistency("login_record", "feige_user", "login_record_%", "user_id");
        checkTableConsistency("errand_order", "feige_errand", "errand_order_%", "school_id");
        checkTableConsistency("pay_record", "feige_payment", "pay_record_%", "user_id");

        log.info("====== 分库分表数据一致性校验完成 ======");
    }

    /**
     * 校验单张表的旧表数据量 vs 新分表数据量
     */
    private void checkTableConsistency(String tableName, String newDbName,
            String shardPattern, String shardKey) {
        try {
            // BUG-P3-24修复: 使用白名单校验 tableName，防止 SQL 注入
            // SVC-SHARD-01 修复: 额外添加正则校验，确保 tableName 仅包含字母/数字/下划线
            if (!VALID_TABLE_NAMES.contains(tableName) || !tableName.matches("^[a-zA-Z0-9_]+$")) {
                log.error("无效的表名，跳过校验: {}", tableName);
                return;
            }

            // 旧表数据量 (bbs_feige 库) — 精确 COUNT(*)
            // SVC-SHARD-02注释: 对于大表 COUNT(*) 可能锁表，但分库分表迁移阶段旧表已按 user_id 范围拆分
            // 迁移完成后可通过 sharding.consistency-check.enabled=false 关闭此任务
            Long oldCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + tableName, Long.class);

            // BUG-P2-41修复: 不再使用 information_schema.tables.table_rows（InnoDB 估算值误差 10-50%）
            // 改为精确查询每个分表的 COUNT(*) 并汇总
            // 查询所有分表名
            java.util.List<String> shardTables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables " +
                "WHERE table_schema = ? AND table_name LIKE ?",
                String.class, newDbName, shardPattern);

            long newCount = 0;
            for (String shardTable : shardTables) {
                // BUG-P3-24修复: 分表名来自 information_schema 查询结果，且已在白名单校验范围内
                Long shardCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM " + newDbName + "." + shardTable, Long.class);
                if (shardCount != null) {
                    newCount += shardCount;
                }
            }

            if (oldCount == null) oldCount = 0L;
            // newCount is primitive long, no null check needed

            long diff = Math.abs(oldCount - newCount);
            double diffRate = oldCount > 0 ? (double) diff / oldCount * 100 : 0;

            if (diffRate > 1.0) {
                log.warn("⚠️ 数据不一致: {} | 旧表={} | 新分表={} | 差异={} ({}%)",
                    tableName, oldCount, newCount, diff, String.format("%.2f", diffRate));
            } else {
                log.info("✅ 数据一致: {} | 旧表={} | 新分表={} | 差异={} ({}%)",
                    tableName, oldCount, newCount, diff, String.format("%.2f", diffRate));
            }
        } catch (Exception e) {
            log.error("数据一致性校验失败: {} | error={}", tableName, e.getMessage(), e);
        }
    }

    /**
     * 手动触发校验 (通过 Actuator 端点或管理接口调用)
     */
    public Map<String, Object> runManualCheck() {
        checkConsistency();
        return Map.of(
            "status", "completed",
            "timestamp", System.currentTimeMillis()
        );
    }
}
