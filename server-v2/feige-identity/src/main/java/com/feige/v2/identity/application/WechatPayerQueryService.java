package com.feige.v2.identity.application;

import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.port.WechatBindingRepository;
import com.feige.v2.kernel.id.PublicId;

/**
 * 付款人渠道标识查询（微信 openid）：微信与天阙的 JSAPI 下单都必传 payer openid
 * （资金侧 {@code payment_order.payer_channel_id} 的解析来源），这是只读跨域查询——
 * 支付侧需要它，与"微信无感登录通道是否启用"无关，所以不挂在登录通道的后置注入上，
 * 而是独立成资金下单入口可注入的应用服务（web 层按架构规则不得直依赖 *Repository 端口）。
 */
public final class WechatPayerQueryService {

    private final WechatBindingRepository bindings;

    public WechatPayerQueryService(WechatBindingRepository bindings) {
        this.bindings = Objects.requireNonNull(bindings, "bindings");
    }

    /**
     * 账号当前绑定的 openid（去空白）；未绑定返回空——调用方（下单入口）把
     * "缺 payer"按能力未配置拒绝，不在查询层替业务做判定。
     */
    public Optional<String> openidOf(long tenantId, PublicId accountId) {
        if (tenantId <= 0) {
            throw new IllegalArgumentException("tenantId 必须为正");
        }
        Objects.requireNonNull(accountId, "accountId");
        return bindings.findByAccount(tenantId, accountId)
                .map(binding -> binding.openid() == null ? "" : binding.openid().trim())
                .filter(openid -> !openid.isEmpty());
    }
}
