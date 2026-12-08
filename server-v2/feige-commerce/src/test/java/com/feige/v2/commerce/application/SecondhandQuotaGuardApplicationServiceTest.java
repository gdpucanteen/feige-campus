package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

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
import com.feige.v2.kernel.pagination.CursorPage;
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
                    systemOperator, time, com.feige.v2.kernel.observability.V2Metrics.noop(),
                    com.feige.v2.kernel.tx.UnitOfWork.passthrough());

    private ActiveTenant seller;
    private long sequence;

    @BeforeEach
    void setUp() {
        seller = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT, 1, java.util.Set.of());
    }

    private void configure(SecondhandGlobalSettings.ExpiryHandling.Strategy strategy, int keepRecentN) {
        configure(new SecondhandGlobalSettings.Quota(2, false, true), noGraduation(), strategy, keepRecentN);
    }

    private void configure(SecondhandGlobalSettings.Quota quota,
                           SecondhandGlobalSettings.GraduationSeason graduation,
                           SecondhandGlobalSettings.ExpiryHandling.Strategy strategy, int keepRecentN) {
        settings.put(1, new SecondhandGlobalSettings(quota,
                new SecondhandGlobalSettings.Membership(List.of()),
                graduation,
                new SecondhandGlobalSettings.ImRetention(90, true),
                new SecondhandGlobalSettings.Moderation(false),
                new SecondhandGlobalSettings.ExpiryHandling(strategy, keepRecentN),
                new SecondhandGlobalSettings.NotificationTemplates(java.util.List.of())));
    }

    private static SecondhandGlobalSettings.GraduationSeason noGraduation() {
        return new SecondhandGlobalSettings.GraduationSeason(false, null, null, 20, false, "毕业季清仓", "公告");
    }

    /** 免费额度 2：发布 4 件在线（不同创建时刻，旧→新）。 */
    private void seedOnline(int count, SecondhandListing.State state) {
        for (int index = 0; index < count; index++) {
            Instant createdAt = T0.minusSeconds(3600L * (count - index));
            listings.insert(new SecondhandListing(PublicId.random(), TENANT, seller.actorId(),
                    "在线商品" + index, "描述", SecondhandListing.ConditionLevel.GOOD, PRICE, null,
                    List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, state, 0L,
                    createdAt, createdAt, 1L, null, null, null));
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

    @Test
    @DisplayName("免费不限制（freeUnlimited）：DELIST_OLDEST 整租户跳过，绝不下架")
    void freeUnlimitedNeverDelists() {
        configure(new SecondhandGlobalSettings.Quota(2, true, true), noGraduation(),
                SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0);
        seedOnline(6, SecondhandListing.State.ON_SALE);

        var summary = service.enforceTenant(TENANT);

        assertThat(summary.sellersScanned()).isZero();
        assertThat(summary.listingsDelisted()).isZero();
        assertThat(notifications.all()).isEmpty();
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId())).isEqualTo(6);
    }

    @Test
    @DisplayName("免费额度 0 即等价不限制：不得把在线商品清空")
    void zeroFreeQuotaMeansUnlimitedNeverDelists() {
        configure(new SecondhandGlobalSettings.Quota(0, false, true), noGraduation(),
                SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0);
        seedOnline(6, SecondhandListing.State.ON_SALE);

        var summary = service.enforceTenant(TENANT);

        assertThat(summary.listingsDelisted()).isZero();
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId())).isEqualTo(6);
    }

    @Test
    @DisplayName("毕业季活动不限制：窗口内守卫跳过")
    void graduationUnlimitedSkipsWithinWindow() {
        configure(new SecondhandGlobalSettings.Quota(2, false, true),
                new SecondhandGlobalSettings.GraduationSeason(true, T0.minusSeconds(3600), T0.plusSeconds(3600),
                        2, true, "毕业季清仓", "公告"),
                SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0);
        seedOnline(6, SecondhandListing.State.ON_SALE);

        var summary = service.enforceTenant(TENANT);

        assertThat(summary.listingsDelisted()).isZero();
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId())).isEqualTo(6);
    }

    @Test
    @DisplayName("毕业季窗口外回落普通额度：unlimited 只覆盖窗口内，窗口外仍按额度下架")
    void graduationWindowPassedFallsBackToFiniteQuota() {
        configure(new SecondhandGlobalSettings.Quota(2, false, true),
                new SecondhandGlobalSettings.GraduationSeason(true, T0.minusSeconds(7200), T0.minusSeconds(3600),
                        20, true, "毕业季清仓", "公告"),
                SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0);
        seedOnline(5, SecondhandListing.State.ON_SALE);

        var summary = service.enforceTenant(TENANT);

        // 窗口已结束：回落免费额度 2，在线 5 → 下架 3
        assertThat(summary.listingsDelisted()).isEqualTo(3);
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId())).isEqualTo(2);
    }

    @Test
    @DisplayName("卖家数超单轮上限：truncated=true（显式暴露，不静默漏处理）")
    void tooManySellersMarksTruncated() {
        configure(SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0);
        // 201 个卖家，每个 1 件在线（≤ 额度 2，均不超额）；单轮上限 200 → 第 201 个被截断
        for (int index = 0; index < 201; index++) {
            PublicId otherSeller = PublicId.random();
            Instant createdAt = T0.minusSeconds(60);
            listings.insert(new SecondhandListing(PublicId.random(), TENANT, otherSeller,
                    "商品" + index, "描述", SecondhandListing.ConditionLevel.GOOD, PRICE, null,
                    List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, SecondhandListing.State.ON_SALE,
                    0L, createdAt, createdAt, 1L, null, null, null));
        }

        var summary = service.enforceTenant(TENANT);

        assertThat(summary.sellersScanned()).isEqualTo(200);
        assertThat(summary.truncated()).isTrue();
    }

    @Test
    @DisplayName("卖家数未超上限：truncated=false")
    void underCapIsNotTruncated() {
        configure(SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0);
        seedOnline(3, SecondhandListing.State.ON_SALE);

        assertThat(service.enforceTenant(TENANT).truncated()).isFalse();
    }

    @Test
    @DisplayName("多副本陈旧计数：锁定读按当前在线数收口，不得把卖家删到保留额度以下")
    void staleReplicaDoesNotOverDelist() {
        configure(SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0); // 保留额度 2
        seedOnline(5, SecondhandListing.State.ON_SALE);
        // 副本 B 的陈旧读：在副本 A 提交前抓到「在线 5 件 + 商品快照」。
        List<SecondhandListing> staleSnapshot = listings.findOnlineBySellerOrdered(TENANT, seller.actorId(), 10);
        // 副本 A 正常跑一轮：删 3 件，剩 2 件。
        assertThat(service.enforceTenant(TENANT).listingsDelisted()).isEqualTo(3);
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId())).isEqualTo(2);

        StaleReplicaListings stale = new StaleReplicaListings(listings, staleSnapshot, 5);
        SecondhandQuotaGuardApplicationService replicaB = new SecondhandQuotaGuardApplicationService(stale,
                settings, entitlements, notifications, systemOperator, time,
                com.feige.v2.kernel.observability.V2Metrics.noop(),
                com.feige.v2.kernel.tx.UnitOfWork.passthrough());

        var summary = replicaB.enforceTenant(TENANT);

        assertThat(summary.listingsDelisted()).as("不得按陈旧计数再删一遍").isZero();
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId()))
                .as("保留额度 2 件不能被并发删穿").isEqualTo(2);
        assertThat(notifications.all()).as("没有真正下架就不该有第二条通知").hasSize(1);
    }

    /**
     * 模拟「副本 B 在副本 A 提交前读完」的仓储：计数与普通读清单都是陈旧的；
     * 只有锁定读返回当前事实（真库上由 {@code SELECT ... FOR UPDATE} 串行化保证）。
     */
    private static final class StaleReplicaListings implements SecondhandListingRepository {

        private final CommerceFakes.SecondhandListings delegate;
        private final List<SecondhandListing> staleOnline;
        private final long staleCount;

        StaleReplicaListings(CommerceFakes.SecondhandListings delegate, List<SecondhandListing> staleOnline,
                             long staleCount) {
            this.delegate = delegate;
            this.staleOnline = List.copyOf(staleOnline);
            this.staleCount = staleCount;
        }

        @Override
        public boolean softDelete(PublicId listingId, long tenantId,
                                  SecondhandListing.State expectedState, long expectVersion,
                                  java.time.Instant at) {
            return delegate.softDelete(listingId, tenantId, expectedState, expectVersion, at);
        }

        /** 人工编排位与配额守卫无关，原样委托（端口 V153 新增方法）。 */
        @Override
        public int writeCuratedRank(long tenantId, java.util.List<PublicId> orderedIds) {
            return delegate.writeCuratedRank(tenantId, orderedIds);
        }

        @Override
        public List<SecondhandListing> lockOnlineBySellerOrdered(long tenantId, PublicId sellerId, int limit) {
            return delegate.lockOnlineBySellerOrdered(tenantId, sellerId, limit);
        }

        @Override
        public List<SecondhandListing> findOnlineBySellerOrdered(long tenantId, PublicId sellerId, int limit) {
            return staleOnline.stream().limit(limit).toList();
        }

        @Override
        public List<SecondhandListingRepository.SellerOnlineCount> countOnlineGroupBySeller(long tenantId) {
            return List.of(new SecondhandListingRepository.SellerOnlineCount(staleOnline.get(0).sellerId(),
                    staleCount));
        }

        @Override
        public boolean compareAndSet(SecondhandListing next, SecondhandListing.State expectedState,
                                     long expectVersion) {
            return delegate.compareAndSet(next, expectedState, expectVersion);
        }

        @Override
        public Optional<SecondhandListing> findById(PublicId listingId) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public boolean insert(SecondhandListing listing) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public CursorPage<SecondhandListing> findPageBySeller(long tenantId, PublicId sellerId, String cursor,
                                                              int pageSize) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public CursorPage<SecondhandListing> findPageBySeller(long tenantId, PublicId sellerId,
                                                              SellerState state, String cursor, int pageSize) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public CursorPage<SecondhandListing> findPageByTenantForBrowse(long tenantId,
                                                                       SecondhandListingRepository.ListingFilter filter,
                                                                       String cursor, int pageSize) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public CursorPage<SecondhandListing> findPageBySellerForShowcase(long tenantId, PublicId sellerId,
                                                                         String cursor, int pageSize) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public boolean updateFields(SecondhandListing next, SecondhandListing.State expectedState,
                                    long expectVersion) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public java.util.Map<PublicId, Long> wantCountsIn(long tenantId, java.util.Collection<PublicId> listingIds) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public java.util.Map<PublicId, PublicId> coverMediaIdsIn(long tenantId,
                                                                 java.util.Collection<PublicId> listingIds) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public boolean incrementViewCount(PublicId listingId) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public long countOnlineBySeller(long tenantId, PublicId sellerId) {
            return staleCount;
        }

        @Override
        public CursorPage<SecondhandListing> findPageByState(long tenantId, SecondhandListing.State state,
                                                             String cursor, int pageSize) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public SecondhandListingRepository.ListingStats listingStatsFor(long tenantId, PublicId sellerId) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public CursorPage<SecondhandListing> findAdminTimelinePage(long tenantId, PublicId sellerId, String cursor,
                                                                   int limit) {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }

        @Override
        public List<Long> tenantsWithOnline() {
            throw new UnsupportedOperationException("不在配额守卫路径上");
        }
    }
}
