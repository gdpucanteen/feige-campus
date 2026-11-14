package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import com.feige.v2.commerce.domain.policy.SecondhandTradeTiming;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 议价时限（V182）：两个窗口的取值域与默认值，越界必须在域对象层就被拒。 */
class SecondhandTradeTimingTest {

    @Test
    @DisplayName("没配过 = 24 小时 / 2 小时，且按小时数原样换算出 Duration")
    void defaultsAreTwentyFourAndTwoHours() {
        assertThat(SecondhandTradeTiming.DEFAULTS.offerTtlHours()).isEqualTo(24);
        assertThat(SecondhandTradeTiming.DEFAULTS.acceptedTtlHours()).isEqualTo(2);
        assertThat(SecondhandTradeTiming.DEFAULTS.offerTtl()).isEqualTo(Duration.ofHours(24));
        assertThat(SecondhandTradeTiming.DEFAULTS.acceptedTtl()).isEqualTo(Duration.ofHours(2));
    }

    @Test
    @DisplayName("两个窗口的上下边界都收得下：1/1 与 72/24")
    void acceptsBoundaryValues() {
        SecondhandTradeTiming lowest = SecondhandTradeTiming.of(1, 1);
        assertThat(lowest.offerTtl()).isEqualTo(Duration.ofHours(1));
        assertThat(lowest.acceptedTtl()).isEqualTo(Duration.ofHours(1));

        SecondhandTradeTiming highest = SecondhandTradeTiming.of(72, 24);
        assertThat(highest.offerTtl()).isEqualTo(Duration.ofHours(72));
        assertThat(highest.acceptedTtl()).isEqualTo(Duration.ofHours(24));
    }

    @Test
    @DisplayName("越界直接拒：还价 0/73、接受后 0/25 都是 VALIDATION_FAILED")
    void rejectsOutOfRange() {
        for (int[] pair : new int[][] {{0, 2}, {73, 2}, {24, 0}, {24, 25}}) {
            assertThatThrownBy(() -> SecondhandTradeTiming.of(pair[0], pair[1]))
                    .as("offer=%d accepted=%d", pair[0], pair[1])
                    .isInstanceOf(V2Exception.class)
                    .extracting(ex -> ((V2Exception) ex).errorCode())
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
    }
}
