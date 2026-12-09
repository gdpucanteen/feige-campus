package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.fakes.CommerceFakes.ListingReviews;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository.ReviewRecord;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository.ReviewRecord.Decision;
import com.feige.v2.commerce.port.SecondhandListingRepository.PhotoReviewCandidate;
import com.feige.v2.commerce.port.SecondhandListingRepository.PhotoReviewSample;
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
                    identifiers, time, policy, com.feige.v2.kernel.observability.V2Metrics.noop(),
                    com.feige.v2.kernel.tx.UnitOfWork.passthrough());
    private final SecondhandListingReviewApplicationService service =
            new SecondhandListingReviewApplicationService(listings, reviews, noopFeeSnapshots(), policy, time,
                    com.feige.v2.kernel.tx.UnitOfWork.passthrough(), idempotency, notice -> {});

    private ActiveTenant admin;
    private ActiveTenant seller;

    @BeforeEach
    void setUp() {
        admin = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1, java.util.Set.of());
        seller = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT, 1, java.util.Set.of());
    }

    private void enableReviewWithQuota(int freeQuota) {
        enableReview(true, freeQuota);
    }

    private void enableReview(boolean enabled) {
        enableReview(enabled, 4);
    }

    private void enableReview(boolean enabled, int freeQuota) {
        settings.put(1, new SecondhandGlobalSettings(
                new SecondhandGlobalSettings.Quota(freeQuota, false, true),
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
                List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, null, null, null),
                IdempotencyKey.of("review-flow-" + identifiers.hashCode() + "-" + reviews.all().size()
                        + "-" + listings.all().size()));
    }

    @Test
    @DisplayName("ReviewSla 只读当前租户配置与时钟，null 表示不告警且不改变审核状态")
    void reviewSlaIsAReadOnlyProjection() {
        var defaults = SecondhandGlobalSettings.defaults();
        assertThat(service.reviewSla(TENANT).reviewSlaHours()).isNull();
        settings.put(1, new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), defaults.feePolicy(),
                new SecondhandGlobalSettings.OperationalSettings(defaults.operational().creditRewards(),
                        defaults.operational().wantControls(), new SecondhandGlobalSettings.ReviewSla(24),
                        defaults.operational().publishBounds())));
        time.advance(java.time.Duration.ofHours(2));
        var snapshot = service.reviewSla(TENANT);
        assertThat(snapshot.reviewSlaHours()).isEqualTo(24);
        assertThat(snapshot.now()).isEqualTo(T0.plusSeconds(7200));
    }

    @Test
    @DisplayName("跨校审核详情/通过/下架均走租户投影并统一 404，与不存在不可区分")
    void crossTenantReviewPathsUseScopedProjection() {
        enableReview(false);
        SecondhandListing listing = publishUnderCurrentSwitch();
        ActiveTenant foreignAdmin = new ActiveTenant(PublicId.random(), TENANT + 1, TENANT + 1,
                ActorRole.SCHOOL_ADMIN, 1, java.util.Set.of());
        listings.resetReadCalls();

        assertNotFound(() -> service.detail(foreignAdmin, listing.listingId()));
        assertNotFound(() -> service.review(foreignAdmin,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT + 1, listing.listingId(),
                        Decision.APPROVE, "跨校不得审核")));
        assertNotFound(() -> service.adminDelist(foreignAdmin,
                new SecondhandListingReviewApplicationService.AdminDelistCommand(TENANT + 1,
                        listing.listingId(), "跨校不得下架", null), IdempotencyKey.of("test-foreign-takedown")));
        assertNotFound(() -> service.detail(admin, PublicId.random()));

        assertThat(listings.unscopedReads()).as("审核面不得先按全局主键读取并解密").isZero();
        assertThat(listings.tenantScopedReads()).isEqualTo(4);
        assertThat(reviews.all()).isEmpty();
        assertThat(listings.findByIdInTenant(listing.listingId(), TENANT).orElseThrow().state())
                .isEqualTo(SecondhandListing.State.ON_SALE);
    }

    private static void assertNotFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThat(catchThrowable(call)).isInstanceOfSatisfying(V2Exception.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    void moderationReasonIsOnlyAvailableToTheListingOwner() {
        var pending = SecondhandListing.publish(new SecondhandListing.NewListing(PublicId.random(), TENANT,
                seller.actorId(), "被驳回的商品", "描述", SecondhandListing.ConditionLevel.GOOD, PRICE,
                "图书", List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, true, T0,
                null, null, null, 0));
        var listing = pending.rejectReview("请补充商品实拍并说明缺少的配件", T0);
        listings.insert(listing);
        var rejection = new ReviewRecord(PublicId.random(), TENANT, listing.listingId(), admin.actorId(),
                Decision.REJECT, "请补充商品实拍并说明缺少的配件", T0);
        reviews.insert(rejection);

        publishService.setListingReviews(reviews);
        assertThat(publishService.ownerModerationReason(admin, listing)).isEmpty();
        assertThat(publishService.ownerModerationReason(seller, listing))
                .contains("请补充商品实拍并说明缺少的配件");
        var otherStudent = new ActiveTenant(PublicId.random(), TENANT, TENANT,
                ActorRole.STUDENT, 1, java.util.Set.of());
        assertThat(publishService.ownerModerationReason(otherStudent, listing)).isEmpty();
        var foreignSeller = new ActiveTenant(PublicId.random(), TENANT + 1, TENANT + 1,
                ActorRole.STUDENT, 1, java.util.Set.of());
        assertThat(catchThrowable(() -> publishService.ownerModerationReason(foreignSeller, listing)))
                .isInstanceOfSatisfying(V2Exception.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.TENANT_MISMATCH));
    }

    @Test
    void lowPriceReviewIsDisabledByDefaultAndOnlySignalsConfiguredCategoryThreshold() {
        SecondhandGlobalSettings defaults = SecondhandGlobalSettings.defaults();
        var defaultCheapBook = SecondhandListing.publish(new SecondhandListing.NewListing(PublicId.random(), TENANT,
                seller.actorId(), "默认低价教材", "校内自提", SecondhandListing.ConditionLevel.GOOD,
                Money.ofCnyMinor(100), "图书", List.of(), SecondhandListing.ContactPolicy.DM_ONLY,
                false, true, T0, null, null, null, 0));
        assertThat(service.lowPriceReview(admin, defaultCheapBook)).isEmpty();
        var categoryRule = new com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy.CategoryOverride(
                "BOOKS", new com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy.Rule(
                        true, 1200, List.of("全套")));
        var lowPrice = new com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy(
                new com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy.Rule(false, 1000),
                List.of(categoryRule));
        settings.put(1, new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(),
                new SecondhandGlobalSettings.Moderation(false, defaults.moderation().photoReview(), lowPrice),
                defaults.expiryHandling(), defaults.notificationTemplates()));
        service.setCategoryCodesByName(name -> name.equals("图书") ? List.of("BOOKS") : List.of());
        var cheapBook = SecondhandListing.publish(new SecondhandListing.NewListing(PublicId.random(), TENANT,
                seller.actorId(), "低价教材", "校内自提", SecondhandListing.ConditionLevel.GOOD,
                Money.ofCnyMinor(1000), "图书", List.of(), SecondhandListing.ContactPolicy.DM_ONLY,
                false, true, T0, null, null, null, 0));
        assertThat(service.lowPriceReview(admin, cheapBook))
                .contains(new SecondhandListingReviewApplicationService.LowPriceReviewSignal(1000, 1200));

        var normalBook = SecondhandListing.publish(new SecondhandListing.NewListing(PublicId.random(), TENANT,
                seller.actorId(), "正常价教材", "校内自提", SecondhandListing.ConditionLevel.GOOD,
                Money.ofCnyMinor(1201), "图书", List.of(), SecondhandListing.ContactPolicy.DM_ONLY,
                false, true, T0, null, null, null, 0));
        assertThat(service.lowPriceReview(admin, normalBook)).isEmpty();

        var cheapLamp = SecondhandListing.publish(new SecondhandListing.NewListing(PublicId.random(), TENANT,
                seller.actorId(), "低价台灯", "校内自提", SecondhandListing.ConditionLevel.GOOD,
                Money.ofCnyMinor(100), "其他", List.of(), SecondhandListing.ContactPolicy.DM_ONLY,
                false, true, T0, null, null, null, 0));
        assertThat(service.lowPriceReview(admin, cheapLamp)).isEmpty();
        var fullSetClaim = SecondhandListing.publish(new SecondhandListing.NewListing(PublicId.random(), TENANT,
                seller.actorId(), "全套教材", "仅售封面配件", SecondhandListing.ConditionLevel.GOOD,
                Money.ofCnyMinor(50_000), "图书", List.of(), SecondhandListing.ContactPolicy.DM_ONLY,
                false, true, T0, null, null, null, 0));
        assertThat(service.lowPriceReview(admin, fullSetClaim))
                .contains(new SecondhandListingReviewApplicationService.LowPriceReviewSignal(
                        50_000, 1200, false, List.of("全套")));
        var foreignAdmin = new ActiveTenant(PublicId.random(), TENANT + 1, TENANT + 1,
                ActorRole.SCHOOL_ADMIN, 1, java.util.Set.of());
        assertThat(catchThrowable(() -> service.lowPriceReview(foreignAdmin, cheapBook)))
                .isInstanceOfSatisfying(V2Exception.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.TENANT_MISMATCH));
        assertThat(cheapBook.state()).isEqualTo(SecondhandListing.State.REVIEWING);
        assertThat(fullSetClaim.state()).isEqualTo(SecondhandListing.State.REVIEWING);
    }

    @Test
    void photoReviewMatchesOnlyFullyVerifiedExactSetsAndReportsSampleLimits() {
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        PublicId copied = PublicId.random();
        PublicId unavailable = PublicId.random();
        PublicId distinct = PublicId.random();
        var listing = SecondhandListing.publish(new SecondhandListing.NewListing(PublicId.random(), TENANT,
                seller.actorId(), "不同版次待人工核实", "描述正文", SecondhandListing.ConditionLevel.GOOD,
                PRICE, "图书", List.of(first, second), SecondhandListing.ContactPolicy.DM_ONLY, false, true, T0,
                null, null, null, 0));
        var match = new PhotoReviewCandidate(PublicId.random(), "同图教材", T0.minusSeconds(60), List.of(second, copied));
        var incomplete = new PhotoReviewCandidate(PublicId.random(), "有图待核验", T0.minusSeconds(90),
                List.of(first, unavailable));
        var differentAlbum = new PhotoReviewCandidate(PublicId.random(), "其他版次书页", T0.minusSeconds(120),
                List.of(first, distinct));
        var repository = org.mockito.Mockito.mock(com.feige.v2.commerce.port.SecondhandListingRepository.class);
        org.mockito.Mockito.when(repository.sampleSellerPhotos(TENANT, seller.actorId(), listing.listingId(),
                "图书", listing.mediaIds(), T0.minusSeconds(7200), T0, 3))
                .thenReturn(new PhotoReviewSample(List.of(match, incomplete, differentAlbum),
                        Map.of(first, "a", copied, "a", second, "b", distinct, "c"), 3, true));
        settings.put(1, new SecondhandGlobalSettings(SecondhandGlobalSettings.defaults().quota(),
                SecondhandGlobalSettings.defaults().membership(), SecondhandGlobalSettings.defaults().graduationSeason(),
                SecondhandGlobalSettings.defaults().imRetention(),
                new SecondhandGlobalSettings.Moderation(false, new com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy(
                        new com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy.Rule(true, 2, 3),
                        List.of())), SecondhandGlobalSettings.defaults().expiryHandling(),
                SecondhandGlobalSettings.defaults().notificationTemplates()));
        var reader = new SecondhandListingReviewApplicationService(repository, reviews, noopFeeSnapshots(), policy,
                time, com.feige.v2.kernel.tx.UnitOfWork.passthrough(), idempotency, notice -> {});

        var signal = reader.duplicatePhotoReview(admin, listing);
        org.mockito.Mockito.verify(repository).sampleSellerPhotos(TENANT, seller.actorId(), listing.listingId(),
                "图书", listing.mediaIds(), T0.minusSeconds(7200), T0, 3);

        assertThat(signal.subjectComparable()).isTrue();
        assertThat(signal.examinedCount()).isEqualTo(3);
        assertThat(signal.truncated()).isTrue();
        assertThat(signal.unverifiedCount()).isEqualTo(1);
        assertThat(signal.matches()).extracting(row -> row.listingId()).containsExactly(match.listingId());
        assertThat(listing.state()).isEqualTo(SecondhandListing.State.REVIEWING);
        assertThat(reviews.all()).isEmpty();

        var defaults = SecondhandGlobalSettings.defaults();
        var threshold = new com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy.Rule(true, 2, 3, 2, List.of());
        settings.put(2, new SecondhandGlobalSettings(defaults.quota(), defaults.membership(), defaults.graduationSeason(),
                defaults.imRetention(), new SecondhandGlobalSettings.Moderation(false,
                        new com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy(threshold, List.of())),
                defaults.expiryHandling(), defaults.notificationTemplates()));
        assertThat(reader.duplicatePhotoReview(admin, listing).matches()).isEmpty();

        var exclusion = new com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy.Rule(true, 2, 3, 1,
                List.of("同图教材"));
        settings.put(3, new SecondhandGlobalSettings(defaults.quota(), defaults.membership(), defaults.graduationSeason(),
                defaults.imRetention(), new SecondhandGlobalSettings.Moderation(false,
                        new com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy(exclusion, List.of())),
                defaults.expiryHandling(), defaults.notificationTemplates()));
        assertThat(reader.duplicatePhotoReview(admin, listing).matchedCount()).isZero();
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
    @DisplayName("P1-S3 复现旧缺陷：批准上架超卖家免费额度必须 QUOTA_EXCEEDED，商品留在 REVIEWING")
    void approveBeyondQuotaIsRejected() {
        enableReviewWithQuota(1);
        SecondhandListing first = publishUnderCurrentSwitch();
        SecondhandListing second = publishUnderCurrentSwitch();

        SecondhandListing approved = service.review(admin,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, first.listingId(),
                        Decision.APPROVE, "额度内第一件"));
        assertThat(approved.state()).isEqualTo(SecondhandListing.State.ON_SALE);

        Throwable over = catchThrowable(() -> service.review(admin,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, second.listingId(),
                        Decision.APPROVE, "第二件超额度")));
        assertThat(((V2Exception) over).errorCode()).isEqualTo(ErrorCode.QUOTA_EXCEEDED);
        // 台架无真实事务：撤回兜底必须把第二件拉回 REVIEWING，而不是留在"已上架无额度"的残局
        assertThat(listings.findById(second.listingId()).orElseThrow().state())
                .as("超限上架必须被撤回，不得留下已上架的残局").isEqualTo(SecondhandListing.State.REVIEWING);
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId())).isEqualTo(1);
    }

    @Test
    @DisplayName("P1-S3 回归：额度内的批准上架不受影响")
    void approveWithinQuotaStillWorks() {
        enableReviewWithQuota(2);
        SecondhandListing first = publishUnderCurrentSwitch();
        SecondhandListing second = publishUnderCurrentSwitch();

        service.review(admin, new SecondhandListingReviewApplicationService.ReviewCommand(
                TENANT, first.listingId(), Decision.APPROVE, "第一件"));
        SecondhandListing approved = service.review(admin,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, second.listingId(),
                        Decision.APPROVE, "第二件"));

        assertThat(approved.state()).isEqualTo(SecondhandListing.State.ON_SALE);
        assertThat(listings.countOnlineBySeller(TENANT, seller.actorId())).isEqualTo(2);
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

    @Test
    @DisplayName("审核落库段在显式工作单元内：权限/理由/状态闸在边界外拒（0 次），CAS+决策行在边界内（1 次）")
    void reviewWritesShareOneTransactionBoundary() {
        enableReview(true);
        RecordingUnitOfWork tx = new RecordingUnitOfWork();
        SecondhandListingReviewApplicationService guarded =
                new SecondhandListingReviewApplicationService(listings, reviews, noopFeeSnapshots(), policy, time,
                        tx, idempotency, notice -> {});
        SecondhandListing listing = publishUnderCurrentSwitch();

        // 边界外拒绝：三条前置闸都不该惊动事务——它们不写任何东西。
        // 这一发同时证明探针有牙：把边界提到校验之前就会在这里红。
        assertThat(catchThrowable(() -> guarded.review(seller,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, listing.listingId(),
                        Decision.APPROVE, "自审自过")))).isInstanceOf(V2Exception.class);
        assertThat(catchThrowable(() -> guarded.review(admin,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, listing.listingId(),
                        Decision.REJECT, "  ")))).isInstanceOf(V2Exception.class);
        assertThat(catchThrowable(() -> guarded.review(admin,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, PublicId.random(),
                        Decision.APPROVE, "不存在的商品")))).isInstanceOf(V2Exception.class);
        assertThat(tx.entered.get()).as("前置闸拒绝不得进入事务边界").isZero();

        // 边界内拒绝：CAS 输了同样是"进了事务之后失败"，必须原样抛出（不许被包装成框架异常）
        SecondhandListing approved = guarded.review(admin,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, listing.listingId(),
                        Decision.APPROVE, "通过"));
        assertThat(approved.state()).isEqualTo(SecondhandListing.State.ON_SALE);
        assertThat(tx.entered.get()).as("一次成功审核恰好一个工作单元").isEqualTo(1);

        Throwable second = catchThrowable(() -> guarded.review(admin,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, listing.listingId(),
                        Decision.REJECT, "重复审核")));
        assertThat(((V2Exception) second).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(tx.entered.get()).as("重放审核在边界外就被状态闸挡住，不会白开一个事务").isEqualTo(1);

        // 决策行写入抛错必须原样穿透边界（生产实现据此回滚 CAS）
        RecordingUnitOfWork counting = new RecordingUnitOfWork();
        SecondhandListingReviewApplicationService broken = new SecondhandListingReviewApplicationService(
                listings, new InsertFails(), noopFeeSnapshots(), policy, time, counting, idempotency, notice -> {});
        SecondhandListing pending = publishUnderCurrentSwitch();
        IllegalStateException boom = (IllegalStateException) catchThrowable(() -> broken.review(admin,
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, pending.listingId(),
                        Decision.APPROVE, "决策行为何失败")));
        assertThat(boom).hasMessage("审核决策行落不下去");
        assertThat(counting.entered.get()).as("异常从边界内逃出：CAS 与决策行同属一个工作单元").isEqualTo(1);
    }

    // ------------------------------------------------------------------ 夹具

    /** 记录进入事务边界的次数，动作原样执行（与 kernel 的 Passthrough 同语义）。 */
    private static final class RecordingUnitOfWork implements com.feige.v2.kernel.tx.UnitOfWork {

        private final java.util.concurrent.atomic.AtomicInteger entered =
                new java.util.concurrent.atomic.AtomicInteger();

        @Override
        public <T> T inTransaction(java.util.function.Supplier<T> action) {
            entered.incrementAndGet();
            return action.get();
        }
    }

    /** 只留痕的端口只有一个写方法，失败替身因此不需要委托真假件。 */
    private static final class InsertFails
            implements com.feige.v2.commerce.port.SecondhandListingReviewRepository {

        @Override
        public void insert(ReviewRecord record) {
            throw new IllegalStateException("审核决策行落不下去");
        }
    }
    /** noop 快照端口替身：本用例只盯审核写入面，费用快照面不参与。 */
    private static com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository noopFeeSnapshots() {
        return new com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository() {
            @Override public boolean insert(com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot snapshot) {
                return true;
            }

            @Override public java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot> find(
                    long tenantId, com.feige.v2.kernel.id.PublicId orderId) {
                return java.util.Optional.empty();
            }

            @Override public boolean update(com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot snapshot) {
                return true;
            }

            @Override public com.feige.v2.kernel.pagination.CursorPage<
                    com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot> listForAdmin(
                    long tenantId, com.feige.v2.kernel.id.PublicId cursor, int limit) {
                return com.feige.v2.kernel.pagination.CursorPage.empty();
            }

            @Override public long sumPlatformRevenueMinor(long tenantId) {
                return 0L;
            }
        };
    }

}
