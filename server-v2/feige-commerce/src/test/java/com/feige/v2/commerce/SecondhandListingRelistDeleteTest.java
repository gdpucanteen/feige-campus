package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService.ListingPage;
import com.feige.v2.commerce.application.SecondhandListingApplicationService.RelistListing;
import com.feige.v2.commerce.application.SecondhandListingApplicationService.DeleteListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandListing.State;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * P2-4 重新上架/删除 与 P1 复合键游标分页的行为用例。
 *
 * <p>守三件事：(1) 下架不再是终态——REMOVED 可回 ON_SALE，但只有卖家本人、且 CAS 版本对齐；
 * (2) 删除是软删（deleted_at 口径），只允许 REMOVED，删后从"我发布的"等全部读视图消失；
 * (3) 价格排序的 (key, id) 双键游标翻页不重不漏——同价多行靠 id 破 tie，这是游标分页正确性的核心。
 */
class SecondhandListingRelistDeleteTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-10-01T08:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(19_900L);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandListings listings = new CommerceFakes.SecondhandListings();
    private final CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
    private final CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
    private final CommerceFakes.MembershipEntitlements entitlements = new CommerceFakes.MembershipEntitlements();
    private final CommerceFakes.Verifications verifications = new CommerceFakes.Verifications(true);
    private final CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
    private final SecondhandPolicyApplicationService policy = new SecondhandPolicyApplicationService(listings,
            settings, entitlements, verifications, time);
    private final SecondhandListingApplicationService service = new SecondhandListingApplicationService(listings,
            orders, reservations, idempotency, identifiers, time, policy,
            com.feige.v2.kernel.observability.V2Metrics.noop(),
            com.feige.v2.kernel.tx.UnitOfWork.passthrough());

    private final PublicId seller = PublicId.random();
    private final PublicId stranger = PublicId.random();

    // ------------------------------------------------------------------ P2-4 领域状态机

    @Test
    @DisplayName("领域：REMOVED → ON_SALE 重新上架成功，version+1；SOLD/ON_SALE 不可重上架")
    void relistStateMachineRules() {
        SecondhandListing removed = onSale().remove(State.ON_SALE, 1L, T0);

        SecondhandListing relisted = removed.relistTo(State.REMOVED, removed.version(), State.ON_SALE, T0);
        assertThat(relisted.state()).isEqualTo(State.ON_SALE);
        assertThat(relisted.version()).isEqualTo(removed.version() + 1);

        // relistTo 只接受 ON_SALE/REVIEWING 两个目标态；其它目标（如 SOLD）方法内即拒
        assertThat(catchThrowable(() -> removed.relistTo(State.REMOVED, removed.version(), State.SOLD, T0)))
                .isInstanceOf(V2Exception.class);
        // SOLD 不可复活
        SecondhandListing sold = onSale().lock(State.ON_SALE, 1L).markSold(State.LOCKED, 2L);
        assertThat(sold.state()).isEqualTo(State.SOLD);
        assertThat(catchThrowable(() -> sold.relistTo(State.SOLD, sold.version(), State.ON_SALE, T0)))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("领域：版本不匹配即 OPTIMISTIC_LOCK_CONFLICT（并发重上架必有一方失败）")
    void relistVersionGuard() {
        SecondhandListing removed = onSale().remove(State.ON_SALE, 1L, T0);

        Throwable thrown = catchThrowable(
                () -> removed.relistTo(State.REMOVED, removed.version() + 99L, State.ON_SALE, T0));
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    // ------------------------------------------------------------------ P2-3 原价不变式

    @Test
    @DisplayName("领域：原价可空；非空时必须高于售价——原价<=售价构造期即拒")
    void originalPriceInvariant() {
        // null 原价放行（历史行/不划线）
        assertThat(onSale().originalPrice()).isNull();
        // 原价 > 售价放行
        SecondhandListing withStrike = onSaleWith(PRICE, Money.ofCnyMinor(29_900L));
        assertThat(withStrike.originalPrice().minor()).isEqualTo(29_900L);
        // 原价 == 售价、原价 < 售价都拒
        assertThat(catchThrowable(() -> onSaleWith(PRICE, PRICE))).isInstanceOf(V2Exception.class);
        assertThat(catchThrowable(() -> onSaleWith(PRICE, Money.ofCnyMinor(9_900L))))
                .isInstanceOf(V2Exception.class);
    }

    // ------------------------------------------------------------------ P2-4 应用流：重新上架

    @Test
    @DisplayName("应用：卖家本人把下架商品重新上架回 ON_SALE；非卖家 403")
    void relistFlow() {
        SecondhandListing published = publish();
        service.remove(sellerTenant(), new SecondhandListingApplicationService.RemoveListing(
                TENANT, published.listingId(), null));

        SecondhandListing relisted = service.relist(sellerTenant(),
                new RelistListing(TENANT, published.listingId()));
        assertThat(relisted.state()).isEqualTo(State.ON_SALE);
        assertThat(listings.findById(published.listingId()).orElseThrow().state())
                .isEqualTo(State.ON_SALE);

        // 陌生人重上架他人商品 403
        assertThat(catchThrowable(() -> service.relist(strangerTenant(),
                new RelistListing(TENANT, published.listingId()))))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("应用：删除只允许 REMOVED——在售商品删除 409；删除后从我的列表消失")
    void deleteFlow() {
        SecondhandListing published = publish();
        // 在售直接删 409（要先下架）
        assertThat(catchThrowable(() -> service.delete(sellerTenant(),
                new DeleteListing(TENANT, published.listingId()))))
                .isInstanceOf(V2Exception.class);

        service.remove(sellerTenant(), new SecondhandListingApplicationService.RemoveListing(
                TENANT, published.listingId(), null));
        SecondhandListing deleted = service.delete(sellerTenant(),
                new DeleteListing(TENANT, published.listingId()));
        assertThat(deleted.state()).isEqualTo(State.REMOVED);

        // 软删生效：findById 不再返回（deleted_at IS NULL 口径）
        assertThat(listings.findById(published.listingId())).isEmpty();
        // "我发布的"列表也不再含它
        assertThat(service.myListings(sellerTenant(), new ListingPage(null, 20)).items())
                .noneMatch(item -> item.listingId().equals(published.listingId()));

        // 陌生人删他人商品 403
        SecondhandListing other = publish();
        service.remove(sellerTenant(), new SecondhandListingApplicationService.RemoveListing(
                TENANT, other.listingId(), null));
        assertThat(catchThrowable(() -> service.delete(strangerTenant(),
                new DeleteListing(TENANT, other.listingId()))))
                .isInstanceOf(V2Exception.class);
    }

    // ------------------------------------------------------------------ P1 复合键游标翻页正确性

    @Test
    @DisplayName("分页：PRICE_ASC 双键游标逐页翻完——不重不漏、价格非降序")
    void priceAscPagingNoDupNoMiss() {
        // 7 件在架商品，价格有意重复（100 出现两次）+ 打乱价格顺序播种
        long[] prices = {5_000L, 10_000L, 3_000L, 10_000L, 7_000L, 1_000L, 9_000L};
        List<PublicId> expected = new ArrayList<>();
        for (long price : prices) {
            PublicId id = PublicId.random();
            listings.insert(new SecondhandListing(id, TENANT, seller, "九成新的二手教材书", "描述", ConditionLevel.GOOD,
                    Money.ofCnyMinor(price), "books", List.of(), ContactPolicy.DM_ONLY, false,
                    State.ON_SALE, 0L, T0, T0, 1L, null, null, null));
            expected.add(id);
        }

        SecondhandListingRepository.ListingFilter filter = new SecondhandListingRepository.ListingFilter(
                null, null, null, null, null, SecondhandListingRepository.Sort.PRICE_ASC);
        List<PublicId> seen = new ArrayList<>();
        List<Long> seenPrices = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            CursorPage<SecondhandListing> page = service.browse(sellerTenant(), filter,
                    new ListingPage(cursor, 2));
            pages++;
            for (SecondhandListing item : page.items()) {
                seen.add(item.listingId());
                seenPrices.add(item.price().minor());
            }
            cursor = page.nextCursor();
            // 同价多行必须靠 id 破 tie：价格序列非降序
            for (int i = 1; i < page.items().size(); i++) {
                assertThat(page.items().get(i).price().minor())
                        .isGreaterThanOrEqualTo(page.items().get(i - 1).price().minor());
            }
        } while (cursor != null && pages < 50);

        assertThat(seen).as("翻页集合与播种集合一致（不重不漏）")
                .hasSameElementsAs(expected);
        assertThat(seen).as("同一页链上不重复")
                .hasSize(new HashSet<>(seen).size());
        assertThat(seenPrices).isSorted();
    }

    @Test
    @DisplayName("分页：PRICE_DESC 翻页同样不重不漏、价格非升序")
    void priceDescPagingNoDupNoMiss() {
        long[] prices = {5_000L, 10_000L, 3_000L, 10_000L, 7_000L, 1_000L, 9_000L};
        List<PublicId> expected = new ArrayList<>();
        for (long price : prices) {
            PublicId id = PublicId.random();
            listings.insert(new SecondhandListing(id, TENANT, seller, "九成新的二手教材书", "描述", ConditionLevel.GOOD,
                    Money.ofCnyMinor(price), "books", List.of(), ContactPolicy.DM_ONLY, false,
                    State.ON_SALE, 0L, T0, T0, 1L, null, null, null));
            expected.add(id);
        }

        SecondhandListingRepository.ListingFilter filter = new SecondhandListingRepository.ListingFilter(
                null, null, null, null, null, SecondhandListingRepository.Sort.PRICE_DESC);
        List<PublicId> seen = new ArrayList<>();
        String cursor = null;
        long prevPrice = Long.MAX_VALUE;
        int pages = 0;
        do {
            CursorPage<SecondhandListing> page = service.browse(sellerTenant(), filter,
                    new ListingPage(cursor, 2));
            pages++;
            for (SecondhandListing item : page.items()) {
                seen.add(item.listingId());
                assertThat(item.price().minor()).isLessThanOrEqualTo(prevPrice);
                prevPrice = item.price().minor();
            }
            cursor = page.nextCursor();
        } while (cursor != null && pages < 50);

        assertThat(seen).hasSameElementsAs(expected);
        assertThat(seen).hasSize(new HashSet<>(seen).size());
    }

    // ------------------------------------------------------------------ 夹具

    /** 直建 ON_SALE 商品（绕开发布链路），价格默认 PRICE，可覆盖原价。 */
    private static SecondhandListing onSale() {
        return onSaleWith(PRICE, null);
    }

    private static SecondhandListing onSaleWith(Money price, Money originalPrice) {
        return new SecondhandListing(PublicId.random(), TENANT, PublicId.random(), "在架商品", "描述",
                ConditionLevel.GOOD, price, "books", List.of(), ContactPolicy.DM_ONLY, false,
                State.ON_SALE, 0L, T0, T0, 1L, null, originalPrice, null);
    }

    private SecondhandListing publish() {
        return service.publish(sellerTenant(), new SecondhandListingApplicationService.PublishListing(
                TENANT, "在架商品", "描述正文", ConditionLevel.GOOD, PRICE, "books", List.of(),
                ContactPolicy.DM_ONLY, false, null, null, null),
                com.feige.v2.contracts.idempotency.IdempotencyKey.of("publish-" + PublicId.random().value()));
    }

    private ActiveTenant sellerTenant() {
        return new ActiveTenant(seller, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    }

    private ActiveTenant strangerTenant() {
        return new ActiveTenant(stranger, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    }
}
