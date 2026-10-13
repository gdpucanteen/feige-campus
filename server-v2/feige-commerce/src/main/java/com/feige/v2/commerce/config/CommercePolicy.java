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

    public Money riderEarning(Money fee) {
        return netOf(fee, riderFeeBasisPoints);
    }

    /** 违约扣款向上取整到分：风控口径宁可多扣一分，也不让违约变成零成本。 */
    public Money riderBreachPenalty(Money fee) {
        if (fee == null || fee.isZero() || riderBreachPenaltyBasisPoints == 0) {
            return Money.ZERO_CNY;
        }
        long minor = Math.min(roundUp(fee.minor(), riderBreachPenaltyBasisPoints), fee.minor());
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
