package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手闲置跑腿计价（V164）的持久化端口。
 *
 * <p>两张表、一个聚合根：{@code errand_secondhand_pricing_settings}（一租户一行开关）+
 * {@code errand_secondhand_weight_tier}（一租户多行档位）。读的时候合成一个 {@link SecondhandErrandPricing}，
 * 写的时候整份替换（删旧档 + 插新档），避免出现"改了两档、第三档还是旧的"这种半新半旧状态。
 */
public interface SecondhandErrandPricingRepository {

    /** 没配过返回空（由服务层回落 {@link SecondhandErrandPricing#DEFAULTS}，不编造"关闭"）。 */
    Optional<Stored> find(long tenantId);

    default boolean upsertVersioned(long tenantId, Stored stored, long expectedVersion) {
        int current = find(tenantId).map(row -> Math.max(0, row.revision())).orElse(0);
        if (current != expectedVersion) { return false; }
        upsert(tenantId, stored);
        return true;
    }

    /** 整份覆盖：设置行 upsert + 档位表全量替换，必须在调用方的事务里。 */
    void upsert(long tenantId, Stored stored);

    /**
     * @param pricing    计价规则（含档位）
     * @param revision   保存次数（-1 表示从未配置）
     * @param updatedAt  最后更新时间
     * @param updatedBy  最后操作人
     */
    record Stored(SecondhandErrandPricing pricing, int revision, Instant updatedAt, PublicId updatedBy) {
    }
}
