package com.feige.v2.identity.domain;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 可配置安全策略的默认值与解析规则（V88）。
 *
 * <p>库表 {@code security_policy} 行缺失、值为空或解析失败时，一律回落到这里的默认值——
 * 配置表是可调参数，不是登录前置依赖。所有解析都宽容：非法值不抛，而是用默认值顶替，
 * 并让该次登录/改密按最接近旧硬编码的行为走。
 *
 * <p>键名与 V88 迁移里 INSERT 的 9 行一一对应。
 */
public final class SecurityPolicyDefaults {

    public static final String LOGIN_MAX_FAILED_ATTEMPTS = "login_max_failed_attempts";
    public static final String LOGIN_LOCK_DURATION_MINUTES = "login_lock_duration_minutes";
    public static final String PASSWORD_MIN_LENGTH = "password_min_length";
    public static final String PASSWORD_REQUIRE_UPPERCASE = "password_require_uppercase";
    public static final String PASSWORD_REQUIRE_LOWERCASE = "password_require_lowercase";
    public static final String PASSWORD_REQUIRE_DIGIT = "password_require_digit";
    public static final String PASSWORD_REQUIRE_SPECIAL_CHAR = "password_require_special_char";
    public static final String ALERT_ON_NEW_DEVICE = "alert_on_new_device";
    public static final String ALERT_ON_NEW_IP = "alert_on_new_ip";
    /** 异常订单数告警阈值（V91）。 */
    public static final String ALERT_ABNORMAL_ORDER_THRESHOLD = "alert_abnormal_order_threshold";
    /** 纠纷率告警阈值（百分比，DECIMAL(5,2)，V91）。 */
    public static final String ALERT_DISPUTE_RATE_THRESHOLD = "alert_dispute_rate_threshold";

    /** 锁定阈值下限：与 {@link LoginLockPolicy} 构造校验一致，避免正常用户被自助锁死。 */
    private static final int MIN_ATTEMPTS = 3;
    private static final int DEFAULT_MAX_ATTEMPTS = 5;
    private static final int DEFAULT_LOCK_MINUTES = 15;
    private static final int DEFAULT_PASSWORD_MIN_LENGTH = 10;

    private SecurityPolicyDefaults() {
    }

    /** 9 条默认值（key → value 字符串），与 V88 迁移种子一致；V91 追加两条告警阈值。 */
    public static Map<String, String> defaults() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put(LOGIN_MAX_FAILED_ATTEMPTS, String.valueOf(DEFAULT_MAX_ATTEMPTS));
        map.put(LOGIN_LOCK_DURATION_MINUTES, String.valueOf(DEFAULT_LOCK_MINUTES));
        map.put(PASSWORD_MIN_LENGTH, String.valueOf(DEFAULT_PASSWORD_MIN_LENGTH));
        map.put(PASSWORD_REQUIRE_UPPERCASE, "true");
        map.put(PASSWORD_REQUIRE_LOWERCASE, "true");
        map.put(PASSWORD_REQUIRE_DIGIT, "true");
        map.put(PASSWORD_REQUIRE_SPECIAL_CHAR, "false");
        map.put(ALERT_ON_NEW_DEVICE, "true");
        map.put(ALERT_ON_NEW_IP, "true");
        map.put(ALERT_ABNORMAL_ORDER_THRESHOLD, "10");
        map.put(ALERT_DISPUTE_RATE_THRESHOLD, "5.00");
        return Map.copyOf(map);
    }

    /** 异常订单数阈值；缺失/非法回落 10，下限 1。 */
    public static int abnormalOrderThreshold(Map<String, String> values) {
        return parseInt(values == null ? null : values.get(ALERT_ABNORMAL_ORDER_THRESHOLD), 10, 1, 100_000);
    }

    /** 纠纷率阈值（百分比，0~100）；缺失/非法回落 5.00。 */
    public static double disputeRateThresholdPercent(Map<String, String> values) {
        String raw = values == null ? null : values.get(ALERT_DISPUTE_RATE_THRESHOLD);
        if (raw == null || raw.isBlank()) {
            return 5.00d;
        }
        try {
            double v = Double.parseDouble(raw.trim());
            if (v < 0d || v > 100d) {
                return 5.00d;
            }
            return v;
        } catch (NumberFormatException notNumeric) {
            return 5.00d;
        }
    }

    /** 从 key→value 映射解析锁定策略；任何键缺失/非法都回落到 5 次/15 分钟。 */
    public static LoginLockPolicy loginLockPolicy(Map<String, String> values) {
        int attempts = parseInt(values.get(LOGIN_MAX_FAILED_ATTEMPTS), DEFAULT_MAX_ATTEMPTS, MIN_ATTEMPTS,
                Integer.MAX_VALUE);
        int minutes = parseInt(values.get(LOGIN_LOCK_DURATION_MINUTES), DEFAULT_LOCK_MINUTES, 1, 24 * 30);
        try {
            return new LoginLockPolicy(attempts, Duration.ofMinutes(minutes));
        } catch (RuntimeException bad) {
            return LoginLockPolicy.standard();
        }
    }

    /**
     * 密码最小长度；缺失/非法回落到 {@value #DEFAULT_PASSWORD_MIN_LENGTH}。
     *
     * <p>下限是 10，不是 8：{@link IdentityPolicy#standard()} 把最小长度钉在 10，而校验取
     * "代码底线与后台配置中较严者"——允许后台写 8/9 只会得到"页面显示 8、实际仍拦 10 位"的假设置。
     * 所以这里直接把可配区间收到 10~64，回显与执行同一口径。
     */
    public static int passwordMinLength(Map<String, String> values) {
        return Math.max(DEFAULT_PASSWORD_MIN_LENGTH,
                parseInt(values.get(PASSWORD_MIN_LENGTH), DEFAULT_PASSWORD_MIN_LENGTH,
                        DEFAULT_PASSWORD_MIN_LENGTH, 64));
    }

    /**
     * 口令组成策略（V88 四个 {@code password_require_*} 开关）。
     *
     * <p>缺行/空值/解析失败一律回落 {@link PasswordComposition#DEFAULTS}——与 V88 种子一致，
     * 配置表不可用时也不能把口令要求悄悄放宽。
     */
    public static PasswordComposition passwordComposition(Map<String, String> values) {
        return new PasswordComposition(
                bool(values, PASSWORD_REQUIRE_UPPERCASE, true),
                bool(values, PASSWORD_REQUIRE_LOWERCASE, true),
                bool(values, PASSWORD_REQUIRE_DIGIT, true),
                bool(values, PASSWORD_REQUIRE_SPECIAL_CHAR, false));
    }

    /** 布尔开关解析：只认 "true"（大小写不敏感），其余一律 false。 */
    public static boolean bool(Map<String, String> values, String key, boolean fallback) {
        String raw = values == null ? null : values.get(key);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return Boolean.parseBoolean(raw.trim());
    }

    private static int parseInt(String raw, int fallback, int min, int max) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value < min || value > max) {
                return fallback;
            }
            return value;
        } catch (NumberFormatException notNumeric) {
            return fallback;
        }
    }
}
