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

    @Test
    @DisplayName("跳转页面模板：含占位符拒绝（投递侧无 targetId，渲染出来是坏链接）")
    void routeTemplateWithPlaceholderRejected() {
        assertThatThrownBy(() -> JooqNotificationChannelConfigRepository.enforceNoPlaceholder(
                "/pages/trade/order-detail?id={id}"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("占位符");
        assertThatThrownBy(() -> JooqNotificationChannelConfigRepository.enforceNoPlaceholder(
                "/pages/notification/{kind}"))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("跳转页面模板：固定页放行，空值放行（空 = 回落默认页）")
    void routeTemplateWithoutPlaceholderAllowed() {
        assertThatCode(() -> JooqNotificationChannelConfigRepository.enforceNoPlaceholder(
                "/pages-trade/notifications/index"))
                .doesNotThrowAnyException();
        assertThatCode(() -> JooqNotificationChannelConfigRepository.enforceNoPlaceholder(null))
                .doesNotThrowAnyException();
        assertThatCode(() -> JooqNotificationChannelConfigRepository.enforceNoPlaceholder("  "))
                .doesNotThrowAnyException();
    }
}
