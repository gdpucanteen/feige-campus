package com.feige.v2.infrastructure.db.platform;

import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.platform.port.NotificationPreferenceGateway;
import com.feige.v2.social.domain.Notification.NotificationAction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P1-5 一致性穷举：站内行静音映射（mutedByUserSwitch）与渠道投递侧
 * withUserSwitches 的映射必须同源——两边各自演化分叉时，这里立刻红。
 */
@DisplayName("通知总开关→站内行静音映射与渠道侧同源（P1-5）")
class JooqNotificationMuteQueryAdapterTest {

    @Test
    @DisplayName("穷举 10 action × 32 开关组合：站内行静音判定 == 渠道侧折叠（命名空间感知）")
    void mappingMatchesChannelSideExhaustively() {
        // 社交 action 与平台 kind 是两套词汇：SYSTEM ↔ SYSTEM_ANNOUNCEMENT 指同一开关大类，
        // 其余受辖 action 与平台 kind 同名。逐组合断言"同一开关组合下，社交站内行与平台渠道
        // 对同一用户意图的静音判定一致"。
        java.util.Map<NotificationAction, String> platformKind = java.util.Map.of(
                NotificationAction.COMMENT, "COMMENT",
                NotificationAction.REPLY, "COMMENT",
                NotificationAction.LIKE, "LIKE",
                NotificationAction.DIRECT_MESSAGE, "DIRECT_MESSAGE",
                NotificationAction.FOLLOW, "FOLLOW",
                NotificationAction.SYSTEM, "SYSTEM_ANNOUNCEMENT");

        for (NotificationAction action : EnumSet.allOf(NotificationAction.class)) {
            String kind = platformKind.get(action);
            if (kind == null) {
                continue; // COLLECT/REPOST/REPORT/MENTION 不受总开关管辖，见下一用例
            }
            for (int mask = 0; mask < 32; mask++) {
                boolean commentEnabled = (mask & 1) != 0;
                boolean likeEnabled = (mask & 2) != 0;
                boolean messageEnabled = (mask & 4) != 0;
                boolean followEnabled = (mask & 8) != 0;
                boolean announcementEnabled = (mask & 16) != 0;

                boolean adapterMuted = JooqNotificationMuteQueryAdapter.mutedByUserSwitch(action,
                        commentEnabled, likeEnabled, messageEnabled, followEnabled, announcementEnabled);
                boolean channelMuted = NotificationPreferenceGateway.withUserSwitches(Set.of(),
                        commentEnabled, likeEnabled, messageEnabled, followEnabled, announcementEnabled)
                        .contains(kind);

                assertThat(adapterMuted)
                        .as("%s(平台 kind=%s) × 开关组合 %d：站内行与渠道侧静音判定必须一致", action, kind, mask)
                        .isEqualTo(channelMuted);
            }
        }
    }

    @Test
    @DisplayName("缺行/无开关管辖的 action 不被总开关静音（COLLECT/REPOST/REPORT/MENTION）")
    void unmanagedActionsNeverMutedBySwitches() {
        for (NotificationAction action : EnumSet.of(NotificationAction.COLLECT, NotificationAction.REPOST,
                NotificationAction.REPORT, NotificationAction.MENTION)) {
            assertThat(JooqNotificationMuteQueryAdapter.mutedByUserSwitch(action, false, false, false, false, false))
                    .as("%s 不受总开关管辖", action).isFalse();
        }
    }
}
