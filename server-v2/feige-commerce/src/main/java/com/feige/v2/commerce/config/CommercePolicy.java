package com.feige.v2.commerce.config;

import java.time.Duration;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 交易上下文的全部可调策略集中在此，由装配层（feige-bootstrap / feige-web）注入。
 *
 * <p>领域与 application 层不留任何硬编码时限或费率：超时窗口写死会让"调整风控口径"变成一次发版，
 * 而费率口径必须由配置声明并写入审计，才能对账。
 *
 * <p>V147 起跑腿的接单/取货/送达窗口与骑手抽成/违约比例由配置中心按校发布、下单冻结进订单快照
 * （{@code ErrandFulfillmentPolicy}）。{@code riderFeeBasisPoints}、{@code riderBreachPenaltyBasisPoints}
 * 与 {@link OrderTimeoutPolicy} 的三个 rider 窗口不再被运行时读取；位置参数被全仓测试夹具共享，
 * 这里只收口语义、不动形状，清理单独做。同类：{@code sellerFeeBasisPoints} 只服务"无费率快照回落"
 * （生产装配恒提供快照仓，结算按 {@code SecondhandGlobalSettings.FeePolicy} 冻结口径走快照），
 * 二手佣金的运营真源是二手全局设置面板，不是本字段的 200。
 *
 * @param systemOperatorId 系统执行者身份（超时任务、回调消费），必须在部署配置里显式声明，
 *                         使"谁做了这次自动确认"可追溯到服务账号而不是 null
 */
public record CommercePolicy(
        OrderTimeoutPolicy timeouts,
        int sellerFeeBasisPoints,
        int riderFeeBasisPoints,
        int riderBreachPenaltyBasisPoints,
        Duration settlementRetryWindow,
        Duration settlementRetryDelay,
        PublicId systemOperatorId) {

    private static final int BASIS_POINTS_MAX = 10_000;

    public CommercePolicy {
        timeouts = Objects.requireNonNull(timeouts, "timeouts");
        Invariant.check(sellerFeeBasisPoints >= 0 && sellerFeeBasisPoints <= BASIS_POINTS_MAX,
                ErrorCode.VALIDATION_FAILED, "卖家佣金费率必须在 0~10000 万分点之间: " + sellerFeeBasisPoints);
        Invariant.check(riderFeeBasisPoints >= 0 && riderFeeBasisPoints <= BASIS_POINTS_MAX,
                ErrorCode.VALIDATION_FAILED, "骑手佣金费率必须在 0~10000 万分点之间: " + riderFeeBasisPoints);
        Invariant.check(riderBreachPenaltyBasisPoints >= 0 && riderBreachPenaltyBasisPoints <= BASIS_POINTS_MAX,
                ErrorCode.VALIDATION_FAILED, "违约扣款比例必须在 0~10000 万分点之间: " + riderBreachPenaltyBasisPoints);
        Invariant.checkPositive(settlementRetryWindow, "settlementRetryWindow");
        Invariant.checkPositive(settlementRetryDelay, "settlementRetryDelay");
        systemOperatorId = Objects.requireNonNull(systemOperatorId, "systemOperatorId");
    }

    public CommercePolicy(Duration reservationWindow, Duration paymentWindow, Duration shipmentWindow,
                          Duration riderAcceptanceWindow, Duration autoConfirmAfterShipment, Duration evidenceWindow,
                          Duration riderPickupWindow, Duration riderDeliveryWindow,
                          int sellerFeeBasisPoints, int riderFeeBasisPoints, int riderBreachPenaltyBasisPoints,
                          Duration settlementRetryWindow, Duration settlementRetryDelay, PublicId systemOperatorId) {
        this(new OrderTimeoutPolicy(reservationWindow, paymentWindow, shipmentWindow, riderAcceptanceWindow,
                autoConfirmAfterShipment, evidenceWindow, riderPickupWindow, riderDeliveryWindow),
                sellerFeeBasisPoints, riderFeeBasisPoints,
                riderBreachPenaltyBasisPoints, settlementRetryWindow, settlementRetryDelay, systemOperatorId);
    }

    /** 担保放款给卖家的净额：佣金向下取整到分，余额留在担保持有账户，避免出现半个分的资金。 */
    public Money sellerPayout(Money grossHeld) {
        return netOf(grossHeld, sellerFeeBasisPoints);
    }

    /** 骑手净收益：比例取订单快照（V147）；佣金向下取整到分，余额留在担保持有账户。 */
    public Money riderEarning(Money fee, int commissionBasisPoints) {
        return netOf(fee, commissionBasisPoints);
    }

    /** 终止补偿下限：2 元（200 分）。人力已经付出，一单再小也不该拿 0。 */
    public static final long RIDER_COMPENSATION_FLOOR_MINOR = 200L;

    /**
     * 已取货后终止给骑手的补偿（owner 2026-11-14）：按该单骑手应得收入的 50% 计，
     * 不足 2 元按 2 元，但一律不超过本单跑腿费全款。
     *
     * <p>是"补一半的活已经干了"，不是"赔整单"：骑手取货后跑了半程，50% 是这一趟
     * 已发生劳动的作价；下限 2 元兜住"小额单补偿四舍五入成 0"；上限压在全单，
     * 避免补偿高于这一单本身的收入。
     */
    public Money riderCompensation(Money fee, Money earning) {
        if (fee == null || !fee.isPositive()) {
            return Money.ZERO_CNY;
        }
        long half = earning == null ? 0L : Math.multiplyExact(earning.minor(), 5_000L) / BASIS_POINTS_MAX;
        long floor = Math.min(RIDER_COMPENSATION_FLOOR_MINOR, fee.minor());
        long minor = Math.min(Math.max(half, floor), fee.minor());
        return Money.ofMinor(minor, fee.currency());
    }

    /** 违约扣款：比例取订单快照（V147），0 = 本单不扣；向上取整到分，风控口径宁可多扣一分。 */
    public Money riderBreachPenalty(Money fee, int penaltyBasisPoints) {
        if (fee == null || fee.isZero() || penaltyBasisPoints == 0) {
            return Money.ZERO_CNY;
        }
        long minor = Math.min(roundUp(fee.minor(), penaltyBasisPoints), fee.minor());
        return Money.ofMinor(minor, fee.currency());
    }

    private Money netOf(Money gross, int basisPoints) {
        if (gross == null || gross.isZero()) {
            return Money.ZERO_CNY;
        }
        long feeMinor = Math.multiplyExact(gross.minor(), basisPoints) / BASIS_POINTS_MAX;
        return Money.ofMinor(gross.minor() - feeMinor, gross.currency());
    }

    private static long roundUp(long minor, int basisPoints) {
        long product = Math.multiplyExact(minor, basisPoints);
        return (product + BASIS_POINTS_MAX - 1) / BASIS_POINTS_MAX;
    }
}
