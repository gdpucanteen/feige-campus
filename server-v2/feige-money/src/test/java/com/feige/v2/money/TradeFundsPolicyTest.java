package com.feige.v2.money;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.money.config.TradeFundsPolicy;

/**
 * 交易资金模式的判据：撮合模式下平台不代收交易款，但平台自营标的仍可收款。
 */
@DisplayName("交易资金模式：撮合模式不代收交易款")
class TradeFundsPolicyTest {

    @Test
    @DisplayName("缺省与非法值一律按撮合处理，不静默回落到代收")
    void unknownValuesFallBackToMatchOnly() {
        assertThat(TradeFundsPolicy.normalize(null)).isEqualTo(TradeFundsPolicy.MODE_MATCH_ONLY);
        assertThat(TradeFundsPolicy.normalize("  ")).isEqualTo(TradeFundsPolicy.MODE_MATCH_ONLY);
        assertThat(TradeFundsPolicy.normalize("match-only")).isEqualTo(TradeFundsPolicy.MODE_MATCH_ONLY);
        assertThat(TradeFundsPolicy.normalize("matchonly")).isEqualTo(TradeFundsPolicy.MODE_MATCH_ONLY);
        assertThat(TradeFundsPolicy.normalize("platform_collect")).isEqualTo(TradeFundsPolicy.MODE_PLATFORM_COLLECT);
        assertThat(TradeFundsPolicy.normalize("collect")).isEqualTo(TradeFundsPolicy.MODE_PLATFORM_COLLECT);
        assertThat(TradeFundsPolicy.normalize("MATCH_ONLY"))
                .isEqualTo(TradeFundsPolicy.MODE_MATCH_ONLY);
        assertThat(TradeFundsPolicy.normalize("靠")).isEqualTo(TradeFundsPolicy.MODE_MATCH_ONLY);
    }

    @Test
    @DisplayName("撮合模式拦四类代收：充值 / 二手 / 跑腿 / 打赏")
    void matchOnlyBlocksPlatformCollectionBizTypes() {
        for (String bizType : new String[] {"WALLET_TOP_UP", "SECONDHAND", "ERRAND", "TIP"}) {
            assertThat(TradeFundsPolicy.blocksCollection(TradeFundsPolicy.MODE_MATCH_ONLY, bizType))
                    .as(bizType)
                    .isTrue();
        }
    }

    @Test
    @DisplayName("撮合模式不拦平台自营标的：会员 / AI 次数 / 活动票款 / 积分兑换")
    void matchOnlyKeepsPlatformOwnedBizTypes() {
        for (String bizType : new String[] {"VIP", "AI_TOKEN", "ACTIVITY", "SCORE_REDEEM"}) {
            assertThat(TradeFundsPolicy.blocksCollection(TradeFundsPolicy.MODE_MATCH_ONLY, bizType))
                    .as(bizType)
                    .isFalse();
        }
    }

    @Test
    @DisplayName("代收模式下不拦任何业务类型")
    void platformCollectModeAllowsEverything() {
        for (String bizType : new String[] {"WALLET_TOP_UP", "SECONDHAND", "ERRAND", "TIP", "VIP"}) {
            assertThat(TradeFundsPolicy.blocksCollection(TradeFundsPolicy.MODE_PLATFORM_COLLECT, bizType))
                    .as(bizType)
                    .isFalse();
        }
    }

    /** 2026-11-12 回归：V23 之前的充值单 biz_type 为空，判据不能对空值 `requireNonNull` 抛 500。 */
    @Test
    @DisplayName("业务类型为空不是代收类型：两种模式下都不拦、也不抛异常")
    void blankBizTypeIsNeverBlocked() {
        for (String mode : new String[] {TradeFundsPolicy.MODE_MATCH_ONLY, TradeFundsPolicy.MODE_PLATFORM_COLLECT}) {
            assertThat(TradeFundsPolicy.blocksCollection(mode, null)).as("null/" + mode).isFalse();
            assertThat(TradeFundsPolicy.blocksCollection(mode, "  ")).as("blank/" + mode).isFalse();
        }
    }
}
