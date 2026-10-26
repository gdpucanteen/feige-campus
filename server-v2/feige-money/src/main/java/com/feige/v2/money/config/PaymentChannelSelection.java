package com.feige.v2.money.config;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.domain.payment.PaymentChannel;

/**
 * 「租户 → 收单渠道」的部署期选择：学校 A 的收款账号是微信商户、学校 B 的收款账号
 * 是天阙（随行付）收单时，客户端不该也不可能知道各校的渠道差异——入口按租户解析
 * 最终渠道，{@code TopUpRequest.channel} 一类客户端参数退化为建议值。
 *
 * <p>配置：{@code feige.v2.payment.tenant-channels.<租户ID>=TIANQUE}（缺省 = 客户端
 * 建议渠道，兼容既有部署）。未登记任何覆盖时本类是纯透传，行为与引入前完全一致。
 */
public final class PaymentChannelSelection {

    private final Map<Long, PaymentChannel> byTenant;

    public PaymentChannelSelection(Map<Long, PaymentChannel> byTenant) {
        Objects.requireNonNull(byTenant, "byTenant");
        Map<Long, PaymentChannel> cleaned = new LinkedHashMap<>();
        byTenant.forEach((tenant, channel) -> {
            if (tenant == null || tenant <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("渠道选择的租户必须为正，收到 " + tenant);
            }
            Objects.requireNonNull(channel, "渠道");
            cleaned.put(tenant, channel);
        });
        this.byTenant = Map.copyOf(cleaned);
    }

    public static PaymentChannelSelection none() {
        return new PaymentChannelSelection(Map.of());
    }

    /**
     * 解析租户的最终收单渠道。
     *
     * @param requested 客户端建议渠道（缺省 WECHAT）
     */
    public PaymentChannel resolve(long tenantId, PaymentChannel requested) {
        Objects.requireNonNull(requested, "requested");
        PaymentChannel override = byTenant.get(tenantId);
        return override == null ? requested : override;
    }

    /** 已登记的「租户=渠道」清单：启动日志与支付配置页展示用，不参与资金判定。 */
    public Map<Long, PaymentChannel> describe() {
        return Map.copyOf(byTenant);
    }
}
