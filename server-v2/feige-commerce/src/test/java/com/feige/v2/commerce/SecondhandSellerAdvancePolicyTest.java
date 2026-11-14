package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.feige.v2.commerce.application.SecondhandErrandPricingService;
import com.feige.v2.commerce.application.SecondhandSellerAdvancePolicy;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SecondhandErrandPricingRepository;
import com.feige.v2.commerce.port.SecondhandListingErrandBearerRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 卖家包邮这一趟该由平台垫多少（V172）：只有"卖家承担 + 有重量 + 档位能取到价"才垫，其余一律不垫。
 */
class SecondhandSellerAdvancePolicyTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-11-09T08:00:00Z");

    private final SecondhandErrandPricing pricing = SecondhandErrandPricing.DEFAULTS;
    private final SecondhandErrandPricingRepository pricingRepo = new SecondhandErrandPricingRepository() {
        @Override
        public Optional<Stored> find(long tenantId) {
            return Optional.of(new Stored(pricing, 1, T0, PublicId.random()));
        }

        @Override
        public void upsert(long tenantId, Stored stored) {
            throw new UnsupportedOperationException("只读用例");
        }
    };
    private final SecondhandErrandPricingService pricingService =
            new SecondhandErrandPricingService(pricingRepo, TimeProvider.fixed(T0));

    private SecondhandListingErrandBearerRepository bearers(SecondhandErrandPricing.FeeBearer bearer) {
        return new SecondhandListingErrandBearerRepository() {
            @Override
            public Optional<SecondhandErrandPricing.FeeBearer> find(long tenantId, PublicId listingId) {
                return Optional.ofNullable(bearer);
            }

            @Override
            public void save(long tenantId, PublicId listingId, SecondhandErrandPricing.FeeBearer value,
                             Instant at) {
                throw new UnsupportedOperationException("只读用例");
            }
        };
    }

    private SecondhandSellerAdvancePolicy policy(SecondhandErrandPricing.FeeBearer bearer, int grams) {
        return new SecondhandSellerAdvancePolicy((tenantId, listingId) -> grams, bearers(bearer), pricingService);
    }

    private static SecondhandOrder trade() {
        return SecondhandOrder.open(new SecondhandOrder.NewOrder(PublicId.random(), TENANT, "SH-1",
                PublicId.random(), PublicId.random(), PublicId.random(), "二手 iPad Air", Money.ofCnyMinor(30_000),
                T0, "东区宿舍 12 栋", "当面验货"));
    }

    @Test
    @DisplayName("卖家承担 + 2.5kg ⇒ 走 1–3kg 档（默认 ¥5）")
    void sellerBornePricedByWeightTier() {
        assertThat(policy(SecondhandErrandPricing.FeeBearer.SELLER, 2_500).advanceFeeFor(TENANT, trade()))
                .contains(Money.ofCnyMinor(500));
    }

    @Test
    @DisplayName("买家承担时平台不垫：钱已经随商品款收进担保户（V171 那条路）")
    void buyerBorneNeverAdvances() {
        assertThat(policy(SecondhandErrandPricing.FeeBearer.BUYER, 2_500).advanceFeeFor(TENANT, trade())).isEmpty();
    }

    @Test
    @DisplayName("承担方缺行 ⇒ 按后台默认（默认卖家承担），仍按档位取价")
    void missingBearerFallsBackToTenantDefault() {
        assertThat(policy(null, 900).advanceFeeFor(TENANT, trade()))
                .as("默认 DEFAULTS 的 defaultFeeBearer 是 SELLER")
                .isNotEmpty();
    }

    @Test
    @DisplayName("没填重量 ⇒ 明确拒绝（不许按 0 克编一个价出来）")
    void missingWeightIsRejected() {
        Throwable thrown = catchThrowable(() -> policy(SecondhandErrandPricing.FeeBearer.SELLER, 0)
                .advanceFeeFor(TENANT, trade()));
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("超最重档 ⇒ 不垫（让卖家走人工报价，而不是拿最重档硬套）")
    void overweightDoesNotAdvance() {
        assertThat(policy(SecondhandErrandPricing.FeeBearer.SELLER, 90_000).advanceFeeFor(TENANT, trade()))
                .isEmpty();
    }
}
