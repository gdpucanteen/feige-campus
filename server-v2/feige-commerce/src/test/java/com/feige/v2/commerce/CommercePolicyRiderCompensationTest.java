package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 已取货后终止的骑手补偿口径（owner 2026-11-14）：应得收入 50%、下限 2 元、上限本单全款。
 *
 * <p>纯口径测试，不碰订单聚合：这里只钉三件事——半程劳动按一半计价、再小的单也给 2 元、
 * 任何情况下都不超过这一趟的跑腿费本身。
 */
class CommercePolicyRiderCompensationTest {

    private static final CommercePolicy POLICY = new CommercePolicy(Duration.ofMinutes(15),
            Duration.ofMinutes(30), Duration.ofDays(3), Duration.ofHours(2), Duration.ofDays(1),
            Duration.ofDays(2), Duration.ofHours(2), Duration.ofHours(4), 200, 300, 100,
            Duration.ofHours(6), Duration.ofMinutes(10), PublicId.random());

    @Test
    @DisplayName("按应得收入的 50%：1500 分运费、抽成 3% → 应得 1455，补 727")
    void halfOfEarning() {
        assertThat(POLICY.riderCompensation(Money.ofCnyMinor(1_500L), Money.ofCnyMinor(1_455L)))
                .isEqualTo(Money.ofCnyMinor(727L));
    }

    @Test
    @DisplayName("最低 2 元：小额单的 50% 不足 200 分时按 200 分补")
    void floorIsTwoYuan() {
        assertThat(POLICY.riderCompensation(Money.ofCnyMinor(1_500L), Money.ofCnyMinor(300L)))
                .isEqualTo(Money.ofCnyMinor(200L));
    }

    @Test
    @DisplayName("上限是全单：运费本身不足 2 元时，补到全单为止，不出现补偿高于收入")
    void neverExceedsFee() {
        assertThat(POLICY.riderCompensation(Money.ofCnyMinor(100L), Money.ofCnyMinor(90L)))
                .isEqualTo(Money.ofCnyMinor(100L));
    }
}
