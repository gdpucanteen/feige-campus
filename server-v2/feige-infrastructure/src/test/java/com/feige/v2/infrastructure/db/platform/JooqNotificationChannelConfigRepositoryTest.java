package com.feige.v2.infrastructure.db.platform;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.V2Exception;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** P1-8：inApp 站内兜底渠道恒开不变式——写入侧拒绝关闭、读侧归一历史行。 */
@DisplayName("通知渠道 inApp 恒开不变式（P1-8）")
class JooqNotificationChannelConfigRepositoryTest {

    @Test
    @DisplayName("写入侧：显式 inApp=false 拒绝（400）")
    void writeSideRejectsExplicitFalse() {
        assertThatThrownBy(() -> JooqNotificationChannelConfigRepository.enforceInAppAlwaysOn(
                "{\"subscribe\":true,\"official\":false,\"inApp\":false}"))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("写入侧：缺省/显式 true 放行")
    void writeSideAllowsMissingOrTrue() {
        assertThatCode(() -> JooqNotificationChannelConfigRepository.enforceInAppAlwaysOn("{}"))
                .doesNotThrowAnyException();
        assertThatCode(() -> JooqNotificationChannelConfigRepository.enforceInAppAlwaysOn(
                "{\"inApp\":true}"))
                .doesNotThrowAnyException();
    }
}
