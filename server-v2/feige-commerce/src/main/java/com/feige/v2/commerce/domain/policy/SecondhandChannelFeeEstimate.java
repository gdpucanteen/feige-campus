package com.feige.v2.commerce.domain.policy;

import java.util.Objects;

/** 随单冻结的渠道成本估算及其规则版本。 */
public record SecondhandChannelFeeEstimate(long settingsVersion, SecondhandGlobalSettings.ChannelFeeRule rule,
        SecondhandChannelFeeCalculator.Quote amounts) {

    public SecondhandChannelFeeEstimate {
        if (settingsVersion < 1) throw new IllegalArgumentException("settingsVersion must be positive");
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(amounts, "amounts");
        if (!rule.enabled()) throw new IllegalArgumentException("estimate requires an enabled rule");
    }

    public static SecondhandChannelFeeEstimate calculate(long settingsVersion,
            SecondhandGlobalSettings.ChannelFeeRule rule, SecondhandFeeBreakdown fees) {
        return new SecondhandChannelFeeEstimate(settingsVersion, rule, SecondhandChannelFeeCalculator.quote(
                fees.buyerTotal(), fees.sellerNet(), fees.platformRevenue(), rule.contract()));
    }
}
