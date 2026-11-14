package com.feige.v2.commerce.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.kernel.id.PublicId;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 生产回落口径的"钉住"用例（2026-11-13）。
 *
 * <p>为什么需要：`CommercePolicy` 里那几个 Duration 只在该窗口**没有后台键**时回落生效，
 * 所以它们不像可配键那样有"改了会被测试发现"的保护——改动只会在线上表现为"某个节点突然变了"。
 * 这里把当前生效的回落值钉住，任何一次改动都会先撞上这条用例，改的人必须回答"这次改动意味着什么"。
 *
 * <p>{@code settlementRetryDelay} 曾经**一枚常量管两件事**（退款窗口 + 结算重投间隔）。V187 已拆分：
 * 退款窗口归运营（{@code commerce.trade.refundApproveWindowMinutes}，默认 120 分钟），
 * 重投间隔留在启动期常量（10 分钟，技术节拍）。
 */
class CommerceTimeoutDefaultsTest {

    private static final CommercePolicy PRODUCTION =
            CommerceConfiguration.productionDefaults(PublicId.random()).policy();

    @Test
    @DisplayName("结算重投仍是 10 分钟启动期常量；退款窗口已独立成键（默认 120 分钟），未接线回落才借它")
    void retryDelayStaysTechnicalWhileRefundWindowIsConfigurable() {
        assertThat(PRODUCTION.settlementRetryDelay())
                .as("结算命令重投间隔：技术节拍，不由运营调，仍是 10 分钟")
                .isEqualTo(Duration.ofMinutes(10));
        assertThat(PRODUCTION.settlementRetryWindow())
                .as("结算命令 6 小时内可重投")
                .isEqualTo(Duration.ofHours(6));
    }

    @Test
    @DisplayName("三个已后台可配的窗口：回落值与键默认值同档，未接线时不会意外变成另一套口径")
    void wiredWindowsFallBackToKeyDefaults() {
        // buyerAutoConfirm：回落 10 天，键默认 2026-11-14 起也是 240h（10 天）——两边同档，
        // 未接线与接线不会出现两套口径（历史差异是 7 天 vs 10 天，已按 owner 口径统一到 10 天）。
        assertThat(PRODUCTION.timeouts().paymentWindow())
                .as("支付超时回落 30 分钟，与 commerce.trade.paymentWindowMinutes 默认同值")
                .isEqualTo(Duration.ofMinutes(30));
        assertThat(PRODUCTION.timeouts().shipmentWindow())
                .as("发货时限回落 3 天（72h），与 commerce.trade.shipDeadlineHours 默认同值")
                .isEqualTo(Duration.ofDays(3));
        assertThat(PRODUCTION.timeouts().autoConfirmAfterShipment())
                .as("买家自动确认回落 10 天 = 键默认 240h（10 天），两处同档")
                .isEqualTo(Duration.ofDays(10));
        assertThat(PRODUCTION.timeouts().evidenceWindow())
                .as("仲裁举证回落 2 天；租户节点设置默认 48h，生效值以租户配置为准")
                .isEqualTo(Duration.ofDays(2));
    }
}
