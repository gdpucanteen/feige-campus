package com.feige.v2.platform.operation;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 交易时限解析（2026-11-09）：把管理端 8 个可配键换算成"到期时刻"。
 *
 * <p>分工明确：本类只做<b>口径换算</b>（键值 → Duration/Instant），不碰数据库、不发通知、不改状态。
 * 订单流程与到期扫描任务只调用这里，保证"后台改数字就生效"只有一处解释，
 * 不会出现"下单处按 72h、扫描任务按 24h"的两套口径。
 *
 * <p>三条硬约定：
 * <ol>
 *   <li>{@code hours == 0} 一律表示<b>不自动</b>，返回 {@link Optional#empty()}，调用方不得自行兜底成某个默认值；</li>
 *   <li>超出注册表范围的值按边界截断（负数为 0），不抛异常——历史数据或人工误改不应让订单流程崩；</li>
 * </ol>
 *
 * <p>键名与默认值必须与 {@link ForumSettingRegistry} 一致；改一处必须改两处，由
 * {@code TradeDeadlinePolicyTest} 钉死。
 */
public final class TradeDeadlinePolicy {

    public static final String KEY_PAYMENT_WINDOW_MINUTES = "commerce.trade.paymentWindowMinutes";
    public static final String KEY_REFUND_APPROVE_WINDOW_MINUTES = "commerce.trade.refundApproveWindowMinutes";
    public static final String KEY_SHIP_DEADLINE_HOURS = "commerce.trade.shipDeadlineHours";
    public static final String KEY_BUYER_AUTO_CONFIRM_HOURS = "commerce.trade.buyerAutoConfirmHours";
    /** 二手评价窗口（天，2026-11-14 owner："二手评价窗口，这个增加吧"）：0 = 不设限（完结后随时可评）。 */
    public static final String KEY_RATING_WINDOW_DAYS = "commerce.trade.ratingWindowDays";

    public static final int DEFAULT_PAYMENT_WINDOW_MINUTES = 30;
    public static final int MIN_PAYMENT_WINDOW_MINUTES = 5;
    public static final int MAX_PAYMENT_WINDOW_MINUTES = 1440;
    // owner 2026-11-14 拍板：退款窗口给到 2 小时、买家自动确认给到 10 天，两个都是后台可改的默认档，
    // 不是写死的常量——这里只是"没配过时用哪个值"，运营随时可在开关页改。
    public static final int DEFAULT_REFUND_APPROVE_WINDOW_MINUTES = 120;
    public static final int MAX_REFUND_APPROVE_WINDOW_MINUTES = 2880;
    public static final int DEFAULT_SHIP_DEADLINE_HOURS = 72;
    public static final int MAX_SHIP_DEADLINE_HOURS = 720;
    public static final int DEFAULT_BUYER_AUTO_CONFIRM_HOURS = 240;
    public static final int MAX_BUYER_AUTO_CONFIRM_HOURS = 8760;
    public static final int DEFAULT_RATING_WINDOW_DAYS = 15;
    public static final int MAX_RATING_WINDOW_DAYS = 90;

    private final Map<String, Object> values;

    public TradeDeadlinePolicy(Map<String, Object> values) {
        this.values = Map.copyOf(Objects.requireNonNull(values, "values"));
    }

    /** 从设置中心当前解析结果构造（调用方保证拿到的是同一版本快照）。 */
    public static TradeDeadlinePolicy of(ForumSettingsService.Resolved resolved) {
        return new TradeDeadlinePolicy(Objects.requireNonNull(resolved, "resolved").values());
    }

    /**
     * 待支付订单的关闭窗口（V184，分钟）；空 = 不自动关单。
     *
     * <p>与其余键同口径：0 表示"不自动推进"，不在这里兜底成 30 分钟。但支付超时留 0 有实害——
     * 未付款单会永久占着商品的在售位与库存预占，所以写入面（{@code ForumSettingRegistry}）把下界设成 5 分钟，
     * 0 只可能是历史值或人工改库，这时按"不自动关单"如实处理，不偷偷替运营关单。
     */
    public Optional<Duration> paymentWindow() {
        int minutes = clamp(intOf(KEY_PAYMENT_WINDOW_MINUTES, DEFAULT_PAYMENT_WINDOW_MINUTES),
                0, MAX_PAYMENT_WINDOW_MINUTES);
        return minutes <= 0 ? Optional.empty() : Optional.of(Duration.ofMinutes(minutes));
    }

    /**
     * 退款申请自动通过窗口（V187，分钟）：买家申请退款后起算，卖家超时不处理则自动通过退款；空 = 不自动通过。
     *
     * <p>以前这枚窗口借用 {@code CommercePolicy.settlementRetryDelay}（既是退款窗口又是结算重投间隔），
     * 运营改不了、动它还会连带改重投节拍。拆成独立键后：重投间隔留在启动期常量，退款窗口归运营。
     */
    public Optional<Duration> refundApproveWindow() {
        int minutes = clamp(intOf(KEY_REFUND_APPROVE_WINDOW_MINUTES, DEFAULT_REFUND_APPROVE_WINDOW_MINUTES),
                0, MAX_REFUND_APPROVE_WINDOW_MINUTES);
        return minutes <= 0 ? Optional.empty() : Optional.of(Duration.ofMinutes(minutes));
    }

    /** 卖家发货时限：从买家付款成功起算；0 = 不自动关单。 */
    public Optional<Instant> shipDeadline(Instant paidAt) {
        return paidAt == null ? Optional.empty() : shipDeadlineWindow().map(paidAt::plus);
    }

    /** 发货窗口本身：热供值端口用 Duration 表达，0 返回 empty（不自动）。 */
    public Optional<Duration> shipDeadlineWindow() {
        return positiveWindow(hours(KEY_SHIP_DEADLINE_HOURS, DEFAULT_SHIP_DEADLINE_HOURS, MAX_SHIP_DEADLINE_HOURS));
    }

    /** 买家自动确认收货：从卖家发货起算；0 = 不自动。 */
    public Optional<Instant> buyerAutoConfirmAt(Instant shippedAt) {
        return shippedAt == null ? Optional.empty() : buyerAutoConfirmWindow().map(shippedAt::plus);
    }

    /** 买家自动确认窗口本身；0 返回 empty。 */
    public Optional<Duration> buyerAutoConfirmWindow() {
        return positiveWindow(hours(KEY_BUYER_AUTO_CONFIRM_HOURS, DEFAULT_BUYER_AUTO_CONFIRM_HOURS,
                MAX_BUYER_AUTO_CONFIRM_HOURS));
    }

    /**
     * 二手评价窗口（天，2026-11-14）：完结后这么多天内可提交评价；空 = 不设限（完结后随时可评）。
     *
     * <p>与其余窗口相反，这里 0 表示<b>放开</b>而不是关闭——评价是买家的正向动作，写死一个截止日只会
     * 让"忘了评"变成永久不能评；真要禁评应当停用评价端点，不在这个配置里表达。
     */
    public Optional<Duration> ratingWindow() {
        int days = clamp(intOf(KEY_RATING_WINDOW_DAYS, DEFAULT_RATING_WINDOW_DAYS), 0, MAX_RATING_WINDOW_DAYS);
        return days <= 0 ? Optional.empty() : Optional.of(Duration.ofDays(days));
    }

    /** 评价截止时刻 = 完结时刻 + 窗口；窗口关闭（0）或未完结点都返回空。 */
    public Optional<Instant> ratingDeadline(Instant completedAt) {
        if (completedAt == null) {
            return Optional.empty();
        }
        return ratingWindow().map(window -> completedAt.plus(window));
    }

    private Optional<Duration> positiveWindow(int hours) {
        return hours <= 0 ? Optional.empty() : Optional.of(Duration.ofHours(hours));
    }

    private int hours(String key, int fallback, int max) {
        return clamp(intOf(key, fallback), 0, max);
    }

    private int intOf(String key, int fallback) {
        Object raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Number number) {
            return number.intValue();
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException ignored) {
            // 设置项被写成非数字：按默认值处理，不让一笔订单因为一个错字卡死。
            return fallback;
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
