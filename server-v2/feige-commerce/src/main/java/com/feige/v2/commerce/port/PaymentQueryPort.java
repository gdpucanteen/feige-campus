package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 支付事实查询：交易域不得相信任何"支付成功"的口头声明，回执必须能与支付上下文的持久化事实对上。
 *
 * <p>{@link #findPayment} 用于复核金额与账户；{@link #settlementAccountOf} 把用户映射到其在资金域的结算账户，
 * 交易域因此可以生成合法的 {@code SettlementCommand} 而不需要知道账户余额怎么算。
 */
public interface PaymentQueryPort {

    Optional<PaymentFacts> findPayment(PublicId paymentId);

    /** 用户在该租户下的结算账户；不存在时抛 {@link ErrorCode#RESOURCE_NOT_FOUND}，不得静默返回 null。 */
    PublicId settlementAccountOf(long tenantId, PublicId userId);

    record PaymentFacts(
            PublicId paymentId,
            PublicId orderId,
            long tenantId,
            Money paidAmount,
            PublicId payerAccountId,
            PublicId holdingAccountId,
            Instant succeededAt,
            String channelReference) {

        public PaymentFacts {
            paymentId = Objects.requireNonNull(paymentId, "paymentId");
            orderId = Objects.requireNonNull(orderId, "orderId");
            paidAmount = Objects.requireNonNull(paidAmount, "paidAmount");
            payerAccountId = Objects.requireNonNull(payerAccountId, "payerAccountId");
            holdingAccountId = Objects.requireNonNull(holdingAccountId, "holdingAccountId");
            succeededAt = Objects.requireNonNull(succeededAt, "succeededAt");
            if (tenantId <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("支付事实缺少租户归属");
            }
        }
    }
}
