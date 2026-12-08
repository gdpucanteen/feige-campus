package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 到期回落预览（V46 §8.8）：与下架守卫共用同一额度口径——
 * "免费不限制"（freeUnlimited 或 freeListingQuota==0）时不得虚报"有商品将被下架"。
 */
class SecondhandPolicyApplicationServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-30T08:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(1_000L);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandListings listings = new CommerceFakes.SecondhandListings();
    private final CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
    private final CommerceFakes.MembershipEntitlements entitlements = new CommerceFakes.MembershipEntitlements();
    private final CommerceFakes.Verifications verifications = new CommerceFakes.Verifications(true);

    private final SecondhandPolicyApplicationService service =
            new SecondhandPolicyApplicationService(listings, settings, entitlements, verifications, time);

    private ActiveTenant seller;

    @BeforeEach
    void setUp() {
        seller = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT, 1, java.util.Set.of());
    }

    private void configure(SecondhandGlobalSettings.Quota quota,
                           SecondhandGlobalSettings.GraduationSeason graduation,
                           SecondhandGlobalSettings.ExpiryHandling.Strategy strategy, int keepRecentN) {
        settings.put(1, new SecondhandGlobalSettings(quota, new SecondhandGlobalSettings.Membership(List.of()),
                graduation, new SecondhandGlobalSettings.ImRetention(90, true),
                new SecondhandGlobalSettings.Moderation(false),
                new SecondhandGlobalSettings.ExpiryHandling(strategy, keepRecentN),
                new SecondhandGlobalSettings.NotificationTemplates(List.of())));
    }

    /** 免费额度 2：发布 count 件在线商品（不同创建时刻，旧→新）。 */
    private void seedOnline(int count) {
        for (int index = 0; index < count; index++) {
            Instant createdAt = T0.minusSeconds(3600L * (count - index));
            listings.insert(new SecondhandListing(PublicId.random(), TENANT, seller.actorId(),
                    "在线商品" + index, "描述", SecondhandListing.ConditionLevel.GOOD, PRICE, null,
                    List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, SecondhandListing.State.ON_SALE,
                    0L, createdAt, createdAt, 1L, null, null, null));
        }
    }

    @Test
    void schoolAllowsUnverifiedSellerWithoutChangingCertificationOrQuota() {
        var unverified = new SecondhandPolicyApplicationService(listings, settings, entitlements,
                new CommerceFakes.Verifications(false), time);
        unverified.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE,
                request.action().unverified, 10));
        configure(new SecondhandGlobalSettings.Quota(2, false, true), noGraduation(),
                SecondhandGlobalSettings.ExpiryHandling.Strategy.KEEP_ALL, 0);
        var result = unverified.assertCanPublish(seller);
        assertThat(result.canPublish()).isTrue();
        assertThat(result.certification()).isEqualTo(com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED);
        seedOnline(2);
        assertThat(unverified.publishPolicy(seller).reasonCode()).isEqualTo("MEMBERSHIP_REQUIRED");
    }

    private static SecondhandGlobalSettings.GraduationSeason noGraduation() {
        return new SecondhandGlobalSettings.GraduationSeason(false, null, null, 20, false, "毕业季清仓", "公告");
    }

    @Test
    @DisplayName("有限额度 DELIST_OLDEST：预览回落额度与超额清单")
    void finiteQuotaPreviewsAffected() {
        configure(new SecondhandGlobalSettings.Quota(2, false, true), noGraduation(),
                SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0);
        seedOnline(5);

        var preview = service.expiryPreview(seller);

        assertThat(preview.freeQuotaAfterExpiry()).isEqualTo(2);
        assertThat(preview.onlineCount()).isEqualTo(5);
        assertThat(preview.affected()).hasSize(3);
    }

    @Test
    @DisplayName("免费不限制（freeUnlimited）：预览受影响清单为空，不虚报下架")
    void freeUnlimitedPreviewsNothing() {
        configure(new SecondhandGlobalSettings.Quota(2, true, true), noGraduation(),
                SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0);
        seedOnline(5);

        assertThat(service.expiryPreview(seller).affected()).isEmpty();
    }

    @Test
    @DisplayName("免费额度 0 即不限制：预览受影响清单为空")
    void zeroFreeQuotaPreviewsNothing() {
        configure(new SecondhandGlobalSettings.Quota(0, false, true), noGraduation(),
                SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST, 0);
        seedOnline(5);

        assertThat(service.expiryPreview(seller).affected()).isEmpty();
    }

    @Test
    @DisplayName("KEEP_ALL：预览恒为空（全部保留豁免）")
    void keepAllPreviewsNothing() {
        configure(new SecondhandGlobalSettings.Quota(2, false, true), noGraduation(),
                SecondhandGlobalSettings.ExpiryHandling.Strategy.KEEP_ALL, 0);
        seedOnline(5);

        assertThat(service.expiryPreview(seller).affected()).isEmpty();
    }
}
