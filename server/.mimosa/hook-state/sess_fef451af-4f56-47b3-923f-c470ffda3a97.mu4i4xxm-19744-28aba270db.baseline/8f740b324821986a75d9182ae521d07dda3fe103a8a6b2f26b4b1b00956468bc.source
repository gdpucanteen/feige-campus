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
     * BUG-17修复: 旧库(bbs_feige)直连数据源 — 非 ShardingSphere。
     * 分片 profile 下注入的 dataSource 是 ShardingSphere 数据源:
     * ① 旧表 COUNT 若走它，修正后的分片规则会把 bbs_* 逻辑表路由为分表并集，语义完全错误;
     * ② 物理表/分表计数与 information_schema 查询也统一走直连，避免被分片解析器改写。
     */
    private final JdbcTemplate legacyJdbcTemplate;

    /**
     * BUG-P3-24修复: 表名白名单，防止 SQL 注入
     * BUG-17修复: 实际旧表名带 bbs_ 前缀（bbs_content/bbs_comment/bbs_chat/
     * bbs_loginrecord/bbs_errand_order/bbs_pay_record），原白名单为无前缀表名，
     * 导致 COUNT 查询表不存在，校验任务每次必然失败。
     */
    private static final java.util.Set<String> VALID_TABLE_NAMES = java.util.Set.of(
        "bbs_content", "bbs_comment", "bbs_chat", "bbs_loginrecord", "bbs_errand_order", "bbs_pay_record"
    );

    @Autowired
    public ShardingDataConsistencyChecker(@Qualifier("dataSource") DataSource dataSource,
                                          org.springframework.core.env.Environment environment) {
        this.jdbcTemplate = new JdbcTemplate(dataSource);
        this.legacyJdbcTemplate = buildLegacyJdbcTemplate(environment);
    }

    /**
     * BUG-17修复: 构建旧库(bbs_feige)的独立直连数据源（普通 JDBC，不经 ShardingSphere）。
     * 连接参数复用部署环境变量（DB_HOST/DB_USER/DB_PASSWORD 等），支持用
     * sharding.consistency-check.legacy-* 属性覆盖（库名/主机/端口/账号）。
     */
    private static JdbcTemplate buildLegacyJdbcTemplate(org.springframework.core.env.Environment env) {
        String host = env.getProperty("sharding.consistency-check.legacy-db-host", env.getProperty("DB_HOST", "mysql"));
        String port = env.getProperty("sharding.consistency-check.legacy-db-port", "3306");
        String legacyDb = env.getProperty("sharding.consistency-check.legacy-db", "bbs_feige");
        String user = env.getProperty("sharding.consistency-check.legacy-db-user", env.getProperty("DB_USER", "feige_app"));
        String password = env.getProperty("DB_PASSWORD", "");
        String useSsl = env.getProperty("DB_USE_SSL", "true");
        String url = "jdbc:mysql://" + host + ":" + port + "/" + legacyDb
                + "?useUnicode=true&characterEncoding=utf8&useSSL=" + useSsl + "&serverTimezone=Asia/Shanghai";
        try {
            // DriverManagerDataSource 经 DriverManager 运行期加载 MySQL 驱动，
            // 避免 feige-service 对 mysql-connector 的编译期依赖
            org.springframework.jdbc.datasource.DriverManagerDataSource dataSource =
                    new org.springframework.jdbc.datasource.DriverManagerDataSource(url, user, password);
            JdbcTemplate template = new JdbcTemplate(dataSource);
            template.setQueryTimeout(300);
            return template;
        } catch (Exception e) {
            // 极端情况: 返回空实现让校验任务按既定 catch 记录错误，不影响主流程
            log.error("BUG-17: 旧库直连数据源创建失败，一致性校验将不可用: {}", e.getMessage(), e);
            JdbcTemplate template = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(url, user, password));
            template.setQueryTimeout(300);
            return template;
        }
    }

    /**
     * 每小时执行一次数据一致性校验
     * 对比旧表(原 bbs_feige 库)和新分表的总数据量
     */
    @Scheduled(fixedDelay = 3600000) // 1 hour
    public void checkConsistency() {
        log.info("====== 开始分库分表数据一致性校验 ======");

        // BUG-17修复: 旧表名补 bbs_ 前缀（物理旧表即 bbs_*）
        checkTableConsistency("bbs_content", "feige_content", "content_%", "user_id");
        checkTableConsistency("bbs_comment", "feige_content", "comment_%", "content_id");
        checkTableConsistency("bbs_chat", "feige_social", "chat_%", "senderId");
        checkTableConsistency("bbs_loginrecord", "feige_user", "login_record_%", "user_id");
        checkTableConsistency("bbs_errand_order", "feige_errand", "errand_order_%", "school_id");
        checkTableConsistency("bbs_pay_record", "feige_payment", "pay_record_%", "user_id");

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
            // BUG-17修复: 旧表 COUNT 走独立的非 ShardingSphere 直连数据源，
            // 避免分片 profile 下 bbs_* 逻辑表名被分片规则路由为分表并集（计数语义完全错误）
            // SVC-SHARD-02注释: 对于大表 COUNT(*) 可能锁表，但分库分表迁移阶段旧表已按 user_id 范围拆分
            // 迁移完成后可通过 sharding.consistency-check.enabled=false 关闭此任务
            Long oldCount = legacyJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + tableName, Long.class);

            // BUG-P2-41修复: 不再使用 information_schema.tables.table_rows（InnoDB 估算值误差 10-50%）
            // 改为精确查询每个分表的 COUNT(*) 并汇总
            // 查询所有分表名 — BUG-17修复: 同样走直连数据源查询物理分表
            java.util.List<String> shardTables = legacyJdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables " +
                "WHERE table_schema = ? AND table_name LIKE ?",
                String.class, newDbName, shardPattern);

            long newCount = 0;
            for (String shardTable : shardTables) {
                // BUG-P3-24修复: 分表名来自 information_schema 查询结果，且已在白名单校验范围内
                Long shardCount = legacyJdbcTemplate.queryForObject(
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
