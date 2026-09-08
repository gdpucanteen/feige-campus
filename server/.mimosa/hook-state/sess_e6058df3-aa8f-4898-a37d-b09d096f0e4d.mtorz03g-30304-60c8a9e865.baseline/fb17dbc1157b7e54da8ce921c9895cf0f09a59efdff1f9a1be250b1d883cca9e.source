package com.feige.service.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.constant.CommonConstants;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * P3: 业务 Gauge 指标定时更新器
 *
 * 每5分钟更新 Gauge 类型指标：
 * - feige_user_active_count: 近24小时有交互的活跃用户数 (通过 Redis token 键估算)
 * - feige_user_total_count: 注册用户累计数 (通过数据库 count)
 *
 * 这两个指标无法通过 Counter 递增来计算，需要定期快照。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BusinessGaugeUpdater {

    private final UserMapper userMapper;
    private final StringRedisTemplate redisTemplate;
    private final BusinessMetrics businessMetrics;

    /**
     * 每5分钟更新一次 Gauge 指标
     */
    @Scheduled(fixedDelay = 300_000, initialDelay = 30_000)
    public void updateGauges() {
        updateTotalUsers();
        updateActiveUsers();
    }

    /**
     * 更新注册用户累计数
     */
    private void updateTotalUsers() {
        try {
            Long total = userMapper.selectCount(null);
            if (total != null) {
                businessMetrics.updateTotalUsersCount(total);
                log.debug("Gauge更新: totalUsers={}", total);
            }
        } catch (Exception e) {
            log.warn("更新注册用户总数 Gauge 失败: {}", e.getMessage());
        }
    }

    /**
     * 更新活跃用户数 — 统计 Redis 中近24小时有效的 refreshToken 数量
     * 每个 refreshToken 对应一个活跃会话
     */
    private void updateActiveUsers() {
        try {
            // 扫描 Redis key: feige:refresh_token:* — 统计近24小时的活跃会话
            String pattern = CommonConstants.REFRESH_TOKEN_KEY + "*";
            // Use SCAN instead of KEYS so a large keyspace cannot block Redis.
            long count = 0;
            ScanOptions options = ScanOptions.scanOptions()
                    .match(pattern)
                    .count(500)
                    .build();
            try (Cursor<String> cursor = redisTemplate.scan(options)) {
                while (cursor.hasNext()) {
                    cursor.next();
                    count++;
                }
            }
            businessMetrics.updateActiveUsersCount(count);
            log.debug("Gauge更新: activeUsers={}", count);
        } catch (Exception e) {
            log.warn("更新活跃用户数 Gauge 失败: {}", e.getMessage());
            // 降级: 使用近24小时登录的用户数
            try {
                LocalDateTime since = LocalDateTime.now().minusHours(24);
                Long recentLogins = userMapper.selectCount(
                        new LambdaQueryWrapper<User>()
                                .ge(User::getLastLoginTime, since)
                );
                if (recentLogins != null) {
                    businessMetrics.updateActiveUsersCount(recentLogins);
                }
            } catch (Exception ex) {
                log.warn("降级查询活跃用户也失败: {}", ex.getMessage());
            }
        }
    }
}
