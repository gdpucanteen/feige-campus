package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer;
import com.feige.v2.commerce.port.SecondhandListingErrandBearerRepository;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手商品「跑腿费谁承担」的读写入口（V166 / V164 合票）。
 *
 * <p>为什么要有这一层：承担方是发布时落的一行事实（侧表），下单取价时要读它。
 * 交付层（Controller）只能经用例层访问，不能直接持有 {@code ...Repository} 端口 ——
 * 架构规则「web 层只做认证/校验/调用例/映射响应」把 Repository 类型出现在 controller 字段列为违规。
 * 这里把「发布写一行」和「下单读一行（缺行回落后台默认）」收敛成两个用例方法。
 */
public final class SecondhandListingErrandBearerService {

    private final SecondhandListingErrandBearerRepository bearers;

    public SecondhandListingErrandBearerService(SecondhandListingErrandBearerRepository bearers) {
        this.bearers = Objects.requireNonNull(bearers, "bearers");
    }

    /**
     * 发布时记录承担方。{@code bearer == null} 表示卖家没选，不写行（下单时回落后台默认）。
     */
    public void remember(long tenantId, PublicId listingId, FeeBearer bearer, Instant createdAt) {
        Objects.requireNonNull(listingId, "listingId");
        if (bearer == null) {
            return;
        }
        if (tenantId <= 0) {
            throw com.feige.v2.kernel.error.ErrorCode.TENANT_CONTEXT_MISSING.of("记录跑腿费承担方缺少租户归属");
        }
        bearers.save(tenantId, listingId, bearer, createdAt);
    }

    /**
     * 下单取价：该商品发布时选的承担方；没写过则返回 {@code fallback}（通常来自后台默认配置）。
     */
    public FeeBearer bearerOr(long tenantId, PublicId listingId, FeeBearer fallback) {
        Objects.requireNonNull(fallback, "fallback");
        if (listingId == null || tenantId <= 0) {
            return fallback;
        }
        return bearers.find(tenantId, listingId).orElse(fallback);
    }

    /** 只读查询（诊断/运维用）：不改默认口径。 */
    public Optional<FeeBearer> find(long tenantId, PublicId listingId) {
        Objects.requireNonNull(listingId, "listingId");
        if (tenantId <= 0) {
            return Optional.empty();
        }
        return bearers.find(tenantId, listingId);
    }
}
