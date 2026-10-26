package com.feige.v2.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.money.config.PaymentChannelSelection;
import com.feige.v2.money.domain.payment.PaymentChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 「租户 → 收单渠道」部署期选择的纯函数钉子：未配置覆盖时透传建议渠道
 * （既有部署行为零变化）；配置了 TIANQUE 的租户无视建议值改写为 TIANQUE；
 * 未配置的租户不受影响（A 校切天阙不改变 B 校的微信收单）。
 */
@DisplayName("收单渠道按租户选择")
class PaymentChannelSelectionTest {

    private static final long TENANT_WECHAT = 101L;
    private static final long TENANT_TIANQUE = 102L;

    @Test
    @DisplayName("空选择（既有部署）：任何租户都拿回建议渠道")
    void emptySelectionPassesRequestThrough() {
        PaymentChannelSelection selection = PaymentChannelSelection.none();

        assertThat(selection.resolve(TENANT_WECHAT, PaymentChannel.WECHAT))
                .isEqualTo(PaymentChannel.WECHAT);
        assertThat(selection.resolve(TENANT_WECHAT, PaymentChannel.TIANQUE))
                .isEqualTo(PaymentChannel.TIANQUE);
    }

    @Test
    @DisplayName("按租户覆盖：B 校登记 TIANQUE 后建议值被改写，A 校微信收单不受影响")
    void overrideRewritesOnlyTheConfiguredTenant() {
        PaymentChannelSelection selection = new PaymentChannelSelection(
                Map.of(TENANT_TIANQUE, PaymentChannel.TIANQUE));

        // B 校：客户端建议 WECHAT 也会被改写为天阙收单（客户端不感知各校差异）
        assertThat(selection.resolve(TENANT_TIANQUE, PaymentChannel.WECHAT))
                .isEqualTo(PaymentChannel.TIANQUE);
        assertThat(selection.resolve(TENANT_TIANQUE, PaymentChannel.TIANQUE))
                .isEqualTo(PaymentChannel.TIANQUE);
        // A 校（未登记）：建议什么就是什么
        assertThat(selection.resolve(TENANT_WECHAT, PaymentChannel.WECHAT))
                .isEqualTo(PaymentChannel.WECHAT);
    }

    @Test
    @DisplayName("登记项守卫：租户键必须为正、渠道不得为空")
    void rejectsMalformedEntries() {
        assertThatThrownBy(() -> new PaymentChannelSelection(Map.of(0L, PaymentChannel.TIANQUE)))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> new PaymentChannelSelection(Map.of(TENANT_WECHAT, null)))
                .isInstanceOf(NullPointerException.class);
    }
}
