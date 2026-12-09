package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOffer;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 议价三闸回归（审查 P0-2，2026-11-06）。
 *
 * <p>修复前 {@code makeOffer} 只有金额/币种/卖家自还三条校验：
 * <ol>
 *   <li>不校验商品在售——LOCKED（被其他订单预占）商品也能还价并被卖家接受，形成永不
 *       可消费的 ACCEPTED 报价与误导性"成交预期"；</li>
 *   <li>不校验买家认证——策略 Javadoc 承诺"发布/购买/议价统一 requireCertified"，
 *       但议价链全程未接入认证闸；</li>
 *   <li>控制器强制要求 {@code Idempotency-Key} 但服务层不消费——弱网重试同键得 409
 *       而非重放，首次报价已终结后同键重试会创建第二条报价。</li>
 * </ol>
 * 三条都以"先复现、再修"的顺序钉死；重放口径与 {@code placeOrderInTx} 一致：
 * 占键、业务、complete 同事务，失败路径靠事务回滚清占位。
 */
class SecondhandOfferApplicationServiceTest {

    private static final long TENANT = 1001L;
    private static final Instant T0 = Instant.parse("2026-10-31T02:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(9_900L);
    private static final IdempotencyKey KEY = IdempotencyKey.of("offer-key-0001");

    private final com.feige.v2.kernel.time.TimeProvider time = com.feige.v2.kernel.time.TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandOffers offerRepo = new CommerceFakes.SecondhandOffers();
    private final CommerceFakes.SecondhandListings listings = new CommerceFakes.SecondhandListings();
    private final CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
    private final CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
    private final CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
    private final CommerceFakes.MembershipEntitlements entitlements = new CommerceFakes.MembershipEntitlements();
    private final CommerceFakes.Verifications verifications = new CommerceFakes.Verifications(true);
    private final SecondhandPolicyApplicationService policy = new SecondhandPolicyApplicationService(listings,
            settings, entitlements, verifications, time);
    private final SecondhandListingApplicationService listingService = new SecondhandListingApplicationService(
            listings, orders, reservations, idempotency, identifiers, time, policy,
            com.feige.v2.kernel.observability.V2Metrics.noop(),
            com.feige.v2.kernel.tx.UnitOfWork.passthrough());
    private final SecondhandOfferApplicationService offerService = new SecondhandOfferApplicationService(offerRepo,
            listings, listingService, verifications, idempotency,
            com.feige.v2.kernel.tx.UnitOfWork.passthrough(), time);

    private final PublicId seller = PublicId.random();
    private final PublicId buyer = PublicId.random();
    private PublicId listingId;

    @BeforeEach
    void setUp() {
        SecondhandListing listing = onSale();
        listings.put(listing);
        this.listingId = listing.listingId();
    }

    private static ActiveTenant tenant(PublicId actorId) {
        return ActiveTenant.of(TENANT, actorId);
    }

    @Test
    void detailLookupIsScopedToBuyerAndSchoolAndNeverReturnsExpiredOffers() {
        var accepted = offerService.makeOffer(tenant(buyer), listingId, 5_000L, null, null, 1L, KEY).offer();
        accepted = offerService.accept(tenant(seller), accepted.id(), IdempotencyKey.of("offer-detail-accept")).offer();

        assertThat(offerService.mineForListing(tenant(buyer), listingId, null, null, 1).items())
                .extracting(item -> item.offer().id()).containsExactly(accepted.id());
        assertThat(offerService.mineForListing(ActiveTenant.of(TENANT + 1, buyer), listingId, null, null, 1).items())
                .isEmpty();
        assertThat(offerService.mineForListing(tenant(PublicId.random()), listingId, null, null, 1).items()).isEmpty();
        assertThat(offerService.mineForListing(tenant(buyer), listingId, SecondhandOffer.State.PENDING, null, 1).items())
                .isEmpty();
        assertThatThrownBy(() -> offerService.mineForListing(tenant(buyer), listingId, null, PublicId.random(), 1))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));

        offerRepo.put(accepted.expire(accepted.expiresAt()));
        var late = SecondhandOffer.request(PublicId.random(), TENANT, listingId, buyer, seller, PRICE, null,
                T0.minusSeconds(172_800));
        offerRepo.put(late);
        assertThat(offerService.mineForListing(tenant(buyer), listingId, null, null, 1).items()).isEmpty();
        assertThat(offerRepo.findById(TENANT, late.id()).orElseThrow().state()).isEqualTo(SecondhandOffer.State.PENDING);
    }

    @Test
    void legacyOfferWithoutBuyerDisclosureCannotBeAcceptedAndCanBeReplaced() {
        var legacy = SecondhandOffer.request(PublicId.random(), TENANT, listingId, buyer, seller,
                Money.ofCnyMinor(5_000), null, T0);
        offerRepo.put(legacy);
        assertThatThrownBy(() -> offerService.accept(tenant(seller), legacy.id(), KEY))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT));
        var fresh = offerService.makeOffer(tenant(buyer), listingId, 5_000, null, null, 1L, KEY).offer();
        assertThat(fresh.listingVersion()).isEqualTo(1L);
        assertThat(offerRepo.findById(TENANT, legacy.id()).orElseThrow().state()).isEqualTo(SecondhandOffer.State.EXPIRED);
    }

    private SecondhandListing onSale() {
        return SecondhandListing.publish(new SecondhandListing.NewListing(PublicId.random(), TENANT, seller,
                "九成新的机械键盘", "自用一年", SecondhandListing.ConditionLevel.LIKE_NEW, PRICE, "digital",
                List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, false, T0, null, null,
                SecondhandListing.TradeMode.F2F));
    }

    @Test
    @DisplayName("运营发布边界：议价留言按租户码点上限收紧")
    void tenantPublishBoundsTightenOfferMessage() {
        offerService.setMessageLimit(tenantId -> tenantId == TENANT ? 2 : 200);
        assertThatThrownBy(() -> offerService.makeOffer(tenant(buyer), listingId, 5_000L,
                null, "🎓🎓🎓", 1L, IdempotencyKey.of("offer-key-bound-0001")))
                .isInstanceOf(V2Exception.class).hasMessageContaining("最多 2");
        assertThat(offerRepo.findActive(TENANT, listingId, buyer)).isEmpty();
    }

    /** 复用领域状态机推进到 LOCKED（与生产"下单预占"同一迁移，不绕过聚合）。 */
    private SecondhandListing locked() {
        return onSale().lock(SecondhandListing.State.ON_SALE, 1L);
    }

    @Test
    @DisplayName("V182：议价时限按租户配置算死——还价 48h、接受后 6h；未配置仍走领域默认 24/2")
    void offerTtlFollowsConfiguredTiming() {
        java.util.Map<Long, com.feige.v2.commerce.domain.policy.SecondhandTradeTiming> rows =
                new java.util.concurrent.ConcurrentHashMap<>();
        rows.put(TENANT, com.feige.v2.commerce.domain.policy.SecondhandTradeTiming.of(48, 6));
        com.feige.v2.commerce.port.SecondhandTradeTimingRepository settingsRepo =
                new com.feige.v2.commerce.port.SecondhandTradeTimingRepository() {
                    @Override
                    public java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandTradeTiming> find(
                            long tenantId) {
                        return java.util.Optional.ofNullable(rows.get(tenantId));
                    }

                    @Override
                    public void save(long tenantId,
                                     com.feige.v2.commerce.domain.policy.SecondhandTradeTiming timing,
                                     PublicId updatedBy, java.time.Instant at) {
                        rows.put(tenantId, timing);
                    }
                };
        SecondhandOfferApplicationService tuned = new SecondhandOfferApplicationService(offerRepo, listings,
                listingService, verifications, idempotency,
                com.feige.v2.kernel.tx.UnitOfWork.passthrough(), time,
                new SecondhandTradeTimingService(settingsRepo));

        SecondhandOfferApplicationService.OfferView made = tuned.makeOffer(tenant(buyer), listingId, 5_000L,
                null, null, 1L, IdempotencyKey.of("offer-key-ttl-0001"));
        assertThat(made.offer().expiresAt()).as("还价有效期按配置 48 小时").isEqualTo(T0.plusSeconds(48 * 3600));

        SecondhandOfferApplicationService.OfferView accepted = tuned.accept(tenant(seller), made.offer().id(),
                IdempotencyKey.of("offer-key-ttl-0002"));
        assertThat(accepted.offer().expiresAt()).as("接受后下单窗口按配置 6 小时")
                .isEqualTo(T0.plusSeconds(6 * 3600));

        assertThat(com.feige.v2.commerce.domain.policy.SecondhandTradeTiming.DEFAULTS.offerTtlHours())
                .as("未配置时的种子值仍是 24 小时").isEqualTo(24);
    }

    @Test
    @DisplayName("历史匿名商品上的旧报价不能再被接受")
    void cannotAcceptOfferForLegacyAnonymousListing() {
        var made = offerService.makeOffer(tenant(buyer), listingId, 5_000L, null, null, 1L, KEY);
        listings.put(new SecondhandListing(listingId, TENANT, seller, "历史匿名商品", "描述正文",
                SecondhandListing.ConditionLevel.GOOD, PRICE, "digital", List.of(),
                SecondhandListing.ContactPolicy.DM_ONLY, true, SecondhandListing.State.ON_SALE,
                0L, T0, T0, 1L, null, null, null));

        assertThatThrownBy(() -> offerService.accept(tenant(seller), made.offer().id(),
                IdempotencyKey.of("offer-anon-accept-1")))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(offerRepo.findActive(TENANT, listingId, buyer)).isPresent();
    }

    @Test
    @DisplayName("闸一（复现旧缺陷）：对 LOCKED 商品还价必须 CONFLICT，不得生成误导性报价")
    void rejectsOfferOnNonSaleListing() {
        SecondhandListing target = locked();
        listings.put(target);

        assertThatThrownBy(() -> offerService.makeOffer(tenant(buyer), target.listingId(), 5_000L, null, null, 1L, KEY))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(offerRepo.size()).as("不得留下任何报价事实").isZero();
        assertThat(idempotency.size()).as("失败路径不得留下幂等占有").isZero();
    }

    @Test
    @DisplayName("闸二（复现旧缺陷）：未认证买家还价必须被认证闸拒绝")
    void rejectsUncertifiedBuyer() {
        CommerceFakes.Verifications unverified = new CommerceFakes.Verifications(false);
        SecondhandOfferApplicationService guest = new SecondhandOfferApplicationService(offerRepo, listings,
                listingService, unverified, idempotency, com.feige.v2.kernel.tx.UnitOfWork.passthrough(), time);

        assertThatThrownBy(() -> guest.makeOffer(tenant(buyer), listingId, 5_000L, null, null, 1L, KEY))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED));
        assertThat(offerRepo.size()).as("未认证还价不得留下报价").isZero();
    }

    @Test
    @DisplayName("学校动作明确允许未认证还价时按真实准入继续，不伪造认证快照")
    void schoolActionCanAllowUnverifiedOfferWithoutChangingVerificationFacts() {
        CommerceFakes.Verifications unverified = new CommerceFakes.Verifications(false);
        SecondhandOfferApplicationService configured = new SecondhandOfferApplicationService(offerRepo, listings,
                listingService, unverified, idempotency, com.feige.v2.kernel.tx.UnitOfWork.passthrough(), time);
        configured.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE,
                com.feige.v2.contracts.access.BusinessAction.Baseline.CONDITIONAL, 9));

        SecondhandOfferApplicationService.OfferView view = configured.makeOffer(tenant(buyer), listingId,
                5_000L, null, null, 1L, IdempotencyKey.of("offer-school-allow-0001"));

        assertThat(view.offer().buyerId()).isEqualTo(buyer);
        assertThat(unverified.snapshot(buyer, TENANT).certifiedAt(TENANT)).isFalse();
        assertThat(offerRepo.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("闸三（复现旧缺陷）：同键同体重试是重放，返回首次报价且不产生第二条报价事实")
    void replaysSameKeySameBody() {
        SecondhandOfferApplicationService.OfferView first = offerService.makeOffer(tenant(buyer),
                listingId, 5_000L, null, null, 1L, KEY);

        SecondhandOfferApplicationService.OfferView replayed = offerService.makeOffer(tenant(buyer),
                listingId, 5_000L, null, null, 1L, KEY);

        assertThat(replayed.offer().id()).as("重放必须返回首次报价").isEqualTo(first.offer().id());
        assertThat(offerRepo.size()).as("同键重试不得创建第二条报价").isEqualTo(1);
    }

    @Test
    @DisplayName("闸三补强：同键不同体必须 IDEMPOTENT_KEY_REUSED，不得静默当重放")
    void rejectsSameKeyDifferentBody() {
        offerService.makeOffer(tenant(buyer), listingId, 5_000L, null, null, 1L, KEY);

        assertThatThrownBy(() -> offerService.makeOffer(tenant(buyer), listingId, 6_000L, null, null, 1L, KEY))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED));
    }

    @Test
    @DisplayName("卖家接受同样消费幂等键：同键重放返回首次结论，不再 409")
    void acceptReplaysWithSameKey() {
        SecondhandOfferApplicationService.OfferView made = offerService.makeOffer(tenant(buyer), listingId,
                5_000L, null, null, 1L, KEY);

        SecondhandOfferApplicationService.OfferView accepted = offerService.accept(tenant(seller),
                made.offer().id(), KEY);
        assertThat(accepted.offer().state()).isEqualTo(SecondhandOffer.State.ACCEPTED);

        SecondhandOfferApplicationService.OfferView replayed = offerService.accept(tenant(seller),
                made.offer().id(), KEY);
        assertThat(replayed.offer().id()).isEqualTo(accepted.offer().id());
        assertThat(replayed.offer().state()).isEqualTo(SecondhandOffer.State.ACCEPTED);
    }

    @Test
    @DisplayName("接受报价先消费学校动作准入，拒绝时报价保持待处理")
    void acceptRequiresConfiguredActionDecision() {
        SecondhandOfferApplicationService.OfferView made = offerService.makeOffer(tenant(buyer), listingId,
                5_000L, null, null, 1L, KEY);
        offerService.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                request.action().verified, 7L));

        assertThatThrownBy(() -> offerService.accept(tenant(seller), made.offer().id(),
                IdempotencyKey.of("accept-denied")))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(offerRepo.findById(TENANT, made.offer().id()).orElseThrow().state())
                .isEqualTo(SecondhandOffer.State.PENDING);
    }

    @Test
    @DisplayName("正常路径回归：认证买家对在售商品还价仍然成功")
    void happyPathStillWorks() {
        SecondhandOfferApplicationService.OfferView made = offerService.makeOffer(tenant(buyer), listingId,
                5_000L, null, null, 1L, KEY);

        assertThat(made.offer().state()).isEqualTo(SecondhandOffer.State.PENDING);
        assertThat(made.offer().amount()).isEqualTo(Money.ofCnyMinor(5_000L));
        assertThat(idempotency.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("联动缺口（2026-11-07）：还价后商品被锁/下架，卖家再 accept 必须 CONFLICT，不得生成悬空 ACCEPTED")
    void rejectsAcceptWhenListingNoLongerOnSale() {
        SecondhandOfferApplicationService.OfferView made = offerService.makeOffer(tenant(buyer), listingId,
                5_000L, null, null, 1L, KEY);

        // 商品被其他订单锁单（或卖家下架）：商品不再在售——对原商品做 lock 状态迁移，不新建 ID
        SecondhandListing current = listings.findById(listingId).orElseThrow();
        listings.put(current.lock(SecondhandListing.State.ON_SALE, current.version()));

        assertThatThrownBy(() -> offerService.accept(tenant(seller), made.offer().id(),
                IdempotencyKey.of("accept-after-locked")))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(offerRepo.findById(TENANT, made.offer().id()).orElseThrow().state())
                .as("商品死了之后，报价应仍停在 PENDING（等待过期/拒绝），不得变 ACCEPTED")
                .isEqualTo(SecondhandOffer.State.PENDING);
    }
}
