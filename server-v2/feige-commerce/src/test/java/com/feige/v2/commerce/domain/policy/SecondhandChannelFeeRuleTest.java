package com.feige.v2.commerce.domain.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

class SecondhandChannelFeeRuleTest {

    @Test
    void defaultFeePolicyHasNoEnabledChannelCostRules() {
        assertThat(SecondhandGlobalSettings.FeePolicy.defaults().channelFeeRules()).isEmpty();
    }

    @Test
    void channelFeeRuleRetainsOperatorConfiguredContractTerms() {
        var rule = new SecondhandGlobalSettings.ChannelFeeRule("WECHAT", true, 60, 3,
                SecondhandChannelFeeCalculator.FeeBasis.PRE_CHANNEL_CHARGE,
                5_000, 3_000, 2_000, 100);

        assertThat(rule.contract()).isEqualTo(new SecondhandChannelFeeCalculator.Contract(60,
                com.feige.v2.kernel.money.Money.ofCnyMinor(3),
                SecondhandChannelFeeCalculator.FeeBasis.PRE_CHANNEL_CHARGE,
                new SecondhandChannelFeeCalculator.Split(5_000, 3_000, 2_000),
                com.feige.v2.kernel.money.Money.ofCnyMinor(100)));
    }

    @Test
    void feePolicyRejectsDuplicateChannelsAndRulesWithInvalidShares() {
        var wechat = new SecondhandGlobalSettings.ChannelFeeRule("WECHAT", false, 0, 0,
                SecondhandChannelFeeCalculator.FeeBasis.PRE_CHANNEL_CHARGE, 10_000, 0, 0, 0);
        var duplicate = new SecondhandGlobalSettings.ChannelFeeRule("WECHAT", false, 0, 0,
                SecondhandChannelFeeCalculator.FeeBasis.PRE_CHANNEL_CHARGE, 10_000, 0, 0, 0);
        assertThatThrownBy(() -> new SecondhandGlobalSettings.FeePolicy(0, 0, 0, 0,
                List.of(wechat, duplicate))).isInstanceOf(RuntimeException.class);

        assertThatThrownBy(() -> new SecondhandGlobalSettings.ChannelFeeRule("WECHAT", false, 0, 0,
                SecondhandChannelFeeCalculator.FeeBasis.PRE_CHANNEL_CHARGE, 10_000, 0, 1, 0))
                .isInstanceOf(RuntimeException.class);
    }
}
