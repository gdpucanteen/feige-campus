package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.fakes.CommerceFakes.ListingReviews;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository.ReviewRecord;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository.ReviewRecord.Decision;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 商品审核流（V43）：开关驱动的发布初始态、恰好一次决策、驳回理由、决策留痕。
 */
class SecondhandListingReviewApplicationServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-30T08:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(1_500L);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandListings listings = new CommerceFakes.SecondhandListings();
    private final ListingReviews reviews = new CommerceFakes.ListingReviews();
    private final CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
    private final CommerceFakes.MembershipEntitlements entitlements = new CommerceFakes.MembershipEntitlements();
    private final CommerceFakes.Verifications verifications = new CommerceFakes.Verifications(true);
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();

    private final SecondhandPolicyApplicationService policy = new SecondhandPolicyApplicationService(listings,
            settings, entitlements, verifications, time);
    private final SecondhandListingApplicationService publishService =
            new SecondhandListingApplicationService(listings, new CommerceFakes.SecondhandOrders(),
                    new CommerceFakes.Reservations(), idempotency,
                    identifiers, time, policy, com.feige.v2.kernel.observability.V2Metrics.noop());
    private final SecondhandListingReviewApplicationService service =
            new SecondhandListingReviewApplicationService(listings, reviews, time);

    private ActiveTenant admin;
    private ActiveTenant seller;

    @BeforeEach
    void setUp() {
        admin = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1, java.util.Set.of());
        seller = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT, 1, java.util.Set.of());
    }

    private void enableReview(boolean enabled) {
        settings.put(1, new SecondhandGlobalSettings(
                new SecondhandGlobalSettings.Quota(4, false, true),
                new SecondhandGlobalSettings.Membership(List.of()),
                new SecondhandGlobalSettings.GraduationSeason(false, null, null, 20, false, "毕业季清仓", "公告"),
                new SecondhandGlobalSettings.ImRetention(90, true),
                new SecondhandGlobalSettings.Moderation(enabled),
                new SecondhandGlobalSettings.ExpiryHandling(
                        SecondhandGlobalSettings.ExpiryHandling.Strategy.KEEP_ALL, 0),
                new SecondhandGlobalSettings.NotificationTemplates(java.util.List.of())));
    }

    private SecondhandListing publishUnderCurrentSwitch() {
        return publishService.publish(seller, new SecondhandListingApplicationService.PublishListing(
                TENANT, "审核流测试商品", "描述正文", SecondhandListing.ConditionLevel.GOOD, PRICE, null,
                List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false),
                IdempotencyKey.of("review-flow-" + identifiers.hashCode() + "-" + reviews.all().size()
                        + "-" + listings.all().size()));
    }

    @Test
    @DisplayName("审核开关关闭：发布即上架（V18 行为保持）")
    void publishGoesStraightOnSaleWhenSwitchOff() {
        enableReview(false);
        assertThat(publishUnderCurrentSwitch().state()).isEqualTo(SecondhandListing.State.ON_SALE);
    }

    @Test
    @DisplayName("审核开关开启：发布进入 REVIEWING，不占额度、校内不可见")
    void publishEnterReviewingWhenSwitchOn() {
        enableReview(true);
        SecondhandListing listing = publishUnderCurrentSwitch();
        assertThat(listing.state()).isEqualTo(SecondhandListing.State.REVIEWING);
        assertThat(listing.state().publiclyVisible()).isFalse();
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId())).isZero();
    }

    @Test
    @DisplayName("通过：REVIEWING → ON_SALE，决策落一行记录；重复审核 409")
    void approveMovesToOnSaleAndRecordsOnce() {
        enableReview(true);
        SecondhandListing listing = publishUnderCurrentSwitch();
        SecondhandListing after = service.review(admin, new SecondhandListingReviewApplicationService.ReviewCommand(
                TENANT, listing.listingId(), Decision.APPROVE, "成色与描述一致，通过"));

        assertThat(after.state()).isEqualTo(SecondhandListing.State.ON_SALE);
        assertThat(reviews.all()).hasSize(1);

        Throwable replay = catchThrowable(() -> service.review(admin,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, listing.listingId(),
                        Decision.REJECT, "重复决策")));
        assertThat(((V2Exception) replay).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(reviews.all()).hasSize(1);
    }

    @Test
    @DisplayName("驳回：REVIEWING → REJECTED 终态，不可复活")
    void rejectIsTerminal() {
        enableReview(true);
        SecondhandListing listing = publishUnderCurrentSwitch();
        SecondhandListing after = service.review(admin, new SecondhandListingReviewApplicationService.ReviewCommand(
                TENANT, listing.listingId(), Decision.REJECT, "图片与实物不符"));

        assertThat(after.state()).isEqualTo(SecondhandListing.State.REJECTED);
        assertThat(after.state().publiclyVisible()).isFalse();

        Throwable revive = catchThrowable(() -> service.review(admin,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, listing.listingId(),
                        Decision.APPROVE, "改好了")));
        assertThat(((V2Exception) revive).errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("非管理员/空白理由被拒；RECORD 决策人留痕")
    void guardsAndAttribution() {
        enableReview(true);
        SecondhandListing listing = publishUnderCurrentSwitch();

        Throwable notAdmin = catchThrowable(() -> service.review(seller,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, listing.listingId(),
                        Decision.APPROVE, "自审自过")));
        assertThat(((V2Exception) notAdmin).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);

        Throwable blankReason = catchThrowable(() -> service.review(admin,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, listing.listingId(),
                        Decision.REJECT, "  ")));
        assertThat(((V2Exception) blankReason).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);

        service.review(admin, new SecondhandListingReviewApplicationService.ReviewCommand(
                TENANT, listing.listingId(), Decision.APPROVE, "复核通过"));
        ReviewRecord record = reviews.all().get(0);
        assertThat(record.reviewerId()).isEqualTo(admin.actorId());
        assertThat(record.decision()).isEqualTo(Decision.APPROVE);
    }
}
