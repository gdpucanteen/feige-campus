package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手商品「谁承担这趟跑腿费」的发布期选择（V166）。
 *
 * <p>缺行 = 卖家没选过 → 下单时用后台配置的默认承担方。这个状态必须能表达，
 * 所以不用 NULL 列硬塞进商品聚合，而是"有没有这一行"本身就是事实。
 *
 * <p>金额不在这里：跑腿费由后台价目表按呼叫那一刻确认的重量取，存在商品上会立刻过期。
 */
public interface SecondhandListingErrandBearerRepository {

    /** 读该商品的承担方选择；没选过返回空（调用方回落到后台默认）。 */
    Optional<FeeBearer> find(long tenantId, PublicId listingId);

    /** 写入/覆盖（发布重放写同一条，不会产生第二行）。 */
    void save(long tenantId, PublicId listingId, FeeBearer bearer, Instant at);
}
