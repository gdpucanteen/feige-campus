package com.feige.service.domain.user.service;

import com.feige.service.domain.content.service.BbsConfigService;
import org.springframework.data.redis.core.StringRedisTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalTime;
import java.util.Map;

/**
 * T2.7: 未成年人保护服务 — 青少年模式。
 *
 * <p>功能：
 * <ul>
 *   <li>判断用户是否被标记为未成年人</li>
 *   <li>支付限额校验（单笔/单日）</li>
 *   <li>时段限制（如 22:00-6:00 禁用）</li>
 *   <li>内容过滤级别</li>
 * </ul>
 *
 * <p>配置通过 BbsConfig 管理：
 * <ul>
 *   <li>{@code minor_mode_enabled} — 青少年模式总开关</li>
 *   <li>{@code minor_single_payment_limit} — 单笔支付限额（分）</li>
 *   <li>{@code minor_daily_payment_limit} — 单日支付限额（分）</li>
 *   <li>{@code minor_curfew_start} — 禁用时段开始（如 22:00）</li>
 *   <li>{@code minor_curfew_end} — 禁用时段结束（如 06:00）</li>
 *   <li>{@code minor_content_filter_level} — 内容过滤级别（0=不过滤 1=基础 2=严格）</li>
 * </ul>
 *
 * <p>用户未成年标记通过 BbsConfig {@code minor_user:{userId}} = "1" 管理（管理员设置）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinorProtectionService {

    private final BbsConfigService bbsConfigService;
    private final StringRedisTemplate redisTemplate;

    // 默认值
    private static final int DEFAULT_SINGLE_PAYMENT_LIMIT = 5000;   // 50.00 元
    private static final int DEFAULT_DAILY_PAYMENT_LIMIT = 10000;   // 100.00 元
    private static final String DEFAULT_CURFEW_START = "22:00";
    private static final String DEFAULT_CURFEW_END = "06:00";
    private static final int DEFAULT_CONTENT_FILTER_LEVEL = 1;

    /**
     * 判断用户是否为未成年人。
     *
     * <p>判定依据：BbsConfig {@code minor_user:{userId}} = "1"。
     * 青少年模式未开启时，所有人视为非未成年人。
     *
     * @param userId 用户ID
     * @return true 如果用户是未成年人
     */
    public boolean isMinor(String userId) {
        if (!isMinorModeEnabled()) {
            return false;
        }
        String flag = bbsConfigService.getConfigValue("minor_user:" + userId, null);
        return "1".equals(flag);
    }

    /**
     * 青少年模式是否开启。
     */
    public boolean isMinorModeEnabled() {
        String enabled = bbsConfigService.getConfigValue("minor_mode_enabled", null);
        return "true".equalsIgnoreCase(enabled) || "1".equals(enabled);
    }

    /**
     * 校验支付金额是否允许。
     *
     * @param userId 用户ID
     * @param amountCent 支付金额（分）
     * @throws com.feige.common.exception.BusinessException 如果超限
     */
    public void validatePayment(String userId, int amountCent) {
        if (!isMinor(userId)) {
            return;
        }
        int singleLimit = getIntConfig("minor_single_payment_limit", DEFAULT_SINGLE_PAYMENT_LIMIT);
        if (amountCent > singleLimit) {
            log.warn("未成年人单笔支付超限: userId={}, amount={}, limit={}", userId, amountCent, singleLimit);
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.WITHDRAW_LIMIT,
                    "青少年模式下单笔支付限额" + (singleLimit / 100.0) + "元");
        }
        // SEC-M03修复: 累加当日实际支付金额校验（原代码仅比较单笔金额与日限额）
        int dailyLimit = getIntConfig("minor_daily_payment_limit", DEFAULT_DAILY_PAYMENT_LIMIT);
        String dailyKey = "minor:daily_pay:" + java.time.LocalDate.now() + ":" + userId;
        try {
            Long currentDaily = redisTemplate.opsForValue().increment(dailyKey, amountCent);
            // 设置 TTL（如果 key 是新创建的）
            redisTemplate.expire(dailyKey, java.time.Duration.ofDays(1));
            long totalAfter = (currentDaily != null ? currentDaily : 0);
            if (totalAfter > dailyLimit) {
                // 回滚刚累加的金额
                redisTemplate.opsForValue().increment(dailyKey, -amountCent);
                log.warn("未成年人单日累计支付超限: userId={}, totalAfter={}, limit={}", userId, totalAfter, dailyLimit);
                throw new com.feige.common.exception.BusinessException(
                        com.feige.common.result.ErrorCode.WITHDRAW_LIMIT,
                        "青少年模式下单日累计支付限额" + (dailyLimit / 100.0) + "元");
            }
        } catch (com.feige.common.exception.BusinessException e) {
            throw e;
        } catch (Exception e) {
            // Redis 异常时降级为仅校验单笔（不阻断支付）
            log.error("SEC-M03: 当日累计支付校验Redis异常, 降级为单笔校验", e);
        }
    }

    /**
     * 校验当前时间是否允许使用。
     *
     * @param userId 用户ID
     * @throws com.feige.common.exception.BusinessException 如果在禁用时段内
     */
    public void validateTimeRestriction(String userId) {
        if (!isMinor(userId)) {
            return;
        }
        String curfewStart = bbsConfigService.getConfigValue("minor_curfew_start", null);
        String curfewEnd = bbsConfigService.getConfigValue("minor_curfew_end", null);
        if (curfewStart == null) curfewStart = DEFAULT_CURFEW_START;
        if (curfewEnd == null) curfewEnd = DEFAULT_CURFEW_END;

        LocalTime now = LocalTime.now();
        LocalTime start = LocalTime.parse(curfewStart);
        LocalTime end = LocalTime.parse(curfewEnd);

        // 跨午夜禁用时段（如 22:00-06:00）
        boolean inCurfew;
        if (start.isBefore(end)) {
            inCurfew = !now.isBefore(start) && now.isBefore(end);
        } else {
            inCurfew = !now.isBefore(start) || now.isBefore(end);
        }

        if (inCurfew) {
            log.warn("未成年人禁用时段: userId={}, time={}, curfew={}~{}", userId, now, curfewStart, curfewEnd);
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.FORBIDDEN,
                    "青少年模式下" + curfewStart + "-" + curfewEnd + "为禁用时段");
        }
    }

    /**
     * 获取内容过滤级别。
     *
     * @param userId 用户ID
     * @return 过滤级别 0=不过滤 1=基础 2=严格
     */
    public int getContentFilterLevel(String userId) {
        if (!isMinor(userId)) {
            return 0;
        }
        return getIntConfig("minor_content_filter_level", DEFAULT_CONTENT_FILTER_LEVEL);
    }

    /**
     * 获取青少年模式配置摘要（供 admin/前端展示）。
     */
    public Map<String, Object> getMinorModeConfig() {
        // 修复: 每个配置键只查一次，避免重复 DB 查询
        String curfewStart = getStringConfig("minor_curfew_start", DEFAULT_CURFEW_START);
        String curfewEnd = getStringConfig("minor_curfew_end", DEFAULT_CURFEW_END);
        return Map.of(
                "enabled", isMinorModeEnabled(),
                "singlePaymentLimit", getIntConfig("minor_single_payment_limit", DEFAULT_SINGLE_PAYMENT_LIMIT),
                "dailyPaymentLimit", getIntConfig("minor_daily_payment_limit", DEFAULT_DAILY_PAYMENT_LIMIT),
                "curfewStart", curfewStart,
                "curfewEnd", curfewEnd,
                "contentFilterLevel", getIntConfig("minor_content_filter_level", DEFAULT_CONTENT_FILTER_LEVEL)
        );
    }

    /**
     * 管理员设置用户未成年标记。
     *
     * @param userId 用户ID
     * @param isMinor true=标记为未成年
     */
    public void setMinorMark(String userId, boolean isMinor) {
        bbsConfigService.saveOrUpdateConfig(
                "minor_user:" + userId,
                isMinor ? "1" : "0",
                null,
                "未成年标记"
        );
        log.info("用户未成年标记设置: userId={}, isMinor={}", userId, isMinor);
    }

    private String getStringConfig(String key, String defaultValue) {
        String value = bbsConfigService.getConfigValue(key, null);
        return (value == null || value.isEmpty()) ? defaultValue : value;
    }

    private int getIntConfig(String key, int defaultValue) {
        String value = bbsConfigService.getConfigValue(key, null);
        if (value == null || value.isEmpty()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}
