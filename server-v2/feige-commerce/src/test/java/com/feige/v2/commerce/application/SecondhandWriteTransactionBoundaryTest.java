package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 商品写路径（发布/编辑/下架）与会员购买必须进入显式 {@link UnitOfWork}（P2-2 / P3-21）：
 * 这些多步写在无边界时会留下"占了幂等键却没商品"或"有商品没过额度"的残局，
 * 且失败后同一幂等键无法自愈。守卫的"单卖家下架+通知"同理（不静默删除）。
 */
@DisplayName("二手商品写路径 / 会员购买 / 配额守卫的事务边界")
class SecondhandWriteTransactionBoundaryTest {

    private static final long TENANT = 9101L;
    private static final Instant T0 = Instant.parse("2026-09-30T08:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(19_900L);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandListings listings = new CommerceFakes.SecondhandListings();
    private final CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
    private final CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
    private final CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
    private final CommerceFakes.MembershipEntitlements entitlements = new CommerceFakes.MembershipEntitlements();
    private final CommerceFakes.Verifications verifications = new CommerceFakes.Verifications(true);
    private final CountingUnitOfWork unitOfWork = new CountingUnitOfWork();

    private final SecondhandPolicyApplicationService policy = new SecondhandPolicyApplicationService(listings,
            settings, entitlements, verifications, time);
    private final SecondhandListingApplicationService listingsService = new SecondhandListingApplicationService(
            listings, orders, reservations, idempotency, identifiers, time, policy, V2Metrics.noop(), unitOfWork);
    private final SecondhandMembershipApplicationService membership = new SecondhandMembershipApplicationService(
            policy, settings, entitlements, idempotency, identifiers, time, unitOfWork);
    private final SecondhandQuotaGuardApplicationService guard = new SecondhandQuotaGuardApplicationService(
            listings, settings, entitlements, new CommerceFakes.Notifications(), PublicId.random(), time,
            V2Metrics.noop(), unitOfWork);

    private final PublicId seller = PublicId.random();

    private ActiveTenant sellerTenant() {
        return new ActiveTenant(seller, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    }

    private void configureDelistOldest(int freeQuota) {
        settings.put(1, new SecondhandGlobalSettings(
                new SecondhandGlobalSettings.Quota(freeQuota, false, true),
                new SecondhandGlobalSettings.Membership(List.of()),
                new SecondhandGlobalSettings.GraduationSeason(false, null, null, 20, false, "毕业季清仓", "公告"),
                new SecondhandGlobalSettings.ImRetention(90, true),
                new SecondhandGlobalSettings.Moderation(false),
                new SecondhandGlobalSettings.ExpiryHandling(
                        SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0),
                new SecondhandGlobalSettings.NotificationTemplates(List.of())));
    }

    private SecondhandListing seedOnSale() {
        Instant at = T0.minusSeconds(3600);
        SecondhandListing listing = new SecondhandListing(PublicId.random(), TENANT, seller,
                "在售商品", "描述正文", SecondhandListing.ConditionLevel.GOOD, PRICE, null,
                List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, SecondhandListing.State.ON_SALE,
                0L, at, at, 1L, null, null, null);
        listings.insert(listing);
        return listing;
    }

    private SecondhandListingApplicationService.PublishListing publishCommand() {
        return new SecondhandListingApplicationService.PublishListing(TENANT, "发布边界商品", "描述正文",
                SecondhandListing.ConditionLevel.GOOD, PRICE, null, List.of(),
                SecondhandListing.ContactPolicy.DM_ONLY, false, null, null, null);
    }

    @Test
    @DisplayName("发布进入显式事务")
    void publishEntersTransaction() {
        int before = unitOfWork.entered.get();
        listingsService.publish(sellerTenant(), publishCommand(), IdempotencyKey.of("boundary-publish-1"));
        assertThat(unitOfWork.entered.get()).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("编辑进入显式事务")
    void updateEntersTransaction() {
        SecondhandListing listing = seedOnSale();
        int before = unitOfWork.entered.get();
        listingsService.update(sellerTenant(),
                new SecondhandListingApplicationService.UpdateListing(TENANT, listing.listingId(),
                        "改后的标题", null, null, null, null, null, null, null, null, null, null, null),
                IdempotencyKey.of("boundary-update-1"));
        assertThat(unitOfWork.entered.get()).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("下架进入显式事务")
    void removeEntersTransaction() {
        SecondhandListing listing = seedOnSale();
        int before = unitOfWork.entered.get();
        listingsService.remove(sellerTenant(),
                new SecondhandListingApplicationService.RemoveListing(TENANT, listing.listingId(), null));
        assertThat(unitOfWork.entered.get()).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("配额守卫：每个超额卖家的下架+通知进入一次显式事务")
    void quotaGuardEntersTransactionPerSeller() {
        configureDelistOldest(2);
        for (int index = 0; index < 4; index++) {
            seedOnSale();
        }
        int before = unitOfWork.entered.get();
        var summary = guard.enforceTenant(TENANT);
        assertThat(summary.listingsDelisted()).isEqualTo(2);
        assertThat(unitOfWork.entered.get()).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("会员购买进入显式事务")
    void membershipPurchaseEntersTransaction() {
        int before = unitOfWork.entered.get();
        membership.openPurchase(sellerTenant(), SecondhandGlobalSettings.PlanCode.MONTHLY,
                IdempotencyKey.of("boundary-member-1"));
        assertThat(unitOfWork.entered.get()).isEqualTo(before + 1);
    }

    /** 记录进入事务边界的次数；动作原样执行（与 kernel 的 Passthrough 同语义）。 */
    private static final class CountingUnitOfWork implements UnitOfWork {

        private final AtomicInteger entered = new AtomicInteger();

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            entered.incrementAndGet();
            return action.get();
        }
    }
}
