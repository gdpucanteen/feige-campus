package com.feige.v2.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.domain.payment.PaymentChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link MerchantRouting} 的三条硬边界：登记过的才解析得出来、未登记绝不猜、
 * 正向与反向（回调归属）两向不一致就在装配期炸掉。
 *
 * <p>最后一条是这里最值钱的部分：只配正向会得到"订单能建、回调无法归属"的半配置环境，
 * 表现为线上收款永远进不了账——那种问题只有把两向钉在一起才拦得住。
 */
@DisplayName("商户号路由：解析必须是函数")
class MerchantRoutingTest {

    private static final long TENANT = 101L;
    private static final long OTHER_TENANT = 202L;
    private static final String MERCHANT = "1560000001";

    @Test
    @DisplayName("登记过的租户：主渠道与备用渠道解析到同一个商户号（同一份证书，另一条路由）")
    void resolvesBothWechatRoutesToTheSameMerchant() {
        MerchantRouting routing = registered();

        assertThat(routing.merchantIdOf(TENANT, PaymentChannel.WECHAT)).isEqualTo(MERCHANT);
        assertThat(routing.merchantIdOf(TENANT, PaymentChannel.WECHAT_FALLBACK)).isEqualTo(MERCHANT);
    }

    @Test
    @DisplayName("未登记的租户：503 且消息点名配置项，绝不退化成部署级默认商户号")
    void refusesToGuessForUnregisteredTenant() {
        MerchantRouting routing = registered();

        assertThatThrownBy(() -> routing.merchantIdOf(OTHER_TENANT, PaymentChannel.WECHAT))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
        assertThatThrownBy(() -> routing.merchantIdOf(OTHER_TENANT, PaymentChannel.WECHAT))
                .hasMessageContaining("tenant-merchants");
    }

    @Test
    @DisplayName("空路由（未接入渠道的部署）：任何租户任何渠道都解析不出来")
    void emptyRoutingResolvesNothing() {
        assertThatThrownBy(() -> MerchantRouting.none().merchantIdOf(TENANT, PaymentChannel.WECHAT))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("正向选了没钉扎回调归属的商户号：装配期就失败，而不是等线上收款对不上")
    void rejectsForwardSelectionWithoutCallbackOwnership() {
        assertThatThrownBy(() -> MerchantRouting.forWechatFamily(Map.of(), Map.of(TENANT, MERCHANT)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("正向商户号属于别的租户：两向不一致直接拒绝")
    void rejectsForwardSelectionOwnedByAnotherTenant() {
        assertThatThrownBy(() -> MerchantRouting.forWechatFamily(
                Map.of(MERCHANT, OTHER_TENANT), Map.of(TENANT, MERCHANT)))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("必须一致");
    }

    @Test
    @DisplayName("配置里的商户号两端去空白：下单与回调比对用的是同一个字符串")
    void trimsMerchantIdsFromConfiguration() {
        MerchantRouting routing = MerchantRouting.forWechatFamily(
                Map.of("  " + MERCHANT + " ", TENANT), Map.of(TENANT, " " + MERCHANT));

        assertThat(routing.merchantIdOf(TENANT, PaymentChannel.WECHAT)).isEqualTo(MERCHANT);
        assertThat(routing.describe()).containsExactlyInAnyOrder(
                TENANT + "/WECHAT=" + MERCHANT, TENANT + "/WECHAT_FALLBACK=" + MERCHANT);
    }

    @Test
    @DisplayName("租户必须为正、商户号不得为空、路由分量不得整体为空")
    void rejectsMalformedEntries() {
        assertThatThrownBy(() -> MerchantRouting.forWechatFamily(Map.of(MERCHANT, TENANT), Map.of(0L, MERCHANT)))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> MerchantRouting.forWechatFamily(Map.of(MERCHANT, TENANT), Map.of(TENANT, "  ")))
                .isInstanceOf(V2Exception.class);
        Map<Long, Map<PaymentChannel, String>> emptyChannels = new LinkedHashMap<>();
        emptyChannels.put(TENANT, Map.of());
        assertThatThrownBy(() -> new MerchantRouting(emptyChannels)).isInstanceOf(V2Exception.class);
    }

    private static MerchantRouting registered() {
        return MerchantRouting.forWechatFamily(Map.of(MERCHANT, TENANT), Map.of(TENANT, MERCHANT));
    }
}
