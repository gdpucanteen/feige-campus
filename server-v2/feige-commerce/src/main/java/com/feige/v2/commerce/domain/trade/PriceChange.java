package com.feige.v2.commerce.domain.trade;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 卖家降价事实：应用层据此给订阅降价提醒的用户发通知，并使"改价"本身成为可追溯记录，
 * 而不是悄悄覆盖订单金额。
 */
public record PriceChange(
        PublicId changeId,
        PublicId orderId,
        long tenantId,
        Money fromPrice,
        Money toPrice,
        PublicId changedBy,
        Instant at) {

    public PriceChange {
        changeId = Objects.requireNonNull(changeId, "changeId");
        orderId = Objects.requireNonNull(orderId, "orderId");
        changedBy = Objects.requireNonNull(changedBy, "changedBy");
        at = Objects.requireNonNull(at, "at");
        if (fromPrice == null || toPrice == null) {
            throw ErrorCode.VALIDATION_FAILED.of("改价记录必须包含前后金额");
        }
        if (!fromPrice.currency().equals(toPrice.currency())) {
            throw ErrorCode.VALIDATION_FAILED.of("改价前后币种不一致");
        }
        if (toPrice.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("改价后的金额不得为负: " + toPrice);
        }
        if (toPrice.isGreaterThan(fromPrice)) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("改价只允许下调: " + fromPrice + " → " + toPrice);
        }
    }

    public Money reduction() {
        return fromPrice.subtractOrNegative(toPrice);
    }
}
