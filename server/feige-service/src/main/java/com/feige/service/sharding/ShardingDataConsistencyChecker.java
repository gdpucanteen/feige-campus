package com.feige.service.sharding;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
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
 */
@Slf4j
@Service
public class ShardingDataConsistencyChecker {

    private final JdbcTemplate jdbcTemplate;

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
        checkTableConsistency("chat", "feige_social", "chat_%", "from_uid");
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
            // 旧表数据量 (bbs_feige 库)
            Long oldCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + tableName, Long.class);

            // 新分表数据量 (通过 information_schema 汇总)
            Long newCount = jdbcTemplate.queryForObject(
                "SELECT SUM(table_rows) FROM information_schema.tables " +
                "WHERE table_schema = ? AND table_name LIKE ?",
                Long.class, newDbName, shardPattern);

            if (oldCount == null) oldCount = 0L;
            if (newCount == null) newCount = 0L;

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
