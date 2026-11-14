package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.SecondhandListingApplicationService.ListingPage;
import com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing;
import com.feige.v2.commerce.application.SecondhandListingApplicationService.UpdateListing;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandListing.State;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 卖家编辑在售商品（契约 {@code updateSecondhandListing}，V65 批次）的用例行为：
 * owner 先于状态、非在售 409、审核开关决定重审、改价即生效——四条判定都发生在
 * {@code updateFields} 的条件更新之前，CAS 语义本身由 {@code compareAndSet} 同一套谓词保证。
 */
class SecondhandListingUpdateTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-19T08:00:00Z");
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

    private SecondhandListing published;
    private int keySequence;

    @BeforeEach
    void setUp() {
        published = service.publish(sellerTenant(), publishCommand(), IdempotencyKey.of("update-key-seed"));
    }

    @Test
    @DisplayName("owner 改价生效：价格/标题替换、version+1、updatedAt 推进，关闭审核时保持 ON_SALE")
    void ownerUpdateAppliesPriceAndTitleAndKeepsOnSale() {
        Instant before = published.updatedAt();
        time.set(T0.plusSeconds(60));

        SecondhandListing updated = service.update(sellerTenant(), new UpdateListing(TENANT, published.listingId(),
                "降价急出的考研真题", null, null, 9_900L, null, null, null, null, null, null, null, null),
                IdempotencyKey.of("update-key-" + ++keySequence));

        assertThat(updated.price()).isEqualTo(Money.ofCnyMinor(9_900L));
        assertThat(updated.title()).isEqualTo("降价急出的考研真题");
        // null = 不改：描述/成色/类目/图片原样保留
        assertThat(updated.description()).isEqualTo(published.description());
        assertThat(updated.conditionLevel()).isEqualTo(published.conditionLevel());
        assertThat(updated.version()).isEqualTo(published.version() + 1);
        assertThat(updated.state()).isEqualTo(State.ON_SALE);
        assertThat(updated.updatedAt()).isAfter(before);
        assertThat(listings.findById(published.listingId()).orElseThrow().price().minor()).isEqualTo(9_900L);
    }

    @Test
    @DisplayName("非 owner 编辑 403（不开放管理员通道），商品保持原样")
    void nonOwnerIsDenied() {
        var thrown = catchThrowable(() -> service.update(tenantOf(stranger),
                new UpdateListing(TENANT, published.listingId(), "被冒改的标题", null, null, 1L, null, null,
                        null, null, null, null, null, null),
                IdempotencyKey.of("update-key-stranger")));

        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(listings.findById(published.listingId()).orElseThrow().title())
                .isEqualTo(published.title());
    }

    @Test
    @DisplayName("非 ON_SALE 商品编辑 409：已下架/审核中都没有'此刻在卖'可改")
    void onlyOnSaleCanBeEdited() {
        SecondhandListing removed = service.remove(sellerTenant(),
                new SecondhandListingApplicationService.RemoveListing(TENANT, published.listingId(), null));

        var thrown = catchThrowable(() -> service.update(sellerTenant(), new UpdateListing(TENANT,
                removed.listingId(), null, null, null, 1_000L, null, null, null, null, null, null, null, null),
                IdempotencyKey.of("update-key-removed")));

        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("LOCKED 商品编辑 409：订单锁定的商品没有\"此刻在卖\"可改，改文案不得把它解锁回在售")
    void lockedListingCannotBeEdited() {
        SecondhandListing locked = withState(published, State.LOCKED);
        listings.put(locked);

        assertDenied(() -> service.update(sellerTenant(), new UpdateListing(TENANT, locked.listingId(),
                null, "改了描述想重新上架", null, null, null, null, null, null, null, null, null, null),
                IdempotencyKey.of("update-key-locked")), ErrorCode.CONFLICT);

        SecondhandListing stillLocked = listings.findById(locked.listingId()).orElseThrow();
        assertThat(stillLocked.state()).as("编辑不得把 LOCKED 解锁回 ON_SALE（否则同一商品可二次成交）")
                .isEqualTo(State.LOCKED);
        assertThat(stillLocked.description()).isEqualTo(locked.description());
    }

    @Test
    @DisplayName("REVIEWING 商品编辑 409：审核开关事后关闭也不等于卖家可以自己把商品放上架")
    void reviewingListingCannotBeEditedEvenWhenReviewTurnedOff() {
        settings.put(1, settingsWithReview(true));
        SecondhandListing reviewing = service.publish(sellerTenant(), publishCommand(),
                IdempotencyKey.of("update-key-seed-reviewing"));
        assertThat(reviewing.state()).isEqualTo(State.REVIEWING);

        // 管理员尚未决策，租户这刻把审核开关关了：nextState 会算成 ON_SALE，
        // 但"待审核商品被卖家自己编辑即上架"绕过的正是那道还没做的决策。
        settings.put(1, settingsWithReview(false));
        assertDenied(() -> service.update(sellerTenant(), new UpdateListing(TENANT, reviewing.listingId(),
                null, "改了描述", null, null, null, null, null, null, null, null, null, null),
                IdempotencyKey.of("update-key-reviewing")), ErrorCode.CONFLICT);

        assertThat(listings.findById(reviewing.listingId()).orElseThrow().state())
                .as("编辑被拒后商品必须仍留在审核队列里").isEqualTo(State.REVIEWING);
    }

    @Test
    @DisplayName("租户开启审核：编辑后的商品回 REVIEWING 重新过审（列表暂不可见）")
    void reviewEnabledSendsEditedListingBackToReviewing() {
        settings.put(1, new SecondhandGlobalSettings(
                new SecondhandGlobalSettings.Quota(10, false, true),
                new SecondhandGlobalSettings.Membership(List.of()),
                new SecondhandGlobalSettings.GraduationSeason(false, null, null, 20, false, "毕业季清仓", "公告"),
                new SecondhandGlobalSettings.ImRetention(90, true),
                new SecondhandGlobalSettings.Moderation(true),
                new SecondhandGlobalSettings.ExpiryHandling(
                        SecondhandGlobalSettings.ExpiryHandling.Strategy.KEEP_ALL, 0),
                new SecondhandGlobalSettings.NotificationTemplates(List.of())));

        SecondhandListing edited = service.update(sellerTenant(), new UpdateListing(TENANT, published.listingId(),
                null, "改了描述需要重审", null, null, null, null, null, null, null, null, null, null),
                IdempotencyKey.of("update-key-review"));

        assertThat(edited.state()).isEqualTo(State.REVIEWING);
        assertThat(edited.description()).isEqualTo("改了描述需要重审");
        // 重审中的商品不再出现在校内浏览：编辑重审通道不破坏"ON_SALE 才可浏览"的口径
        assertThat(service.browse(sellerTenant(), noFilter(), new ListingPage(null, 20)).items()).isEmpty();
    }

    @Test
    @DisplayName("降价才通知想要者：涨价/同价不触发；通知失败不回滚编辑")
    void priceDropNotifierFiresOnlyOnDecrease() {
        java.util.List<String> calls = new java.util.ArrayList<>();
        service.setPriceDropNotifier((listing, oldPrice, newPrice) -> {
            calls.add(oldPrice.minor() + "->" + newPrice.minor());
        });

        // 降价 19900 -> 9900：触发
        service.update(sellerTenant(), new UpdateListing(TENANT, published.listingId(),
                null, null, null, 9_900L, null, null, null, null, null, null, null, null),
                IdempotencyKey.of("update-key-drop"));
        assertThat(calls).containsExactly("19900->9900");

        // 涨价 9900 -> 12000：不触发
        service.update(sellerTenant(), new UpdateListing(TENANT, published.listingId(),
                null, null, null, 12_000L, null, null, null, null, null, null, null, null),
                IdempotencyKey.of("update-key-up"));
        assertThat(calls).containsExactly("19900->9900");

        // 通知器抛错：编辑仍落库（尽力而为旁路不回滚）
        service.setPriceDropNotifier((listing, oldPrice, newPrice) -> { throw new RuntimeException("fanout boom"); });
        SecondhandListing stillSaved = service.update(sellerTenant(), new UpdateListing(TENANT,
                published.listingId(), null, null, null, 8_000L, null, null, null, null, null, null, null, null),
                IdempotencyKey.of("update-key-drop2"));
        assertThat(stillSaved.price().minor()).isEqualTo(8_000L);
    }

    @Test
    @DisplayName("卖家下架 LOCKED 商品必须 409（2026-11-07 联动缺口）：买家付款窗口内下架会让订单 markSnap CAS 断链")
    void sellerCannotRemoveLockedListing() {
        SecondhandListing locked = withState(published, State.LOCKED);
        listings.put(locked);

        assertDenied(() -> service.remove(sellerTenant(),
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.RemoveListing(TENANT, locked.listingId(), null)), ErrorCode.CONFLICT);

        SecondhandListing stillLocked = listings.findById(locked.listingId()).orElseThrow();
        assertThat(stillLocked.state()).isEqualTo(State.LOCKED);
    }

    @Test
    @DisplayName("全字段 null 的编辑 400；缺幂等键 400；负价格与非 CNY 在聚合构造期被拒")
    void commandGuardsAreUpFront() {
        assertDenied(() -> service.update(sellerTenant(), new UpdateListing(TENANT, published.listingId(),
                null, null, null, null, null, null, null, null, null, null, null, null), IdempotencyKey.of("update-key-empty")),
                ErrorCode.VALIDATION_FAILED);
        assertDenied(() -> service.update(sellerTenant(), new UpdateListing(TENANT, published.listingId(),
                "带价格的标题", null, null, 1_000L, null, null, null, null, null, null, null, null), null),
                ErrorCode.VALIDATION_FAILED);
        assertDenied(() -> service.update(sellerTenant(), new UpdateListing(TENANT, published.listingId(),
                null, null, null, -1L, null, null, null, null, null, null, null, null), IdempotencyKey.of("update-key-negative")),
                ErrorCode.VALIDATION_FAILED);
        assertDenied(() -> service.update(sellerTenant(), new UpdateListing(TENANT, published.listingId(),
                null, null, null, 1_000L, "USD", null, null, null, null, null, null, null), IdempotencyKey.of("update-key-usd")),
                ErrorCode.VALIDATION_FAILED);
    }

    // ------------------------------------------------------------------ 夹具

    /** 同一条商品的另一状态副本（ID/版本/时间全部保持，只换 state）：用于种 LOCKED 这类由订单产生的形态。 */
    private static SecondhandListing withState(SecondhandListing source, State state) {
        return new SecondhandListing(source.listingId(), source.tenantId(), source.sellerId(), source.title(),
                source.description(), source.conditionLevel(), source.price(), source.category(),
                source.mediaIds(), source.contactPolicy(), source.anonymous(), state, source.viewCount(),
                source.createdAt(), source.updatedAt(), source.version(), source.tradeLocation(),
                source.originalPrice(), source.tradeMode());
    }

    private static SecondhandGlobalSettings settingsWithReview(boolean reviewEnabled) {
        return new SecondhandGlobalSettings(
                new SecondhandGlobalSettings.Quota(10, false, true),
                new SecondhandGlobalSettings.Membership(List.of()),
                new SecondhandGlobalSettings.GraduationSeason(false, null, null, 20, false, "毕业季清仓", "公告"),
                new SecondhandGlobalSettings.ImRetention(90, true),
                new SecondhandGlobalSettings.Moderation(reviewEnabled),
                new SecondhandGlobalSettings.ExpiryHandling(
                        SecondhandGlobalSettings.ExpiryHandling.Strategy.KEEP_ALL, 0),
                new SecondhandGlobalSettings.NotificationTemplates(List.of()));
    }

    private PublishListing publishCommand() {
        return new PublishListing(TENANT, "九成新考研英语真题", "无笔记", ConditionLevel.LIKE_NEW, PRICE, null,
                List.of(), ContactPolicy.DM_ONLY, false, null, null, null);
    }

    private static SecondhandListingRepository.ListingFilter noFilter() {
        return new SecondhandListingRepository.ListingFilter(null, null, null, null, null, null);
    }

    private ActiveTenant sellerTenant() {
        return tenantOf(seller);
    }

    private ActiveTenant tenantOf(PublicId actor) {
        return new ActiveTenant(actor, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage()).isEqualTo(expected);
    }
}
