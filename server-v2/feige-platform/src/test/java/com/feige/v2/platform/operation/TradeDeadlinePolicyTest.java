package com.feige.v2.platform.operation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 交易时限换算：默认值、边界、0=不自动、错字回落（只覆盖仍在用的窗口；六个死键已于 2026-11-14 删除）。 */
@DisplayName("交易时限换算")
class TradeDeadlinePolicyTest {

    private static final Instant T0 = Instant.parse("2026-11-10T02:00:00Z");

    private static TradeDeadlinePolicy policy(Map<String, Object> overrides) {
        return new TradeDeadlinePolicy(overrides);
    }

    @Test
    @DisplayName("默认值：30 分钟支付超时 / 120 分钟退款窗口 / 72h 发货 / 240h 买家自动收货 / 15 天评价窗口")
    void defaults() {
        TradeDeadlinePolicy p = policy(Map.of());
        assertThat(p.paymentWindow()).contains(Duration.ofMinutes(30));
        assertThat(p.refundApproveWindow()).as("退款自动审核默认 120 分钟（2 小时，给卖家留处理时间），不再借用结算重投那枚常量")
                .contains(Duration.ofMinutes(120));
        assertThat(p.shipDeadline(T0)).contains(T0.plus(Duration.ofHours(72)));
        assertThat(p.shipDeadlineWindow()).contains(Duration.ofHours(72));
        assertThat(p.buyerAutoConfirmAt(T0)).contains(T0.plus(Duration.ofHours(240)));
        assertThat(p.buyerAutoConfirmWindow()).contains(Duration.ofHours(240));
        assertThat(p.ratingWindow()).as("二手评价默认 15 天（2026-11-14 新增；行业主流 15 天）")
                .contains(Duration.ofDays(15));
        assertThat(p.ratingDeadline(T0)).contains(T0.plus(Duration.ofDays(15)));
    }

    @Test
    @DisplayName("0 = 不自动，返回空而不是某个兜底默认值")
    void zeroMeansNever() {
        Map<String, Object> v = new HashMap<>();
        v.put(TradeDeadlinePolicy.KEY_SHIP_DEADLINE_HOURS, 0);
        v.put(TradeDeadlinePolicy.KEY_BUYER_AUTO_CONFIRM_HOURS, 0);
        v.put(TradeDeadlinePolicy.KEY_PAYMENT_WINDOW_MINUTES, 0);
        TradeDeadlinePolicy p = policy(v);
        assertThat(p.paymentWindow()).isEmpty();
        assertThat(p.shipDeadline(T0)).isEmpty();
        assertThat(p.shipDeadlineWindow()).isEmpty();
        assertThat(p.buyerAutoConfirmAt(T0)).isEmpty();
        assertThat(p.buyerAutoConfirmWindow()).isEmpty();
    }

    @Test
    @DisplayName("超界截断：负数按 0、超大按注册表上限，不抛异常")
    void clampsOutOfRange() {
        Map<String, Object> v = new HashMap<>();
        v.put(TradeDeadlinePolicy.KEY_SHIP_DEADLINE_HOURS, -5);
        v.put(TradeDeadlinePolicy.KEY_BUYER_AUTO_CONFIRM_HOURS, 99_999);
        TradeDeadlinePolicy p = policy(v);
        assertThat(p.shipDeadline(T0)).isEmpty();
        assertThat(p.shipDeadlineWindow()).isEmpty();
        assertThat(p.buyerAutoConfirmAt(T0))
                .contains(T0.plus(Duration.ofHours(TradeDeadlinePolicy.MAX_BUYER_AUTO_CONFIRM_HOURS)));
        assertThat(p.buyerAutoConfirmWindow())
                .contains(Duration.ofHours(TradeDeadlinePolicy.MAX_BUYER_AUTO_CONFIRM_HOURS));
    }

    @Test
    @DisplayName("支付超时（V184）：0 按不自动关单返回空，超上限按 1440 分钟截断")
    void paymentWindowRange() {
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_PAYMENT_WINDOW_MINUTES, 0)).paymentWindow()).isEmpty();
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_PAYMENT_WINDOW_MINUTES, -5)).paymentWindow()).isEmpty();
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_PAYMENT_WINDOW_MINUTES, 99_999)).paymentWindow())
                .contains(Duration.ofMinutes(TradeDeadlinePolicy.MAX_PAYMENT_WINDOW_MINUTES));
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_PAYMENT_WINDOW_MINUTES, "45")).paymentWindow())
                .contains(Duration.ofMinutes(45));
    }

    @Test
    @DisplayName("退款自动审核窗口：0/负数=不自动通过，越界夹到上限，字符串数字照收（V187）")
    void refundApproveWindowRange() {
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_REFUND_APPROVE_WINDOW_MINUTES, 0)).refundApproveWindow())
                .as("0 = 不自动通过：卖家的单不能被系统替他退").isEmpty();
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_REFUND_APPROVE_WINDOW_MINUTES, -30)).refundApproveWindow())
                .isEmpty();
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_REFUND_APPROVE_WINDOW_MINUTES, 99_999)).refundApproveWindow())
                .contains(Duration.ofMinutes(TradeDeadlinePolicy.MAX_REFUND_APPROVE_WINDOW_MINUTES));
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_REFUND_APPROVE_WINDOW_MINUTES, "120")).refundApproveWindow())
                .contains(Duration.ofMinutes(120));
    }

    @Test
    @DisplayName("非数字错字回落默认值，null 起算点一律空")
    void badTextFallsBack() {
        TradeDeadlinePolicy p = policy(Map.of(TradeDeadlinePolicy.KEY_SHIP_DEADLINE_HOURS, "七十二"));
        assertThat(p.shipDeadline(T0)).contains(T0.plus(Duration.ofHours(72)));
        assertThat(p.shipDeadline(null)).isEmpty();
        assertThat(p.ratingDeadline(null)).isEmpty();
    }

    @Test
    @DisplayName("从设置中心快照构造：只读 values，不依赖服务实例")
    void fromResolvedSnapshot() {
        ForumSettingsService.Resolved resolved = new ForumSettingsService.Resolved(
                Map.of(TradeDeadlinePolicy.KEY_PAYMENT_WINDOW_MINUTES, 45), 42L);
        TradeDeadlinePolicy p = TradeDeadlinePolicy.of(resolved);
        assertThat(p.paymentWindow()).contains(Duration.ofMinutes(45));
        assertThat(p.buyerAutoConfirmWindow()).contains(Duration.ofHours(240));
    }

    @Test
    @DisplayName("评价窗口（2026-11-14）：0=不设限（与其余键反义）、负数按 0、越界夹到 90 天、字符串数字照收")
    void ratingWindowRange() {
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_RATING_WINDOW_DAYS, 0)).ratingWindow())
                .as("0 = 不设限：评价是买家的正向动作，0 不表达禁止")
                .isEmpty();
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_RATING_WINDOW_DAYS, 0)).ratingDeadline(T0)).isEmpty();
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_RATING_WINDOW_DAYS, -5)).ratingWindow()).isEmpty();
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_RATING_WINDOW_DAYS, 99_999)).ratingWindow())
                .contains(Duration.ofDays(TradeDeadlinePolicy.MAX_RATING_WINDOW_DAYS));
        assertThat(policy(Map.of(TradeDeadlinePolicy.KEY_RATING_WINDOW_DAYS, "30")).ratingDeadline(T0))
                .contains(T0.plus(Duration.ofDays(30)));
        assertThat(policy(Map.of()).ratingDeadline(null)).isEmpty();
    }

    @Test
    @DisplayName("注册表默认值/上下限与策略层常量必须逐格一致：否则页面能存、后端却按另一个数算")
    void registryAndPolicyAgreeOnDefaultsAndBounds() {
        // 两套数字分别管两件事：ENTRIES 的 min/max 是 admin 保存时的校验闸（越界 400），
        // TradeDeadlinePolicy 的 MIN/MAX 是读到脏值时的钳制。两者不一致会出现
        // "页面允许 2880、策略夹到 720" 或"页面只让填 720、策略却认 2880"的两套口径。
        // 默认值同理：页面输入框显示的是 ENTRIES 的默认，扫描实际按策略默认算。
        assertAgrees(ForumSettingRegistry.COMMERCE_TRADE_PAYMENT_WINDOW_MINUTES,
                TradeDeadlinePolicy.DEFAULT_PAYMENT_WINDOW_MINUTES,
                TradeDeadlinePolicy.MIN_PAYMENT_WINDOW_MINUTES,
                TradeDeadlinePolicy.MAX_PAYMENT_WINDOW_MINUTES);
        assertAgrees(ForumSettingRegistry.COMMERCE_TRADE_REFUND_APPROVE_WINDOW_MINUTES,
                TradeDeadlinePolicy.DEFAULT_REFUND_APPROVE_WINDOW_MINUTES,
                0,
                TradeDeadlinePolicy.MAX_REFUND_APPROVE_WINDOW_MINUTES);
        assertAgrees(ForumSettingRegistry.COMMERCE_TRADE_SHIP_DEADLINE_HOURS,
                TradeDeadlinePolicy.DEFAULT_SHIP_DEADLINE_HOURS,
                0,
                TradeDeadlinePolicy.MAX_SHIP_DEADLINE_HOURS);
        assertAgrees(ForumSettingRegistry.COMMERCE_TRADE_BUYER_AUTO_CONFIRM_HOURS,
                TradeDeadlinePolicy.DEFAULT_BUYER_AUTO_CONFIRM_HOURS,
                0,
                TradeDeadlinePolicy.MAX_BUYER_AUTO_CONFIRM_HOURS);
        assertAgrees(ForumSettingRegistry.COMMERCE_TRADE_RATING_WINDOW_DAYS,
                TradeDeadlinePolicy.DEFAULT_RATING_WINDOW_DAYS,
                0,
                TradeDeadlinePolicy.MAX_RATING_WINDOW_DAYS);
    }

    private static void assertAgrees(String key, int defaultMinutesOrHours, int min, int max) {
        ForumSettingRegistry.Entry entry = ForumSettingRegistry.ENTRIES.stream()
                .filter(e -> e.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new AssertionError("注册表未登记 " + key));
        assertThat(((Number) entry.defaultValue()).intValue())
                .as("%s 的默认值：ENTRIES 与策略常量必须同值", key)
                .isEqualTo(defaultMinutesOrHours);
        assertThat(entry.min().intValue()).as("%s 的下限", key).isEqualTo(min);
        assertThat(entry.max().intValue()).as("%s 的上限", key).isEqualTo(max);
    }
}
