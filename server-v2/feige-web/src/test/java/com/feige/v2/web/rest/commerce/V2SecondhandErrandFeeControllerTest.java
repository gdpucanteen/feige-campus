package com.feige.v2.web.rest.commerce;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.application.SecondhandErrandPricingService;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.WeightPriceTier;
import com.feige.v2.commerce.port.SecondhandErrandPricingRepository;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 二手闲置「智能估算运费」交付面（V164 配套）：按后台价目表投影，超重/未开启都是 200 + priceable=false。
 */
class V2SecondhandErrandFeeControllerTest {

    private InMemoryPricing pricingRepo;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        pricingRepo = new InMemoryPricing();
        SecondhandErrandPricingService service = new SecondhandErrandPricingService(pricingRepo, TimeProvider.system());
        mvc = V2CommerceEndpointHarness.mvc(new V2SecondhandErrandFeeController(service),
                V2CommerceEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET /errand/secondhand-fee：2.5kg 命中第 2 档 ¥5，下发最重档与默认承担方")
    void estimatesHitTier() throws Exception {
        mvc.perform(get("/api/v2/errand/secondhand-fee")
                        .header("Authorization", "Bearer student-token")
                        .param("weightGrams", "2500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.priceable").value(true))
                .andExpect(jsonPath("$.feeMinor").value(500))
                .andExpect(jsonPath("$.tierNo").value(2))
                .andExpect(jsonPath("$.tierMaxWeightGrams").value(3000))
                .andExpect(jsonPath("$.requestedGrams").value(2500))
                .andExpect(jsonPath("$.defaultedWeight").value(false))
                .andExpect(jsonPath("$.overHeaviest").value(false))
                .andExpect(jsonPath("$.heaviestGrams").value(5000))
                .andExpect(jsonPath("$.defaultFeeBearer").value("SELLER"))
                .andExpect(jsonPath("$.currency").value("CNY"));
    }

    @Test
    @DisplayName("没填重量（0）→ 按默认 3kg 档估价并标 defaultedWeight（页面必须提示）")
    void estimatesWithDefaultWeight() throws Exception {
        mvc.perform(get("/api/v2/errand/secondhand-fee")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.priceable").value(true))
                .andExpect(jsonPath("$.feeMinor").value(500))
                .andExpect(jsonPath("$.defaultedWeight").value(true))
                .andExpect(jsonPath("$.requestedGrams").value(0));
    }

    @Test
    @DisplayName("超过最重档 → 200 + priceable=false + overHeaviest=true（不是 400，页面要能提示人工报价）")
    void overHeaviestIsNotAnError() throws Exception {
        mvc.perform(get("/api/v2/errand/secondhand-fee")
                        .header("Authorization", "Bearer student-token")
                        .param("weightGrams", "9000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.priceable").value(false))
                .andExpect(jsonPath("$.overHeaviest").value(true))
                .andExpect(jsonPath("$.heaviestGrams").value(5000))
                .andExpect(jsonPath("$.feeMinor").doesNotExist())
                .andExpect(jsonPath("$.tierNo").doesNotExist());
    }

    @Test
    @DisplayName("后台关掉计价 → 200 + enabled=false（页面隐藏入口，不报错）")
    void disabledPricingHidesEntry() throws Exception {
        pricingRepo.seed(new SecondhandErrandPricing(SecondhandErrandPricing.DEFAULTS.tiers(), false, FeeBearer.SELLER));
        mvc.perform(get("/api/v2/errand/secondhand-fee")
                        .header("Authorization", "Bearer student-token")
                        .param("weightGrams", "2500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.priceable").value(false))
                .andExpect(jsonPath("$.overHeaviest").value(false));
    }

    @Test
    @DisplayName("按后台上调的价目表估算（¥4 的 2kg 档 / 默认买家承担）")
    void estimatesFollowAdminConfig() throws Exception {
        pricingRepo.seed(new SecondhandErrandPricing(
                List.of(new WeightPriceTier(1, 2_000, Money.ofCnyMinor(400L)),
                        new WeightPriceTier(2, 4_000, Money.ofCnyMinor(600L))),
                true, FeeBearer.BUYER));
        mvc.perform(get("/api/v2/errand/secondhand-fee")
                        .header("Authorization", "Bearer student-token")
                        .param("weightGrams", "1999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feeMinor").value(400))
                .andExpect(jsonPath("$.tierMaxWeightGrams").value(2000))
                .andExpect(jsonPath("$.heaviestGrams").value(4000))
                .andExpect(jsonPath("$.defaultFeeBearer").value("BUYER"));
    }

    @Test
    @DisplayName("重量越界（>1000kg）→ 400；未认证 → 401")
    void guards() throws Exception {
        mvc.perform(get("/api/v2/errand/secondhand-fee")
                        .header("Authorization", "Bearer student-token")
                        .param("weightGrams", "1000001"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(get("/api/v2/errand/secondhand-fee").param("weightGrams", "2500"))
                .andExpect(status().isUnauthorized());
    }

    /** 与真实现同语义的最小仓储：缺行 = 缺省价目表。 */
    private static final class InMemoryPricing implements SecondhandErrandPricingRepository {

        private final Map<Long, Stored> rows = new HashMap<>();

        void seed(SecondhandErrandPricing pricing) {
            rows.put(V2CommerceEndpointHarness.TENANT_A, new Stored(pricing, 1, null, null));
        }

        @Override
        public Optional<Stored> find(long tenantId) {
            return Optional.ofNullable(rows.get(tenantId));
        }

        @Override
        public void upsert(long tenantId, Stored stored) {
            rows.put(tenantId, stored);
        }
    }
}
