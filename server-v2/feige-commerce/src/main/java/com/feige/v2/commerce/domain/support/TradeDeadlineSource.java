package com.feige.v2.commerce.domain.support;

import java.time.Duration;
import java.util.Optional;

/**
 * 交易时限的热供值口（2026-11-10）：扫描任务每次判定都问它，而不是读启动期 {@code CommercePolicy} 快照。
 *
 * <p>为什么需要这个端口：{@code feige-commerce} 的编译期依赖只有 kernel 与 contracts，
 * 不能直接依赖平台设置中心（{@code ForumSettingsService} / {@code TradeDeadlinePolicy}）。
 * 交付层（feige-bootstrap）把“设置中的小时数 → Duration”的换算接进来，领域侧只消费结果，
 * 从而保持“后台改数字就生效”且不在交易域复制第二套键名口径。
 *
 * <p>{@link Optional#empty()} 一律表示<b>该窗口关闭，不自动推进</b>；调用方不得兜底成默认值。
 * 这与 {@code TradeDeadlinePolicy} 的“0 = 不自动”是同一条口径。
 */
public interface TradeDeadlineSource {

    /**
     * 未接线时的评价窗口回落档（15 天），与 {@code commerce.trade.ratingWindowDays} 的默认值同值。
     * 生产装配恒接线；定义在这里是为了让"读截止"与"判截止"共用同一个数，不在两处各写一个 15。
     */
    Duration DEFAULT_RATING_WINDOW = Duration.ofDays(15);

    /**
     * 待支付订单的关闭时限（V184）；空 = 不自动关单。
     *
     * <p>这条窗口此前写死在 {@code CommercePolicy} 的生产默认值（30 分钟）里，运营改不了：
     * 买家下单后迟迟不付款，单子要么 30 分钟就被关、要么永远挂着——两种都不该是平台替卖家决定的事。
     */
    Optional<Duration> paymentWindow();

    /** 卖家发货时限；空 = 不自动关单。 */
    Optional<Duration> shipmentWindow();

    /** 买家自动确认收货时限；空 = 不自动确认。 */
    Optional<Duration> buyerAutoConfirmWindow();

    /**
     * 退款申请自动通过时限（V187）；空 = 不自动通过（只能卖家自己处理）。
     *
     * <p>以前这条窗口借的是 {@code CommercePolicy.settlementRetryDelay}（同一枚常量还管结算重投间隔），
     * 运营改不了。拆出来后与其余窗口同口径：读热值、空表示关闭，不兜底成 10 分钟。
     */
    Optional<Duration> refundApproveWindow();

    /**
     * 二手评价窗口（2026-11-14）；空 = <b>不设限</b>，完结后随时可评。
     *
     * <p>注意与本口其余方法的空语义相反：评价是买家的正向动作，"0 天"不表达"禁止评价"，
     * 而表达"不设截止"。因此调用方在空值时<b>不得</b>改成"立即禁止"的判定。
     */
    Optional<Duration> ratingWindow();

    /** 未接线的装配（单测与无设置中心的纯领域上下文）：全部窗口都不自动，调用方回落到 {@code CommercePolicy} 静态值。 */
    static TradeDeadlineSource none() {
        return None.INSTANCE;
    }

    enum None implements TradeDeadlineSource {
        INSTANCE;

        @Override
        public Optional<Duration> paymentWindow() {
            return Optional.empty();
        }

        @Override
        public Optional<Duration> shipmentWindow() {
            return Optional.empty();
        }

        @Override
        public Optional<Duration> buyerAutoConfirmWindow() {
            return Optional.empty();
        }

        @Override
        public Optional<Duration> refundApproveWindow() {
            return Optional.empty();
        }

        @Override
        public Optional<Duration> ratingWindow() {
            return Optional.empty();
        }
    }
}
