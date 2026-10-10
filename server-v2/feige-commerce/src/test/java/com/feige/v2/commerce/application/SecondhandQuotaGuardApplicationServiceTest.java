package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.fakes.CommerceFakes.ProfileAccessAudit;
import com.feige.v2.commerce.fakes.CommerceFakes.Verifications;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandProfileAccessAuditRepository.AccessRecord;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 到期超额处理（V46）：策略开关、从旧到新下架、LOCKED 豁免、无会员才处理、卖家通知。
 */
class SecondhandQuotaGuardApplicationServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-30T08:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(1_000L);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandListings listings = new CommerceFakes.SecondhandListings();
    private final CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
    private final CommerceFakes.MembershipEntitlements entitlements = new CommerceFakes.MembershipEntitlements();
    private final CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();
    private final PublicId systemOperator = PublicId.random();

    private final SecondhandQuotaGuardApplicationService service =
            new SecondhandQuotaGuardApplicationService(listings, settings, entitlements, notifications,
                    systemOperator, time, com.feige.v2.kernel.observability.V2Metrics.noop());

    private ActiveTenant seller;
    private long sequence;

    @BeforeEach
    void setUp() {
        seller = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT, 1, java.util.Set.of());
    }

    private void configure(SecondhandGlobalSettings.ExpiryHandling.Strategy strategy, int keepRecentN) {
        settings.put(1, new SecondhandGlobalSettings(
                new SecondhandGlobalSettings.Quota(2, false, true),
                new SecondhandGlobalSettings.Membership(List.of()),
                new SecondhandGlobalSettings.GraduationSeason(false, null, null, 20, false, "毕业季清仓", "公告"),
                new SecondhandGlobalSettings.ImRetention(90, true),
                new SecondhandGlobalSettings.Moderation(false),
                new SecondhandGlobalSettings.ExpiryHandling(strategy, keepRecentN),
                new SecondhandGlobalSettings.NotificationTemplates(java.util.List.of())));
    }

    /** 免费额度 2：发布 4 件在线（不同创建时刻，旧→新）。 */
    private void seedOnline(int count, SecondhandListing.State state) {
        for (int index = 0; index < count; index++) {
            Instant createdAt = T0.minusSeconds(3600L * (count - index));
            listings.insert(new SecondhandListing(PublicId.random(), TENANT, seller.actorId(),
                    "在线商品" + index, "描述", SecondhandListing.ConditionLevel.GOOD, PRICE, null,
                    List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, state, 0L,
                    createdAt, createdAt, 1L, null));
            sequence++;
        }
    }

    @Test
    @DisplayName("KEEP_ALL（默认）：干净跳过，不下架任何商品")
    void keepAllSkips() {
        configure(SecondhandGlobalSettings.ExpiryHandling.Strategy.KEEP_ALL, 0);
        seedOnline(4, SecondhandListing.State.ON_SALE);

        var summary = service.enforceTenant(TENANT);

        assertThat(summary.sellersScanned()).isZero();
        assertThat(summary.listingsDelisted()).isZero();
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId())).isEqualTo(4);
    }

    @Test
    @DisplayName("DELIST_OLDEST：从旧到新下架至额度内，LOCKED 豁免，卖家收到通知")
    void delistOldestBeyondQuota() {
        configure(SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0);
        seedOnline(3, SecondhandListing.State.ON_SALE);
        seedOnline(1, SecondhandListing.State.LOCKED);

        var summary = service.enforceTenant(TENANT);

        // 在线 4、额度 2：从旧到新下 2 件；LOCKED 豁免
        assertThat(summary.listingsDelisted()).isEqualTo(2);
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId())).isEqualTo(2);
        // 剩余两件：最新的 ON_SALE 与交易占用的 LOCKED（从旧到新下掉的是两件更旧的 ON_SALE）
        var remaining = listings.findOnlineBySellerOrdered(TENANT, seller.actorId(), 10);
        assertThat(remaining).extracting(SecondhandListing::state)
                .containsExactlyInAnyOrder(SecondhandListing.State.ON_SALE,
                        SecondhandListing.State.LOCKED);
        assertThat(notifications.all()).hasSize(1);
    }

    @Test
    @DisplayName("有生效会员的卖家额度未回落，本轮不处理")
    void activeMembershipSkipsSeller() {
        configure(SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0);
        seedOnline(4, SecondhandListing.State.ON_SALE);
        Instant start = T0.minusSeconds(3600);
        entitlements.insert(com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository.Entitlement
                .pending(PublicId.random(), TENANT, seller.actorId(),
                        new com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository.Entitlement.Plan(
                                SecondhandGlobalSettings.PlanCode.MONTHLY, 30),
                        800, "CNY", 10, start));
        var pending = entitlements.findPending(TENANT, seller.actorId()).orElseThrow();
        entitlements.compareAndSet(pending.activate(PublicId.random(), start, null),
                com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository.Entitlement.State.PENDING, 1L);

        var summary = service.enforceTenant(TENANT);

        assertThat(summary.sellersOverQuota()).isZero();
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId())).isEqualTo(4);
    }

    @Test
    @DisplayName("keepRecentN 扩底：额度 2 + N 1 = 保留 3 件，只下 1 件")
    void keepRecentNExtendsRetention() {
        configure(SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 1);
        seedOnline(4, SecondhandListing.State.ON_SALE);

        var summary = service.enforceTenant(TENANT);

        assertThat(summary.listingsDelisted()).isEqualTo(1);
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId())).isEqualTo(3);
    }
}
