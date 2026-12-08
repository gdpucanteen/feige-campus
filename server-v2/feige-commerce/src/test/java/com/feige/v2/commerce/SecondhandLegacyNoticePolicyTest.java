package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SecondhandLegacyNoticePolicyTest {

    @Test
    @DisplayName("历史匿名提醒策略默认每 7 天提醒一次、最多 3 次、首提醒后给 30 天处理期并保持私密")
    void defaultsToBoundedPrivateNoticePolicy() {
        assertThat(SecondhandLegacyNoticePolicy.DEFAULTS).isEqualTo(
                new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                        SecondhandLegacyNoticePolicy.OverdueAction.KEEP_PRIVATE));
    }

    @Test
    @DisplayName("提醒周期、次数、处理期和逾期动作都校验边界")
    void rejectsOutOfRangePolicy() {
        assertThatThrownBy(() -> new SecondhandLegacyNoticePolicy(true, 0, 3, 30,
                SecondhandLegacyNoticePolicy.OverdueAction.KEEP_PRIVATE)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new SecondhandLegacyNoticePolicy(true, 168, 11, 30,
                SecondhandLegacyNoticePolicy.OverdueAction.KEEP_PRIVATE)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new SecondhandLegacyNoticePolicy(true, 168, 3, 0,
                SecondhandLegacyNoticePolicy.OverdueAction.KEEP_PRIVATE)).isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("提醒按已成功送达次数、最后送达时刻和首次处理期限决定是否发送")
    void schedulesOnlyDueRemindersWithinResponseWindow() {
        var first = Instant.parse("2026-12-01T00:00:00Z");
        assertThat(SecondhandLegacyNoticePolicy.DEFAULTS.reminderDue(0, null, null, first)).isTrue();
        assertThat(SecondhandLegacyNoticePolicy.DEFAULTS.reminderDue(1, first, first.plusSeconds(1),
                first.plusSeconds(3600))).isFalse();
        assertThat(SecondhandLegacyNoticePolicy.DEFAULTS.reminderDue(1, first, first,
                first.plusSeconds(168 * 3600L))).isTrue();
        assertThat(SecondhandLegacyNoticePolicy.DEFAULTS.reminderDue(3, first, first,
                first.plusSeconds(168 * 3600L))).isFalse();
        assertThat(SecondhandLegacyNoticePolicy.DEFAULTS.reminderDue(1, first, first,
                first.plusSeconds(30 * 86400L))).isFalse();
    }
}
