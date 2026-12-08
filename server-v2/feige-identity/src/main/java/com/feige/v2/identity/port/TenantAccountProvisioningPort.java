package com.feige.v2.identity.port;

import java.time.Instant;

/**
 * 新租户开户：建校区成功后，资金侧必须已有平台收入户。
 *
 * <p>否则这所学校的第一笔佣金确认（{@code SECONDHAND_PLATFORM_FEE}）会在资金侧以
 * {@code RESOURCE_NOT_FOUND} 被拒，订单退回"结算失败"并反复重试——卖家永远收不到放款。
 *
 * <p>放在 identity 自己的 port 包、由基础设施适配器实现，identity 因此不依赖 money 模块；
 * 实现必须幂等（同一租户重复调用不产生第二行），因为建校重试与运维补播种会走到同一条形状。
 */
public interface TenantAccountProvisioningPort {

    /** 为租户备好平台收入户（幂等）。失败必须抛出，由建校用例整体回滚。 */
    void provisionPlatformRevenue(long tenantId, Instant at);

    /** 为租户备好补贴负债池（幂等）。不支持该账户的旧适配器必须显式失败，阻止不完整建校。 */
    default void provisionPlatformSubsidy(long tenantId, Instant at) {
        throw new UnsupportedOperationException("平台补贴账户开户未实现");
    }
}
