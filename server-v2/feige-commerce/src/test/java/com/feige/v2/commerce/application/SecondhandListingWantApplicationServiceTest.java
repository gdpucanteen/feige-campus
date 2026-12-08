package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandListing.State;
import com.feige.v2.commerce.fakes.CommerceFakes;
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
 * "想要"用例（V65 批次）：可见性复用商品详情的 403/404 口径、只有 ON_SALE 可想要、
 * 卖家本人 403、重复想要/重复取消幂等。事实由 {@code CommerceFakes.SecondhandListingWants}
 * 持有——与 jOOQ 适配器同语义（(tenant, listing, user) 唯一，取消删行，计数推导）。
 */
class SecondhandListingWantApplicationServiceTest {

    private static final long TENANT = 101L;
    private static final long OTHER_TENANT = 202L;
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
    private final CommerceFakes.SecondhandListingWants wants = new CommerceFakes.SecondhandListingWants();
    private final SecondhandPolicyApplicationService policy = new SecondhandPolicyApplicationService(listings,
            settings, entitlements, verifications, time);
    private final SecondhandListingApplicationService listingService = new SecondhandListingApplicationService(
            listings, orders, reservations, idempotency, identifiers, time, policy,
            com.feige.v2.kernel.observability.V2Metrics.noop(),
            com.feige.v2.kernel.tx.UnitOfWork.passthrough());
    private final java.util.concurrent.atomic.AtomicReference<SecondhandGlobalSettings.WantControls> controls =
            new java.util.concurrent.atomic.AtomicReference<>(SecondhandGlobalSettings.WantControls.defaults());
    private final SecondhandListingWantApplicationService service =
            new SecondhandListingWantApplicationService(listingService, wants, time, ignored -> controls.get(),
                    com.feige.v2.kernel.tx.UnitOfWork.passthrough());

    private final PublicId seller = PublicId.random();
    private final PublicId buyer = PublicId.random();
    private final PublicId stranger = PublicId.random();

    private SecondhandListing published;
    private int keySequence;

    @BeforeEach
    void setUp() {
        published = listingService.publish(tenantOf(seller), publishCommand(), IdempotencyKey.of("want-key-seed"));
    }

    @Test
    @DisplayName("想要：wanted=true 且计数随事实增长；两个用户各自想要计数为 2")
    void wantRecordsIntentAndCountsFacts() {
        var first = service.want(tenantOf(buyer), published.listingId());
        var second = service.want(tenantOf(stranger), published.listingId());

        assertThat(first.wanted()).isTrue();
        assertThat(first.wantCount()).isEqualTo(1L);
        assertThat(second.wantCount()).isEqualTo(2L);
        assertThat(wants.size()).as("每个 (listing, user) 只一条事实").isEqualTo(2);
    }

    @Test
    @DisplayName("重复想要幂等：不报错、不产生第二条事实，返回当前状态")
    void duplicateWantIsIdempotent() {
        service.want(tenantOf(buyer), published.listingId());

        var replay = service.want(tenantOf(buyer), published.listingId());

        assertThat(replay.wanted()).isTrue();
        assertThat(replay.wantCount()).isEqualTo(1L);
        assertThat(wants.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("学校动作拒绝想要时不写入关系")
    void actionDecisionDeniesWantBeforeWrite() {
        service.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                request.action().unverified, 4L));

        assertThat(catchThrowable(() -> service.want(tenantOf(buyer), published.listingId())))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(wants.size()).isZero();
    }

    @Test
    @DisplayName("WantControls：关闭即拒；unlimited 仍受冷却；日额度按 UTC 日且取消不返还")
    void operationalWantControlsAreEnforced() {
        controls.set(new SecondhandGlobalSettings.WantControls(false, true, null, 0));
        assertThat(CommerceFakes.codeOf(catchThrowable(() -> service.want(tenantOf(buyer), published.listingId()))))
                .isEqualTo(ErrorCode.CONFLICT);

        controls.set(new SecondhandGlobalSettings.WantControls(true, true, null, 60));
        var another = listingService.publish(tenantOf(seller), publishCommand(),
                IdempotencyKey.of("want-key-another"));
        service.want(tenantOf(buyer), published.listingId());
        assertThat(CommerceFakes.codeOf(catchThrowable(() -> service.want(tenantOf(buyer), another.listingId()))))
                .isEqualTo(ErrorCode.CONFLICT);
        time.advance(java.time.Duration.ofSeconds(60));
        assertThat(service.want(tenantOf(buyer), another.listingId()).wanted()).isTrue();

        controls.set(new SecondhandGlobalSettings.WantControls(true, false, 1, 0));
        var third = listingService.publish(tenantOf(seller), publishCommand(), IdempotencyKey.of("want-key-third"));
        assertThat(CommerceFakes.codeOf(catchThrowable(() -> service.want(tenantOf(buyer), third.listingId()))))
                .isEqualTo(ErrorCode.CONFLICT);
        service.unwant(tenantOf(buyer), published.listingId());
        assertThat(CommerceFakes.codeOf(catchThrowable(() -> service.want(tenantOf(buyer), published.listingId()))))
                .isEqualTo(ErrorCode.CONFLICT);
        time.advance(java.time.Duration.ofDays(1));
        assertThat(service.want(tenantOf(buyer), published.listingId()).wanted()).isTrue();
    }

    @Test
    @DisplayName("卖家想要自己的商品 403（没有交易意义，也不经'取消想要'反向确认卖家身份）")
    void sellerCannotWantOwnListing() {
        var thrown = catchThrowable(() -> service.want(tenantOf(seller), published.listingId()));

        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(wants.size()).isZero();
    }

    @Test
    @DisplayName("非 ON_SALE 商品想要 409：本人可见的已下架商品也被拒")
    void onlyOnSaleCanBeWanted() {
        listingService.remove(tenantOf(seller),
                new SecondhandListingApplicationService.RemoveListing(TENANT, published.listingId(), null));

        var thrown = catchThrowable(() -> service.want(tenantOf(seller), published.listingId()));

        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("跨校商品想要 404；同校他人读已下架商品 403（与详情同口径）")
    void visibilityGateMirrorsDetail() {
        SecondhandListing foreign = listing(OTHER_TENANT, State.ON_SALE, 1L);
        listings.put(foreign);
        var crossTenant = catchThrowable(() -> service.want(tenantOf(buyer), foreign.listingId()));
        assertThat(crossTenant).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) crossTenant).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        listingService.remove(tenantOf(seller),
                new SecondhandListingApplicationService.RemoveListing(TENANT, published.listingId(), null));
        var removedForStranger = catchThrowable(() -> service.want(tenantOf(stranger), published.listingId()));
        assertThat(removedForStranger).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) removedForStranger).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("取消想要：wanted=false 且计数回落；重复取消幂等；公开可见的终态（SOLD）商品也可取消")
    void unwantIsIdempotentAndAllowedAfterTerminalState() {
        service.want(tenantOf(buyer), published.listingId());
        // SOLD 仍公开可读（买家从历史订单点进商品是他自己的事实），想要者同样能收回意图；
        // REMOVED 只对卖家可见，想要者会被详情口径 403 挡住（visibilityGateMirrorsDetail 已覆盖）。
        listings.put(soldCopy(published));

        var removed = service.unwant(tenantOf(buyer), published.listingId());
        assertThat(removed.wanted()).isFalse();
        assertThat(removed.wantCount()).isZero();

        var replay = service.unwant(tenantOf(buyer), published.listingId());
        assertThat(replay.wanted()).isFalse();
        assertThat(replay.wantCount()).isZero();
    }

    @Test
    @DisplayName("状态查询：未想要 wanted=false；想要后 wanted=true，计数一致")
    void stateOfReflectsFacts() {
        var before = service.stateOf(tenantOf(buyer), published.listingId());
        assertThat(before.wanted()).isFalse();
        assertThat(before.wantCount()).isZero();

        service.want(tenantOf(buyer), published.listingId());
        var after = service.stateOf(tenantOf(buyer), published.listingId());
        assertThat(after.wanted()).isTrue();
        assertThat(after.wantCount()).isEqualTo(1L);
    }

    // ------------------------------------------------------------------ 夹具

    private PublishListing publishCommand() {
        return new PublishListing(TENANT, "九成新考研英语真题", "无笔记", ConditionLevel.LIKE_NEW, PRICE, null,
                List.of(), ContactPolicy.DM_ONLY, false, null, null, null);
    }

    private SecondhandListing listing(long tenantId, State state, long version) {
        Instant created = T0.plusSeconds(version);
        return new SecondhandListing(PublicId.random(), tenantId, seller, "已存在的商品标题", "描述正文",
                ConditionLevel.GOOD, PRICE, null, List.of(), ContactPolicy.DM_ONLY, false, state, 0L, created,
                created, version, null, null, null);
    }

    /** 同一商品 ID 的终态副本（内存 fake 覆盖行），模拟订单生命周期把商品推到 SOLD。 */
    private SecondhandListing soldCopy(SecondhandListing origin) {
        return new SecondhandListing(origin.listingId(), origin.tenantId(), origin.sellerId(), origin.title(),
                origin.description(), origin.conditionLevel(), origin.price(), origin.category(),
                origin.mediaIds(), origin.contactPolicy(), origin.anonymous(), State.SOLD, origin.viewCount(),
                origin.createdAt(), origin.updatedAt(), origin.version() + 1, origin.tradeLocation(),
                origin.originalPrice(), origin.tradeMode());
    }

    private ActiveTenant tenantOf(PublicId actor) {
        return new ActiveTenant(actor, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    }
}
