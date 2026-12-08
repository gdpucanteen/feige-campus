package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.WeightPriceTier;
import com.feige.v2.commerce.port.SecondhandErrandPricingRepository;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V164 二手闲置跑腿计价服务：后台读写 + 下单取价。
 *
 * <p>这一层是"价目表唯一取价口径"（{@link SecondhandErrandPricingService#resolveFee}）的守门人：
 * 后台把 ≤1kg 配成 ¥3、≤3kg 配成 ¥5、≤5kg 配成 ¥8，下单就必须按这个价出——不允许订单侧另算一遍，
 * 也不允许"没填重量"被悄悄当成最轻档（那用户看不到"按 3kg 预估"的提示）。
 */
class SecondhandErrandPricingServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-11-08T08:00:00Z");

    private final InMemoryPricingRepository repository = new InMemoryPricingRepository();
    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);

    private final SecondhandErrandPricingService service =
            new SecondhandErrandPricingService(repository, time);

    private PublicId admin;

    @BeforeEach
    void setUp() {
        admin = PublicId.random();
    }

    @Test
    @DisplayName("从未配置：读出来是缺省三档 + 卖家承担，revision 0、没有操作人")
    void viewFallsBackToDefaultsWhenNeverConfigured() {
        SecondhandErrandPricingService.View view = service.view(TENANT);

        assertThat(view.revision()).isZero();
        assertThat(view.updatedAt()).isNull();
        assertThat(view.updatedBy()).isNull();
        assertThat(view.pricing().tiers()).hasSize(3);
        assertThat(view.pricing().tiers().get(0).fee().minor()).isEqualTo(300L);
        assertThat(view.pricing().tiers().get(2).maxWeightGrams()).isEqualTo(5_000);
        assertThat(view.pricing().defaultFeeBearer()).isEqualTo(FeeBearer.SELLER);
        assertThat(view.pricing().enabled()).isTrue();
    }

    @Test
    @DisplayName("保存：档位序号压实成 1..N，revision 每次 +1（1 → 2）")
    void updateRenumbersTiersAndBumpsRevision() {
        var first = service.update(TENANT,
                new SecondhandErrandPricing(
                        List.of(new WeightPriceTier(5, 1_000, Money.ofCnyMinor(300L)),
                                new WeightPriceTier(9, 3_000, Money.ofCnyMinor(500L))),
                        true, FeeBearer.SELLER),
                admin);

        assertThat(first.revision()).isEqualTo(1);
        assertThat(first.pricing().tiers()).extracting(WeightPriceTier::tierNo).containsExactly(1, 2);
        assertThat(first.updatedBy()).isEqualTo(admin);

        var second = service.update(TENANT,
                new SecondhandErrandPricing(
                        List.of(new WeightPriceTier(1, 1_000, Money.ofCnyMinor(400L))),
                        true, FeeBearer.BUYER),
                admin);

        assertThat(second.revision()).isEqualTo(2);
        assertThat(service.current(TENANT).defaultFeeBearer()).isEqualTo(FeeBearer.BUYER);
        assertThat(service.current(TENANT).tiers()).hasSize(1);
    }

    @Test
    @DisplayName("保存：档位顺序填反 → 自动按重量升序，不用运营自己改")
    void updateAcceptsUnsortedTiersAndSortsThem() {
        var saved = service.update(TENANT,
                new SecondhandErrandPricing(
                        List.of(new WeightPriceTier(9, 5_000, Money.ofCnyMinor(800L)),
                                new WeightPriceTier(3, 1_000, Money.ofCnyMinor(300L))),
                        true, FeeBearer.SELLER),
                admin);

        assertThat(saved.pricing().tiers()).extracting(WeightPriceTier::maxWeightGrams).containsExactly(1_000, 5_000);
        assertThat(saved.pricing().tiers()).extracting(WeightPriceTier::tierNo).containsExactly(1, 2);
    }

    @Test
    @DisplayName("保存：两档重量上限相同 → 400（顺序能自动排，同一段重量两个价不能）")
    void updateRejectsDuplicateWeightCeilings() {
        assertThatThrownBy(() -> service.update(TENANT,
                new SecondhandErrandPricing(
                        List.of(new WeightPriceTier(1, 3_000, Money.ofCnyMinor(500L)),
                                new WeightPriceTier(2, 3_000, Money.ofCnyMinor(600L))),
                        true, FeeBearer.SELLER),
                admin))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("不能相同");
    }

    @Test
    @DisplayName("取价：900g→¥3、2.5kg→¥5、4.8kg→¥8，都是缺省价目表")
    void resolveFeeHitsEachDefaultTier() {
        assertThat(service.resolveFee(TENANT, 900).orElseThrow().fee().minor()).isEqualTo(300L);
        assertThat(service.resolveFee(TENANT, 2_500).orElseThrow().fee().minor()).isEqualTo(500L);
        assertThat(service.resolveFee(TENANT, 4_800).orElseThrow().fee().minor()).isEqualTo(800L);
        assertThat(service.resolveFee(TENANT, 900).orElseThrow().defaultedWeight()).isFalse();
    }

    @Test
    @DisplayName("取价同时冻结读取到的后台 revision，改价后旧取价仍能追溯原版本")
    void resolveFeeCarriesPricingRevision() {
        repository.upsert(TENANT, new SecondhandErrandPricingRepository.Stored(
                SecondhandErrandPricing.DEFAULTS, 7, T0, admin));

        var priced = service.resolveFee(TENANT, 2_500).orElseThrow();

        assertThat(recordComponentValue(priced, "revision")).isEqualTo(7);
    }

    private static Object recordComponentValue(Object record, String name) {
        try {
            var component = Arrays.stream(record.getClass().getRecordComponents())
                    .filter(candidate -> candidate.getName().equals(name))
                    .findFirst().orElse(null);
            return component == null ? null : component.getAccessor().invoke(record);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("record component could not be read: " + name, ex);
        }
    }

    @Test
    @DisplayName("取价：没填重量按 3kg 档预估，并打上 defaultedWeight 让 UI 提示")
    void resolveFeeWithoutWeightUsesEstimateAndFlagsIt() {
        var priced = service.resolveFee(TENANT, 0).orElseThrow();

        assertThat(priced.requestedGrams()).isZero();
        assertThat(priced.defaultedWeight()).isTrue();
        assertThat(priced.tier().maxWeightGrams()).isEqualTo(3_000);
        assertThat(priced.fee().minor()).isEqualTo(500L);
    }

    @Test
    @DisplayName("取价：超过最重档返回空（不塞最贵档当兜底）")
    void resolveFeeReturnsEmptyWhenOverweight() {
        assertThat(service.resolveFee(TENANT, 6_000)).isEmpty();
    }

    @Test
    @DisplayName("取价：开关关掉时如实拒绝（ACCESS_DENIED，不是悄悄给个价）")
    void resolveFeeRefusesWhenDisabled() {
        service.update(TENANT,
                new SecondhandErrandPricing(
                        List.of(new WeightPriceTier(1, 1_000, Money.ofCnyMinor(300L))),
                        false, FeeBearer.SELLER),
                admin);

        assertThatThrownBy(() -> service.resolveFee(TENANT, 900))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("暂时不能叫跑腿");
    }

    @Test
    @DisplayName("一定拿到钱的取价：没超重给价、超重 400 且提示人工报价（没有\"转人工\"开关）")
    void resolveFeeOrThrowRejectsWeightBeyondConfiguredRange() {
        var priced = service.resolveFeeOrThrow(TENANT, 900);
        assertThat(priced.fee().minor()).isEqualTo(300L);

        assertThatThrownBy(() -> service.resolveFeeOrThrow(TENANT, 6_000))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("超过后台配置的最重档")
                .hasMessageContaining("人工报价");
    }

    /** 内存仓储替身：只实现"一租户一行"，写就是覆盖——与真仓储整份替换的语义一致。 */
    static final class InMemoryPricingRepository implements SecondhandErrandPricingRepository {

        private final List<Stored> rows = new ArrayList<>();

        @Override
        public Optional<Stored> find(long tenantId) {
            return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(rows.size() - 1));
        }

        @Override
        public void upsert(long tenantId, Stored stored) {
            rows.add(stored);
        }
    }
}
