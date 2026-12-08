package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService.ListingPage;
import com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing;
import com.feige.v2.commerce.application.SecondhandListingApplicationService.RemoveListing;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandListing.State;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 二手商品发布/浏览/下架的行为（V18 补列之后才可能存在的用例）。
 *
 * <p>这里守的三件事都是"没有列就没有真源"那一类：卖家身份只能来自签名态、跨校只能表现为 404、
 * 状态迁移只能由条件更新裁决。上一次会话因为"根本不可能有适配器"把这条链路整个删掉了，
 * 所以本测试与 {@code JooqSecondhandListingRepository} 是同一件事的两半——留其一就是孤儿代码。
 */
class SecondhandListingLifecycleTest {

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
    private final SecondhandPolicyApplicationService policy = new SecondhandPolicyApplicationService(listings,
            settings, entitlements, verifications, time);
    private final SecondhandListingApplicationService service = new SecondhandListingApplicationService(listings,
            orders, reservations, idempotency, identifiers, time, policy,
            com.feige.v2.kernel.observability.V2Metrics.noop(),
            com.feige.v2.kernel.tx.UnitOfWork.passthrough());

    private final PublicId seller = PublicId.random();
    private final PublicId stranger = PublicId.random();
    private final PublicId admin = PublicId.random();

    private int keySequence;

    @Test
    void enabledCategoryDisclosureCannotBeBypassedByAnOlderPublishRequest() {
        enableBookDisclosure();
        var command = new PublishListing(TENANT, "旧教材", "教材正文", ConditionLevel.GOOD, PRICE,
                "BOOKS", List.of(), ContactPolicy.DM_ONLY, false, null, null, null);

        assertThatThrownBy(() -> service.publish(sellerTenant(), command, IdempotencyKey.of("book-missing-disclosure")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(listings.all()).isEmpty();
    }

    @Test
    void validDisclosureIsFrozenAndIncludedInPublishFingerprint() {
        enableBookDisclosure();
        var key = IdempotencyKey.of("publish-disclosed-book");
        var submission = new SecondhandListingApplicationService.DisclosureSubmission(1,
                List.of(new SecondhandListing.DisclosureAnswer("EDITION", "第 3 版", List.of())));
        var command = new PublishListing(TENANT, "旧教材", "教材正文", ConditionLevel.GOOD, PRICE,
                "BOOKS", List.of(), ContactPolicy.DM_ONLY, false, null, null, null, null, 1, submission);
        var listing = service.publish(sellerTenant(), command, key);

        assertThat(service.detail(sellerTenant(), listing.listingId()).categoryDisclosure().answers())
                .containsExactly(new SecondhandListing.DisclosureAnswer("EDITION", "第 3 版", List.of(), "版次", "第 3 版"));
        assertThat(service.publish(sellerTenant(), command, key).listingId()).isEqualTo(listing.listingId());
        var change = new SecondhandListingApplicationService.DisclosureSubmission(1,
                List.of(new SecondhandListing.DisclosureAnswer("EDITION", "第 4 版", List.of())));
        var different = new PublishListing(TENANT, "旧教材", "教材正文", ConditionLevel.GOOD, PRICE,
                "BOOKS", List.of(), ContactPolicy.DM_ONLY, false, null, null, null, null, 1, change);
        assertThatThrownBy(() -> service.publish(sellerTenant(), different, key)).isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED);
    }

    private void enableBookDisclosure() {
        var defaults = SecondhandGlobalSettings.defaults();
        var field = new SecondhandGlobalSettings.DisclosureField("EDITION", "版次",
                SecondhandGlobalSettings.DisclosureFieldType.TEXT, true, null, 32, List.of(), false);
        var template = new SecondhandGlobalSettings.CategoryDisclosureTemplate("BOOKS", true, 1, List.of(field));
        settings.put(1, new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), defaults.feePolicy(),
                defaults.operational(), new SecondhandGlobalSettings.CategoryDisclosureTemplates(List.of(template))));
    }

    @Test
    @DisplayName("发布可配置库存量且同一幂等键不能用不同库存重放")
    void publishesMultiUnitStockAndIncludesItInRequestFingerprint() {
        PublishListing multi = new PublishListing(TENANT, "多库存笔记本", "同款有三件", ConditionLevel.GOOD,
                PRICE, null, List.of(), ContactPolicy.DM_ONLY, false, null, null, null, null, 3);
        var published = service.publish(sellerTenant(), multi, IdempotencyKey.of("publish-three-units"));

        assertThat(reservations.availableStock(published.listingId(), TENANT)).isEqualTo(3);
        assertThatThrownBy(() -> service.publish(sellerTenant(), new PublishListing(TENANT, "多库存笔记本",
                "同款有三件", ConditionLevel.GOOD, PRICE, null, List.of(), ContactPolicy.DM_ONLY,
                false, null, null, null, null, 4), IdempotencyKey.of("publish-three-units")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED);
    }

    @Test
    @DisplayName("新发布的二手商品不能匿名，拒绝前不占幂等键或写商品")
    void anonymousListingPublishIsRejected() {
        PublishListing anonymous = new PublishListing(TENANT, "匿名商品", "描述正文", ConditionLevel.GOOD,
                PRICE, null, List.of(), ContactPolicy.DM_ONLY, true, null, null, null);

        var thrown = catchThrowable(() -> service.publish(sellerTenant(), anonymous,
                IdempotencyKey.of("anonymous-publish")));

        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(listings.all()).isEmpty();
        assertThat(idempotency.lookup(IdempotencyKey.of("anonymous-publish")
                .scopedTo(seller, "secondhand.listing-publish"))).isEmpty();
    }

    @Test
    @DisplayName("历史匿名商品不进入公开浏览，详情只对原卖家和管理员可见")
    void legacyAnonymousListingIsNotPublic() {
        var legacy = new SecondhandListing(PublicId.random(), TENANT, seller, "旧匿名商品", "旧描述",
                ConditionLevel.GOOD, PRICE, null, List.of(), ContactPolicy.DM_ONLY, true,
                State.ON_SALE, 0L, T0, T0, 1L, null, null, null);
        listings.put(legacy);

        var strangerActor = tenantOf(stranger, TENANT);
        var adminActor = tenantOf(admin, TENANT, ActorRole.SCHOOL_ADMIN);
        assertThat(service.browse(strangerActor, noFilter(), new ListingPage(null, 10)).items())
                .extracting(SecondhandListing::listingId).doesNotContain(legacy.listingId());
        assertThat(catchThrowable(() -> service.detail(strangerActor, legacy.listingId())))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(service.detail(sellerTenant(), legacy.listingId()).listingId()).isEqualTo(legacy.listingId());
        assertThat(service.detail(adminActor, legacy.listingId()).listingId()).isEqualTo(legacy.listingId());
    }

    @Test
    @DisplayName("有未清偿售后欠款时不许再发布新商品（V177 欠款闸门）")
    void outstandingSellerDebtBlocksPublishing() {
        var debts = new com.feige.v2.commerce.fakes.SellerDebtFakes.Debts();
        var sellerDebts = new com.feige.v2.commerce.application.SecondhandSellerDebtService(debts);
        service.setSellerDebts(sellerDebts);
        PublicId owedOrder = PublicId.random();
        PublicId sellerWallet = PublicId.random();
        sellerDebts.recordShortfall(TENANT, owedOrder, seller, sellerWallet,
                com.feige.v2.kernel.money.Money.ofCnyMinor(3_000L), PublicId.random(), "t", time.now());

        var thrown = catchThrowable(() -> service.publish(sellerTenant(), command("欠款未清还想再卖"),
                IdempotencyKey.of("publish-with-debt")));
        assertThat(thrown).isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);

        // 被拒的这次连幂等键都没占：结清后同一键可直接重试成功。
        sellerDebts.settleOnRefundSuccess(TENANT, owedOrder,
                com.feige.v2.kernel.money.Money.ofCnyMinor(3_000L), time.now());
        SecondhandListing published = service.publish(sellerTenant(), command("结清后再卖"),
                IdempotencyKey.of("publish-with-debt"));
        assertThat(published.state()).isEqualTo(SecondhandListing.State.ON_SALE);
    }

    @Test
    @DisplayName("发布即 ON_SALE/v1，卖家取自签名态而不是命令")
    void publishTakesSellerFromSignedContext() {
        SecondhandListing published = publish(sellerTenant(), "全新考研英语真题", PRICE);

        assertThat(published.state()).isEqualTo(State.ON_SALE);
        assertThat(published.version()).isEqualTo(1L);
        assertThat(published.sellerId()).isEqualTo(seller);
        assertThat(published.viewCount()).isZero();
        assertThat(published.conditionLevel()).isEqualTo(ConditionLevel.NEW);
        assertThat(published.contactPolicy()).isEqualTo(ContactPolicy.DM_ONLY);
    }

    @Test
    @DisplayName("无图片发布不依赖媒体服务；有图片时仍由媒体服务校验")
    void emptyMediaListDoesNotRequireMediaCapability() {
        service.setMediaPort((tenantId, actorId, mediaIds) -> {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("媒体访问未配置");
        });

        SecondhandListing published = service.publish(sellerTenant(), command("无图片商品"),
                IdempotencyKey.of("publish-without-media-capability"));

        assertThat(published.mediaIds()).isEmpty();
        var withMedia = new PublishListing(TENANT, "带图商品", "描述正文", ConditionLevel.GOOD, PRICE,
                null, List.of(PublicId.random()), ContactPolicy.DM_ONLY, false, null, null, null);
        assertThat(catchThrowable(() -> service.publish(sellerTenant(), withMedia,
                IdempotencyKey.of("publish-with-media-capability"))))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
    }

    @Test
    @DisplayName("V169 商品重量是商品事实：发布带的重量原样进聚合；0=没填；负数/超 1 吨直接拒")
    void weightIsAProductFact() {
        PublishListing heavy = new PublishListing(TENANT, "十斤教材一套", "描述正文", ConditionLevel.GOOD, PRICE,
                null, List.of(), ContactPolicy.DM_ONLY, false, null, null, null, 5000);
        SecondhandListing published = service.publish(sellerTenant(), heavy,
                IdempotencyKey.of("publish-key-weight-1"));
        org.assertj.core.api.Assertions.assertThat(published.weightGrams()).isEqualTo(5000);

        // 没填 = 0（不是 null）：买家侧据此知道"这件商品没有可展示的预估运费"
        org.assertj.core.api.Assertions.assertThat(service.publish(sellerTenant(), command("没填重量"),
                IdempotencyKey.of("publish-key-weight-2")).weightGrams()).isZero();

        // 负数与超上限在构造期就拒：负重量能算出负价，超上限的档位根本不存在
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new SecondhandListing(PublicId.random(), TENANT,
                seller, "负数重量", "描述", ConditionLevel.GOOD, PRICE, null, List.of(), ContactPolicy.DM_ONLY,
                false, State.ON_SALE, 0L, T0, T0, 1L, null, null, null, -1))
                .hasMessageContaining("商品重量");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new SecondhandListing(PublicId.random(), TENANT,
                seller, "超上限重量", "描述", ConditionLevel.GOOD, PRICE, null, List.of(), ContactPolicy.DM_ONLY,
                false, State.ON_SALE, 0L, T0, T0, 1L, null, null, null, SecondhandListing.MAX_WEIGHT_GRAMS + 1))
                .hasMessageContaining("商品重量");
    }

    @Test
    @DisplayName("同一幂等键重放返回首次那条商品，不再产生第二条在架记录")
    void publishReplayReturnsFirstListingOnly() {
        IdempotencyKey key = IdempotencyKey.of("publish-key-replay");
        SecondhandListing first = service.publish(sellerTenant(), command("折叠自行车 九成新"), key);
        SecondhandListing replay = service.publish(sellerTenant(), command("折叠自行车 九成新"), key);

        assertThat(replay.listingId()).isEqualTo(first.listingId());
        assertThat(listings.all()).hasSize(1);
    }

    @Test
    @DisplayName("发布落库存行初值（单件=1）；重放自愈只补缺行，不改写并发扣减后的余量")
    void publishSeedsSingleUnitStockRowIdempotently() {
        SecondhandListing published = publish(sellerTenant(), "库存行由发布落初值", PRICE);

        assertThat(reservations.available(published.listingId()))
                .as("发布后立即可被预占，而不是 QUOTA_EXCEEDED")
                .isEqualTo(1);

        // 重放 + 再发布各自补种：幂等语义保证余量不被叠加回 2。
        service.publish(sellerTenant(), command("折叠自行车 九成新"), IdempotencyKey.of("publish-key-replay"));
        service.publish(sellerTenant(), command("折叠自行车 九成新"), IdempotencyKey.of("publish-key-replay"));
        assertThat(reservations.available(published.listingId()))
                .as("重放发布不得把库存行加回去")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("发布落了库存行的商品可直接预占并转 RESERVED（发布→下单闭环）")
    void publishedListingCanBeReservedWithoutManualSeed() {
        CommerceFakes.Reservations isolated = new CommerceFakes.Reservations();
        SecondhandListingApplicationService fresh = new SecondhandListingApplicationService(listings, orders,
                isolated, idempotency, identifiers, time, policy, com.feige.v2.kernel.observability.V2Metrics.noop(),
                com.feige.v2.kernel.tx.UnitOfWork.passthrough());
        SecondhandListing published = fresh.publish(sellerTenant(), command("无需手工种库存行的商品"),
                IdempotencyKey.of("publish-key-no-seed"));

        assertThat(isolated.hold(new ReservationRepository.Ticket(published.listingId(), PublicId.random(),
                TENANT, 1, "hold-after-publish"))).as("缺行=售罄的断链已闭合").isPresent();
    }

    @Test
    @DisplayName("并发收口：落库后复核超限 => CAS 自下架+放弃占有+QUOTA_EXCEEDED(不超额占架)")
    void concurrentOverQuotaCompensates() {
        // 额度 2;预置 1 件在线。前置检查放行(1<2),模拟竞态:落库后另一并发发布已把计数推到 3>2
        settings.put(1, new SecondhandGlobalSettings(
                new SecondhandGlobalSettings.Quota(2, false, true),
                new SecondhandGlobalSettings.Membership(List.of()),
                new SecondhandGlobalSettings.GraduationSeason(false, null, null, 20, false, "毕业季清仓", "公告"),
                new SecondhandGlobalSettings.ImRetention(90, true),
                new SecondhandGlobalSettings.Moderation(false),
                new SecondhandGlobalSettings.ExpiryHandling(
                        SecondhandGlobalSettings.ExpiryHandling.Strategy.KEEP_ALL, 0),
                new SecondhandGlobalSettings.NotificationTemplates(List.of())));
        var seededA = listing(TENANT, State.ON_SALE, 1L);
        var seededB = listing(TENANT, State.ON_SALE, 2L);
        listings.insert(seededA);
        listings.insert(seededB);
        listings.insert(listing(TENANT, State.REMOVED, 1L)); // 不计入在线

        var mockPolicy = org.mockito.Mockito.mock(SecondhandPolicyApplicationService.class, invocation ->
                "exceedsOnlineQuota".equals(invocation.getMethod().getName())
                        ? true
                        : org.mockito.Mockito.RETURNS_DEFAULTS.answer(invocation));
        org.mockito.Mockito.when(mockPolicy.settings(TENANT)).thenReturn(
                new SecondhandGlobalSettings(
                        new SecondhandGlobalSettings.Quota(2, false, true),
                        new SecondhandGlobalSettings.Membership(List.of()),
                        new SecondhandGlobalSettings.GraduationSeason(false, null, null, 20, false, "毕业季清仓", "公告"),
                        new SecondhandGlobalSettings.ImRetention(90, true),
                        new SecondhandGlobalSettings.Moderation(false),
                        new SecondhandGlobalSettings.ExpiryHandling(
                                SecondhandGlobalSettings.ExpiryHandling.Strategy.KEEP_ALL, 0),
                        new SecondhandGlobalSettings.NotificationTemplates(List.of())));
        // 前置检查放行(1<2);竞态注入:落库后复核时计数已被并发发布推到 3>2
        var withinDecision = new com.feige.v2.commerce.domain.policy.PublishDecision.Result(
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, 1, 2, 0, 2, false, false,
                null, true, "OK");
        org.mockito.Mockito.when(mockPolicy.assertCanPublish(any())).thenReturn(withinDecision);
        var racing = new SecondhandListingApplicationService(listings, orders, reservations, idempotency,
                identifiers, time, mockPolicy, com.feige.v2.kernel.observability.V2Metrics.noop(),
                com.feige.v2.kernel.tx.UnitOfWork.passthrough());

        var thrown = catchThrowable(() -> racing.publish(sellerTenant(),
                new PublishListing(TENANT, "竞态第 2 件", "描述正文", ConditionLevel.GOOD, PRICE, null,
                        List.of(), ContactPolicy.DM_ONLY, false, null, null, null),
                IdempotencyKey.of("publish-race-compensate")));

        assertThat(thrown).isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED);
        // 补偿生效:自己的新行 CAS 自下架,在线回到额度内;幂等占有已放弃(同键可安全重试)
        assertThat(listings.countOnlineBySeller(TENANT, seller)).isEqualTo(2);
        assertThat(listings.all().stream()
                .filter(l -> l.state() == State.REMOVED)).hasSize(2);
        assertThat(idempotency.size()).as("放弃的占有不留悬挂行").isZero();
    }

    @Test
    @DisplayName("DATETIME(6) 语义：纳秒尾数在构造期归零，写库与读回是同一个值")
    void publishTruncatesToMicros() {
        time.set(Instant.parse("2026-09-19T08:00:00.123456789Z"));

        SecondhandListing published = publish(sellerTenant(), "带纳秒尾数的商品", PRICE);

        assertThat(published.createdAt()).isEqualTo(Instant.parse("2026-09-19T08:00:00.123456Z"));
        assertThat(published.updatedAt()).isEqualTo(published.createdAt());
    }

    @Test

    @DisplayName("浏览只出本校 ON_SALE；我发布的含终态；他校商品即使存在也只表现为 404")
    void browseIsTenantScopedAndOnSaleOnly() {
        SecondhandListing mine = publish(sellerTenant(), "校内可见的商品", PRICE);
        SecondhandListing foreign = listing(OTHER_TENANT, State.ON_SALE, 1L);
        SecondhandListing removed = listing(TENANT, State.REMOVED, 2L);
        listings.put(foreign);
        listings.put(removed);

        CursorPage<SecondhandListing> browsable = service.browse(sellerTenant(), noFilter(),
                new ListingPage(null, 20));
        assertThat(browsable.items()).extracting(SecondhandListing::listingId).containsExactly(mine.listingId());

        CursorPage<SecondhandListing> own = service.myListings(sellerTenant(), new ListingPage(null, 20));
        assertThat(own.items()).extracting(SecondhandListing::listingId).containsExactlyInAnyOrder(
                mine.listingId(), removed.listingId());

        assertDenied(() -> service.detail(sellerTenant(), foreign.listingId()), ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("已下架商品：本人可读，同校他人 403（不是 404，也不允许静默可读）")
    void removedListingIsVisibleToOwnerOnly() {
        SecondhandListing removed = listing(TENANT, State.REMOVED, 2L);
        listings.put(removed);

        assertThat(service.detail(sellerTenant(), removed.listingId()).state()).isEqualTo(State.REMOVED);
        assertDenied(() -> service.detail(tenantOf(stranger, TENANT), removed.listingId()), ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("卖家下架走状态 + 版本 CAS；两个并发下架只有一个成功")
    void removeIsConditionalUnderConcurrency() throws Exception {
        SecondhandListing published = publish(sellerTenant(), "只允许下架一次的商品", PRICE);
        AtomicInteger conflicts = new AtomicInteger();
        AtomicInteger succeeded = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int ignored = 0; ignored < 2; ignored++) {
                pool.execute(() -> {
                    ready.countDown();
                    await(start);
                    try {
                        service.remove(sellerTenant(), new RemoveListing(TENANT, published.listingId(), null));
                        succeeded.incrementAndGet();
                    } catch (V2Exception failure) {
                        // 落败方两种合法表现：CAS 版本冲突（输在 compareAndSet），或状态守卫拒绝
                        // （加载时还是 ON_SALE、写入前已被对手置 REMOVED——DOMAIN 层拒绝重复下架）
                        if (failure.errorCode() == ErrorCode.OPTIMISTIC_LOCK_CONFLICT
                                || failure.errorCode() == ErrorCode.TRADE_STATE_TRANSITION_DENIED) {
                            conflicts.incrementAndGet();
                        }
                    }
                });
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
        } finally {
            pool.shutdown();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(succeeded.get()).as("两个并发下架只能有一个写进去").isEqualTo(1);
        assertThat(conflicts.get()).as("另一个必须收到乐观锁冲突").isEqualTo(1);
        assertThat(listings.findById(published.listingId()).orElseThrow().state()).isEqualTo(State.REMOVED);
    }

    @Test
    @DisplayName("他人无权下架；管理员无审批引用被拒；带审批引用可下架")
    void administrativeRemovalRequiresApproval() {
        SecondhandListing published = publish(sellerTenant(), "被举报的商品", PRICE);

        assertDenied(() -> service.remove(tenantOf(stranger, TENANT),
                new RemoveListing(TENANT, published.listingId(), null)), ErrorCode.ACCESS_DENIED);
        assertDenied(() -> service.remove(tenantOf(admin, TENANT, ActorRole.SCHOOL_ADMIN),
                new RemoveListing(TENANT, published.listingId(), "   ")), ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL);

        SecondhandListing removed = service.remove(tenantOf(admin, TENANT, ActorRole.SCHOOL_ADMIN),
                new RemoveListing(TENANT, published.listingId(), "举报工单-2026-09-19"));
        assertThat(removed.state()).isEqualTo(State.REMOVED);
        assertThat(removed.version()).isEqualTo(published.version() + 1);
    }

    @Test
    @DisplayName("发布必须带幂等键；页大小越界直接 400 而不是静默钳制")
    void commandGuardsAreUpFront() {
        assertDenied(() -> service.publish(sellerTenant(), command("无幂等键的商品"), null),
                ErrorCode.VALIDATION_FAILED);
        assertDenied(() -> service.browse(sellerTenant(), noFilter(), new ListingPage(null, 0)),
                ErrorCode.VALIDATION_FAILED);
        assertDenied(() -> service.myListings(sellerTenant(), new ListingPage(null, 101)),
                ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("非 CNY 定价在聚合构造期即拒（商品价是下单比对的唯一可信来源）")
    void onlyCnyPricingIsAccepted() {
        PublishListing usd = new PublishListing(TENANT, "美元定价的商品", "描述正文", ConditionLevel.GOOD,
                Money.ofMinor(1_000L, "USD"), null, List.of(), ContactPolicy.DM_ONLY, false, null, null, null);

        assertDenied(() -> service.publish(sellerTenant(), usd, IdempotencyKey.of("publish-key-usd")),
                ErrorCode.VALIDATION_FAILED);
        assertThat(listings.all()).isEmpty();
    }

    @Test
    @DisplayName("零元价格是免费赠送，允许越过普通最低价；赠送不可配置快递或商品重量")
    void freeGiftIsAllowedOutsidePaidPriceFloorButMustBeCampusHandoff() {
        PublishListing gift = new PublishListing(TENANT, "免费赠送教材", "校内自取", ConditionLevel.GOOD,
                Money.ofMinor(0, Money.CNY), null, List.of(), ContactPolicy.DM_ONLY, false,
                "图书馆门口", null, SecondhandListing.TradeMode.F2F, 0);

        SecondhandListing published = service.publish(sellerTenant(), gift, IdempotencyKey.of("publish-free-gift"));

        assertThat(published.price().minor()).isZero();
        assertThat(published.tradeMode()).isEqualTo(SecondhandListing.TradeMode.F2F);
        assertDenied(() -> service.publish(sellerTenant(), new PublishListing(TENANT, "邮寄赠送教材", "包邮",
                ConditionLevel.GOOD, Money.ofMinor(0, Money.CNY), null, List.of(), ContactPolicy.DM_ONLY,
                false, null, null, SecondhandListing.TradeMode.EXPRESS, 0),
                IdempotencyKey.of("publish-shipped-gift")), ErrorCode.VALIDATION_FAILED);
        assertThat(listings.all()).hasSize(1);
    }

    @Test
    void disabledGiftCategoryBlocksNewGiftsButAllowsPaidListings() {
        var defaults = SecondhandGlobalSettings.defaults();
        var ops = defaults.operational();
        settings.put(1, new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), defaults.feePolicy(),
                new SecondhandGlobalSettings.OperationalSettings(ops.creditRewards(), ops.wantControls(),
                        ops.reviewSla(), ops.publishBounds(), ops.sellerCountPolicy(), ops.saleReminder(),
                        new SecondhandGlobalSettings.FreeGiftPolicy(true, List.of("BOOKS")))));
        var gift = new PublishListing(TENANT, "免费赠送教材", "校内自取", ConditionLevel.GOOD,
                Money.ZERO_CNY, "BOOKS", List.of(), ContactPolicy.DM_ONLY, false,
                "图书馆门口", null, SecondhandListing.TradeMode.F2F);
        assertDenied(() -> service.publish(sellerTenant(), gift, IdempotencyKey.of("disabled-book-gift")),
                ErrorCode.ACCESS_DENIED);
        var paid = new PublishListing(TENANT, "出售教材", "校内自取", ConditionLevel.GOOD,
                PRICE, "BOOKS", List.of(), ContactPolicy.DM_ONLY, false,
                "图书馆门口", null, SecondhandListing.TradeMode.F2F);
        assertThat(service.publish(sellerTenant(), paid, IdempotencyKey.of("paid-book-listing")).price())
                .isEqualTo(PRICE);
    }

    // ------------------------------------------------------------------ 夹具

    private SecondhandListing publish(ActiveTenant actor, String title, Money price) {
        return service.publish(actor, new PublishListing(actor.tenantId(), title, "描述正文", ConditionLevel.NEW,
                price, null, List.of(), ContactPolicy.DM_ONLY, false, null, null, null),
                IdempotencyKey.of("publish-key-" + ++keySequence));
    }

    private PublishListing command(String title) {
        return new PublishListing(TENANT, title, "描述正文", ConditionLevel.GOOD, PRICE, null, List.of(),
                ContactPolicy.DM_ONLY, false, null, null, null);
    }

    /** 无任何维度的浏览过滤（V65 起过滤收进 filter 对象；null 语义由 filter 承担）。 */
    private static com.feige.v2.commerce.port.SecondhandListingRepository.ListingFilter noFilter() {
        return new com.feige.v2.commerce.port.SecondhandListingRepository.ListingFilter(null, null, null, null, null, null);
    }

    private SecondhandListing listing(long tenantId, State state, long version) {
        Instant created = T0.plusSeconds(version);
        return new SecondhandListing(PublicId.random(), tenantId, seller, "已存在的商品标题", "描述正文",
                ConditionLevel.GOOD, PRICE, null, List.of(), ContactPolicy.DM_ONLY, false, state, 0L, created,
                created, version, null, null, null);
    }

    private ActiveTenant sellerTenant() {
        return tenantOf(seller, TENANT);
    }

    private static ActiveTenant tenantOf(PublicId actor, long tenantId) {
        return tenantOf(actor, tenantId, ActorRole.STUDENT);
    }

    private static ActiveTenant tenantOf(PublicId actor, long tenantId, ActorRole role) {
        return new ActiveTenant(actor, tenantId, tenantId, role, 1L, null);
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage()).isEqualTo(expected);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
