package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 交易节点时限（V183）：兜底放款等待与举证窗的取值域与默认值，越界必须在域对象层就被拒。 */
class SecondhandTradeNodeSettingsTest {

    @Test
    @DisplayName("没配过 = 7 天 / 48 小时，且按天/小时数原样换算出 Duration")
    void defaultsAreSevenDaysAndFortyEightHours() {
        assertThat(SecondhandTradeNodeSettings.DEFAULTS.autoReleaseGraceDays()).isEqualTo(7);
        assertThat(SecondhandTradeNodeSettings.DEFAULTS.evidenceHours()).isEqualTo(48);
        assertThat(SecondhandTradeNodeSettings.DEFAULTS.autoReleaseGrace()).isEqualTo(Duration.ofDays(7));
        assertThat(SecondhandTradeNodeSettings.DEFAULTS.evidenceWindow()).isEqualTo(Duration.ofHours(48));
    }

    @Test
    @DisplayName("上下边界都收得下：1 天 / 1 小时 与 30 天 / 168 小时")
    void acceptsBoundaryValues() {
        SecondhandTradeNodeSettings lowest = SecondhandTradeNodeSettings.of(1, 1);
        assertThat(lowest.autoReleaseGrace()).isEqualTo(Duration.ofDays(1));
        assertThat(lowest.evidenceWindow()).isEqualTo(Duration.ofHours(1));

        SecondhandTradeNodeSettings highest = SecondhandTradeNodeSettings.of(30, 168);
        assertThat(highest.autoReleaseGrace()).isEqualTo(Duration.ofDays(30));
        assertThat(highest.evidenceWindow()).isEqualTo(Duration.ofHours(168));
    }

    @Test
    @DisplayName("越界直接拒：兜底 0/31 天、举证 0/169 小时都是 VALIDATION_FAILED")
    void rejectsOutOfRange() {
        for (int[] pair : new int[][] {{0, 48}, {31, 48}, {7, 0}, {7, 169}}) {
            assertThatThrownBy(() -> SecondhandTradeNodeSettings.of(pair[0], pair[1]))
                    .as("grace=%d evidence=%d", pair[0], pair[1])
                    .isInstanceOf(V2Exception.class)
                    .extracting(ex -> ((V2Exception) ex).errorCode())
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
    }
}
