package com.feige.v2.web.rest.money;

import java.util.Objects;

import com.feige.v2.identity.application.WechatPayerQueryService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.config.PaymentChannelConfigManager;
import com.feige.v2.money.config.PaymentChannelSelection;
import com.feige.v2.money.domain.payment.PaymentChannel;
import org.springframework.stereotype.Component;

/**
 * 支付意图入口的两条共用判定：按租户解析最终收单渠道、解析付款人渠道标识。
 *
 * <p>渠道：客户端的 channel 参数只是建议值——学校收款账号挂在天阙（随行付）收单时由
 * 部署配置 {@code feige.v2.payment.tenant-channels.<租户ID>} 改写，客户端不感知各校差异。
 * 解析后再过一道<b>收款可用性闸</b>：后台把渠道停用（kill switch）时新支付意图立即 503，
 * 在途订单的回调/退款/查询链路不受影响。
 *
 * <p>付款人：微信与天阙的 JSAPI 下单都必传 payer openid（V104 {@code payer_channel_id}），
 * 入口解析不到就不建单（503）——建了也是 worker 反复 503 的死单；手机号注册且未绑定
 * 微信的用户应先绑定，而不是把失败推迟到渠道外呼。openid 查询走 identity 的应用服务
 * （web 层按架构规则不得直依赖 *Repository 端口）。
 */
@Component
public final class ChannelPaymentSupport {

    private final PaymentChannelSelection channelSelection;
    private final PaymentChannelConfigManager channelConfig;
    private final WechatPayerQueryService payers;

    public ChannelPaymentSupport(PaymentChannelSelection channelSelection,
                                 PaymentChannelConfigManager channelConfig,
                                 WechatPayerQueryService payers) {
        this.channelSelection = Objects.requireNonNull(channelSelection, "channelSelection");
        this.channelConfig = Objects.requireNonNull(channelConfig, "channelConfig");
        this.payers = Objects.requireNonNull(payers, "payers");
    }

    /**
     * 租户的最终收单渠道。这里<b>只做显式停用（kill switch）拦截</b>，不做"是否装配"预检：
     * 商户号未登记的部署，下单照常受理（订单落库、任务排队），由 worker 外呼时按
     * CAPABILITY_NOT_CONFIGURED 退避重投——"受理后等渠道开通"是既有契约路径
     * （E2E workerRetriesWhenChannelIsNotConfigured 钉死），入口预检会把它砍成 503。
     */
    public PaymentChannel channelOf(long tenantId, PaymentChannel requested) {
        PaymentChannel resolved = resolveChannel(tenantId, requested);
        requireChannelEnabled(resolved);
        return resolved;
    }

    public PaymentChannel resolveChannel(long tenantId, PaymentChannel requested) {
        return channelSelection.resolve(tenantId, requested);
    }

    public void requireChannelEnabled(PaymentChannel channel) {
        var registered = channelConfig.runtimeChannelOf(channel);
        if (registered != null && !registered.enabled()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("收单渠道 " + channel
                    + " 已在后台停用：新支付意图暂不受理，恢复收款请联系平台管理员");
        }
    }

    /** 付款人 openid（微信/天阙下单同用）：未绑定微信按能力未配置拒绝。 */
    public String payerOpenidOf(long tenantId, PublicId actorId) {
        return payers.openidOf(tenantId, actorId)
                .orElseThrow(() -> ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                        "付款人未绑定微信：渠道收银台下单需要 openid，请先在小程序绑定微信"));
    }
}
