package com.feige.v2.web.rest.money;

import java.util.Map;
import java.util.Optional;

import com.feige.v2.identity.application.WechatPayerQueryService;
import com.feige.v2.identity.port.WechatBindingRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.config.PaymentChannelConfigManager;
import com.feige.v2.money.config.RuntimeChannelRegistry;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.config.PaymentChannelSelection;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 控制器测试共用：构造一个"付款人已绑定微信"的 {@link ChannelPaymentSupport}
 * （渠道选择无覆盖 = 透传建议渠道，openid 恒可解析），供充值/二手/跑腿/会员的
 * 下单用例走通入口的渠道与付款人判定。
 */
public final class V2ChannelPaymentTestSupport {

    private V2ChannelPaymentTestSupport() {
    }

    public static ChannelPaymentSupport boundSupport(long tenantId) {
        return supportWith(tenantId, channel -> true);
    }

    /** 指定渠道停用的支持件：该渠道的收款入口用例应得 503 CAPABILITY_NOT_CONFIGURED。 */
    public static ChannelPaymentSupport stoppedSupport(long tenantId,
                                                       com.feige.v2.money.domain.payment.PaymentChannel stopped) {
        return supportWith(tenantId, channel -> channel != stopped);
    }

    private static ChannelPaymentSupport supportWith(long tenantId,
                                                     java.util.function.Predicate<com.feige.v2.money.domain.payment.PaymentChannel> collectable) {
        WechatBindingRepository bindings = mock(WechatBindingRepository.class);
        when(bindings.findByAccount(anyLong(), any())).thenReturn(Optional.of(
                new WechatBindingRepository.WechatBindingView(PublicId.random(), tenantId, "openid-test-payer")));
        // V119 起收款入口多了一道"凭据保险柜可收款"判定；测试世界默认放行（渠道装配不变）。
        PaymentChannelConfigManager channelConfig = mock(PaymentChannelConfigManager.class);
        when(channelConfig.isCollectable(any())).thenAnswer(inv -> collectable.test(inv.getArgument(0)));
        // channelOf 现在只拦显式停用（runtimeChannelOf 返回非空行且 enabled=false 才拒）；
        // 未装配的受理/退避语义由 worker 外呼层裁决，入口不预检。
        when(channelConfig.runtimeChannelOf(any())).thenAnswer(inv -> {
            PaymentChannel channel = inv.getArgument(0);
            return collectable.test(channel)
                    ? new RuntimeChannelRegistry.RegisteredChannel(
                            mock(PaymentGatewayPort.class), null, true,
                            RuntimeChannelRegistry.Source.ENV)
                    : new RuntimeChannelRegistry.RegisteredChannel(
                            mock(PaymentGatewayPort.class), null, false,
                            RuntimeChannelRegistry.Source.ENV);
        });
        return new ChannelPaymentSupport(new PaymentChannelSelection(Map.of()), channelConfig,
                new WechatPayerQueryService(bindings));
    }
}
