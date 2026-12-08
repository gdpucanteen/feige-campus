package com.feige.v2.commerce.application;

import java.util.Optional;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SecondhandErrandPricingRepository;
import com.feige.v2.commerce.port.SecondhandListingErrandBearerRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.money.Money;

/**
 * 「卖家包邮」这一趟的取价口径（V172）：卖家点「包邮（我承担）」时，运费不向买家收，
 * 由平台先垫给骑手、二手结算时从卖家净额扣回。
 *
 * <p>取价只有一条链，和买家承担完全同一套事实：商品的重量（V169，卖家填的公斤数）
 * → 后台档位表（V164，管理员自己填的价）→ 档位价。没有重量、没开计价、超最重档，一律"垫不了"，
 * 让应用层退回"本单照旧自己收款"——不编造一个价格出来。
 *
 * <p><b>不做任何推断</b>：承担方只认 V168 的侧表（缺行 = 后台默认卖家承担），
 * 不拿"快照运费为 0"当包邮的证据——那也可能只是没填重量。
 */
public final class SecondhandSellerAdvancePolicy {

    /** 商品重量取值（tenantId, listingId → 克；拿不到给 0）：窄依赖，便于单测与替换。 */
    private final java.util.function.BiFunction<Long, com.feige.v2.kernel.id.PublicId, Integer> weightGrams;
    private final SecondhandListingErrandBearerRepository bearers;
    private final SecondhandErrandPricingService pricing;

    public SecondhandSellerAdvancePolicy(
            java.util.function.BiFunction<Long, com.feige.v2.kernel.id.PublicId, Integer> weightGrams,
            SecondhandListingErrandBearerRepository bearers, SecondhandErrandPricingService pricing) {
        this.weightGrams = weightGrams;
        this.bearers = bearers;
        this.pricing = pricing;
    }

    /** 这张来源单的首趟该由平台垫多少；空 = 不该垫（买家承担/没重量/没开计价/超重）。 */
    public Optional<Money> advanceFeeFor(long tenantId, SecondhandOrder trade) {
        return advancePriceFor(tenantId, trade).map(SecondhandErrandPricingService.PricedFee::fee);
    }

    /** 垫付所用的可信价目金额与 revision，供跑腿来源快照持久化。 */
    public Optional<SecondhandErrandPricingService.PricedFee> advancePriceFor(long tenantId,
                                                                              SecondhandOrder trade) {
        SecondhandErrandPricingService.PricingSnapshot snapshot = pricing.snapshot(tenantId);
        SecondhandErrandPricing.FeeBearer bearer = bearers.find(tenantId, trade.listingId())
                .orElse(snapshot.pricing().defaultFeeBearer());
        if (bearer != SecondhandErrandPricing.FeeBearer.SELLER) {
            return Optional.empty();
        }
        int grams = weightGrams.apply(tenantId, trade.listingId()) == null ? 0
                : weightGrams.apply(tenantId, trade.listingId());
        Invariant.check(grams > 0, ErrorCode.VALIDATION_FAILED,
                "卖家包邮的订单还没有商品重量：请让卖家在商品里填上重量后再叫跑腿");
        return pricing.resolveFee(snapshot, grams);
    }
}
