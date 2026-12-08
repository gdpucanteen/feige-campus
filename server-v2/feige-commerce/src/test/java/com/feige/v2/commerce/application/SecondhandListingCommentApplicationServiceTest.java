package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandListingComment;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.contracts.access.VerificationStatus;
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
 * 商品留言用例（V65 批次）：可见性复用商品详情、只有 ON_SALE 可发言（卖家可自答）、
 * 正文 500 码点上限、作者快照随发言冻结、删除只认作者且幂等。
 */
class SecondhandListingCommentApplicationServiceTest {

    private int postKeySequence;

    /** 每次发言一把新键：同键重放是另一条被测路径，不能共用一把键把用例串起来。 */
    private IdempotencyKey freshKey() {
        return IdempotencyKey.of("comment-post-" + ++postKeySequence);
    }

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
    private final CommerceFakes.SecondhandListingComments comments = new CommerceFakes.SecondhandListingComments();
    private final SecondhandPolicyApplicationService policy = new SecondhandPolicyApplicationService(listings,
            settings, entitlements, verifications, time);
    private final SecondhandListingApplicationService listingService = new SecondhandListingApplicationService(
            listings, orders, reservations, idempotency, identifiers, time, policy,
            com.feige.v2.kernel.observability.V2Metrics.noop(),
            com.feige.v2.kernel.tx.UnitOfWork.passthrough());
    private final SecondhandListingCommentApplicationService service =
            new SecondhandListingCommentApplicationService(listingService, comments, verifications, idempotency,
                    time, com.feige.v2.kernel.tx.UnitOfWork.passthrough());

    private final PublicId seller = PublicId.random();
    private final PublicId buyer = PublicId.random();
    private final PublicId stranger = PublicId.random();

    private SecondhandListing published;
    private int keySequence;

    @BeforeEach
    void setUp() {
        // P0-5 频控闸（冷却 30s）生效后，跨用例共享的固定时钟会让上一用例的发言
        // 挡住本用例首次发言——每个用例起点统一推离冷却窗口。
        time.advance(java.time.Duration.ofSeconds(31));
        published = listingService.publish(tenantOf(seller), publishCommand(), IdempotencyKey.of("comment-key-seed"));
    }

    @Test
    @DisplayName("发表留言：作者认证快照随发言冻结（VERIFIED + 本校），卖家可留言自己的商品")
    void postFreezesVerificationSnapshotAndAllowsSellerSelfReply() {
        var byBuyer = service.post(tenantOf(buyer), published.listingId(), "还在吗？可以刀一点吗", false, freshKey());
        var bySeller = service.post(tenantOf(seller), published.listingId(), "在的，小刀可以", false, freshKey());

        assertThat(byBuyer.body()).isEqualTo("还在吗？可以刀一点吗");
        assertThat(byBuyer.verification().verification()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(byBuyer.verification().verificationSchoolId()).isEqualTo(TENANT);
        assertThat(byBuyer.state()).isEqualTo(SecondhandListingComment.State.PUBLISHED);
        // 卖家答疑是留言区常态：没有卖家拦截也没有卖家豁免，只看商品状态
        assertThat(bySeller.authorId()).isEqualTo(seller);
        assertThat(comments.all()).hasSize(2);
    }

    @Test
    @DisplayName("新商品留言不能匿名，拒绝前不写公开留言")
    void anonymousCommentIsRejected() {
        var thrown = catchThrowable(() -> service.post(tenantOf(buyer), published.listingId(),
                "匿名问价", true, freshKey()));

        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(comments.all()).isEmpty();
    }

    @Test
    @DisplayName("历史匿名留言退出公开列表，治理列表仍可核对原始记录")
    void legacyAnonymousCommentIsHiddenFromPublicList() {
        var legacy = new SecondhandListingComment(PublicId.random(), TENANT, published.listingId(), buyer,
                "旧匿名留言", true,
                new SecondhandListingComment.AuthorVerification(VerificationStatus.VERIFIED, TENANT),
                SecondhandListingComment.State.PUBLISHED, time.now());
        comments.put(legacy);
        var visible = service.post(tenantOf(seller), published.listingId(), "公开答复", false, freshKey());

        assertThat(service.list(tenantOf(stranger), published.listingId(), null, 10).items())
                .extracting(SecondhandListingComment::id).containsExactly(visible.id());
        var admin = new ActiveTenant(stranger, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, null);
        assertThat(service.adminList(admin, published.listingId(), null, 10).items())
                .extracting(SecondhandListingComment::id).contains(legacy.id(), visible.id());
    }

    @Test
    @DisplayName("作者仅能分页发现本校仍发布的历史匿名留言")
    void authorCanPageOnlyOwnPublishedLegacyAnonymousCommentsInCurrentTenant() {
        var myLegacy = legacyComment(TENANT, buyer, true, SecondhandListingComment.State.PUBLISHED);
        var anotherAuthorsLegacy = legacyComment(TENANT, stranger, true, SecondhandListingComment.State.PUBLISHED);
        var myDeletedLegacy = legacyComment(TENANT, buyer, true, SecondhandListingComment.State.DELETED);
        var myIdentified = legacyComment(TENANT, buyer, false, SecondhandListingComment.State.PUBLISHED);
        var myOtherTenantLegacy = legacyComment(TENANT + 1, buyer, true, SecondhandListingComment.State.PUBLISHED);
        comments.put(myLegacy);
        comments.put(anotherAuthorsLegacy);
        comments.put(myDeletedLegacy);
        comments.put(myIdentified);
        comments.put(myOtherTenantLegacy);

        var page = service.myLegacyAnonymousComments(tenantOf(buyer), null, 10);

        assertThat(page.items()).extracting(SecondhandListingComment::id).containsExactly(myLegacy.id());
    }

    private SecondhandListingComment legacyComment(long tenantId, PublicId authorId, boolean anonymous,
                                                   SecondhandListingComment.State state) {
        return new SecondhandListingComment(PublicId.random(), tenantId, published.listingId(), authorId,
                "历史留言", anonymous,
                new SecondhandListingComment.AuthorVerification(VerificationStatus.VERIFIED, tenantId),
                state, time.now());
    }

    @Test
    @DisplayName("学校动作拒绝发表留言时不写入公开事实")
    void actionDecisionDeniesPostBeforeWrite() {
        service.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                request.action().unverified, 4L));

        assertThat(catchThrowable(() -> service.post(tenantOf(buyer), published.listingId(), "留言", false,
                freshKey())))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(comments.all()).isEmpty();
    }

    @Test
    @DisplayName("正文上限是 500 码点：501 个 BMP 字符被拒；250 个增补字符（500 UTF-16 单元）合法")
    void bodyLimitIsFiveHundredCodePoints() {
        var thrown = catchThrowable(() -> service.post(tenantOf(buyer), published.listingId(),
                "x".repeat(501), false, freshKey()));
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);

        var astral = service.post(tenantOf(buyer), published.listingId(), "🎓".repeat(250), false, freshKey());
        assertThat(astral.body().codePointCount(0, astral.body().length())).isEqualTo(250);

        var blank = catchThrowable(() -> service.post(tenantOf(buyer), published.listingId(), "   ", false, freshKey()));
        assertThat(blank).isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("非 ON_SALE 商品留言 409（本人可见的已下架商品）；跨校/不存在 404（与详情同口径）")
    void postRequiresVisibleOnSaleListing() {
        listingService.remove(tenantOf(seller),
                new SecondhandListingApplicationService.RemoveListing(TENANT, published.listingId(), null));

        // 卖家可见自己的已下架商品（详情 403 口径放行 owner），409 由"必须 ON_SALE"把守
        var removed = catchThrowable(() -> service.post(tenantOf(seller), published.listingId(), "重新挂前答疑", false, freshKey()));
        assertThat(removed).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) removed).errorCode()).isEqualTo(ErrorCode.CONFLICT);

        // 同校他人读已下架商品：详情口径 403 先行
        var hidden = catchThrowable(() -> service.post(tenantOf(buyer), published.listingId(), "还能买吗", false, freshKey()));
        assertThat(hidden).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) hidden).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);

        var unknown = catchThrowable(() -> service.post(tenantOf(buyer), PublicId.random(), "随便问问", false, freshKey()));
        assertThat(unknown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) unknown).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("留言列表：旧→新、只含未删除；作者软删后从列表消失")
    void listReturnsPublishedOnlyInIdOrder() {
        service.post(tenantOf(buyer), published.listingId(), "第一条", false, freshKey());
        var second = service.post(tenantOf(stranger), published.listingId(), "第二条", false, freshKey());
        service.delete(tenantOf(stranger), second.id());

        var page = service.list(tenantOf(buyer), published.listingId(), null, 20);

        assertThat(page.items()).extracting(SecondhandListingComment::body).containsExactly("第一条");
        assertThat(page.items()).allSatisfy(comment ->
                assertThat(comment.state()).isEqualTo(SecondhandListingComment.State.PUBLISHED));
    }

    @Test
    @DisplayName("删除：作者本人可删（软删事实保留），他人 403，未知/跨校 404，重复删幂等")
    void deleteIsAuthorOnlyAndIdempotent() {
        var comment = service.post(tenantOf(buyer), published.listingId(), "来删着玩的", false, freshKey());

        var strangerDelete = catchThrowable(() -> service.delete(tenantOf(stranger), comment.id()));
        assertThat(strangerDelete).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) strangerDelete).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);

        service.delete(tenantOf(buyer), comment.id());
        // findById 不限状态（删除幂等判定需要看到 DELETED 行）；读者侧的不可见由 list 用例证明
        assertThat(comments.findById(comment.id()).orElseThrow().state())
                .isEqualTo(SecondhandListingComment.State.DELETED);

        // 重复删：对已删留言再删静默幂等（不区分"本次删的"与"早已删的"）
        service.delete(tenantOf(buyer), comment.id());
        assertThat(comments.all()).hasSize(1);

        var unknown = catchThrowable(() -> service.delete(tenantOf(buyer), PublicId.random()));
        assertThat(unknown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) unknown).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("P0-5 复现旧缺陷：冷却窗口内第二次发言被拒，推离窗口后放行")
    void cooldownBlocksRapidFire() {
        service.post(tenantOf(buyer), published.listingId(), "第一条", false, freshKey());

        assertThat(catchThrowable(() -> service.post(tenantOf(buyer), published.listingId(),
                "第二条", false, freshKey())))
                .isInstanceOf(V2Exception.class);

        time.advance(java.time.Duration.ofSeconds(31));
        assertThat(service.post(tenantOf(buyer), published.listingId(), "第三条", false, freshKey()).state())
                .isEqualTo(SecondhandListingComment.State.PUBLISHED);
    }

    @Test
    @DisplayName("P0-5 复现旧缺陷：敏感词命中即拒（商品留言无审核队列，只能拒绝式实现）")
    void sensitiveWordBlocksPost() {
        SecondhandListingCommentApplicationService gated =
                new SecondhandListingCommentApplicationService(listingService, comments, verifications,
                        idempotency, time, com.feige.v2.kernel.tx.UnitOfWork.passthrough(),
                        authorsStanding(), (tenantId, text) -> java.util.Optional.of("违禁词"));
        time.advance(java.time.Duration.ofSeconds(31));
        assertThat(catchThrowable(() -> gated.post(tenantOf(buyer), published.listingId(),
                "正常内容", false, freshKey())))
                .isInstanceOf(V2Exception.class);
        assertThat(comments.all()).as("命中留言不得落库").isEmpty();
    }

    @Test
    @DisplayName("P0-5 复现旧缺陷：停用/禁言账号不得发表留言")
    void standingGatesBlockPost() {
        com.feige.v2.contracts.identity.AuthorSnapshot muted = new com.feige.v2.contracts.identity.AuthorSnapshot(
                buyer, "同学", TENANT, com.feige.v2.contracts.access.VerificationStatus.VERIFIED,
                false, time.now().plusSeconds(3_600), "刷屏");
        SecondhandListingCommentApplicationService gated =
                new SecondhandListingCommentApplicationService(listingService, comments, verifications,
                        idempotency, time, com.feige.v2.kernel.tx.UnitOfWork.passthrough(),
                        id -> java.util.Optional.of(muted), null);
        assertThat(catchThrowable(() -> gated.post(tenantOf(buyer), published.listingId(),
                "我已被禁言", false, freshKey())))
                .isInstanceOf(V2Exception.class);
        assertThat(comments.all()).as("禁言留言不得落库").isEmpty();
    }

    @Test
    @DisplayName("P0-5：已删留言计入冷却与每日窗口（发一条删一条洗频控被堵住）")
    void deletedCommentsStillCountTowardCadence() {
        var mine = service.post(tenantOf(buyer), published.listingId(), "发完就删", false, freshKey());
        service.delete(tenantOf(buyer), mine.id());
        assertThat(catchThrowable(() -> service.post(tenantOf(buyer), published.listingId(),
                "第二条", false, freshKey())))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("并发 cooldown：两个请求同时通过旧式先查时只能落一条，检查与插入必须同受作者行锁保护")
    void concurrentPostsCannotBypassCooldown() throws Exception {
        assertConcurrentCadence(false);
    }

    @Test
    @DisplayName("并发 dailyLimit：UTC 日窗口内只能落限额条数，不能两个请求都读到零后一起插入")
    void concurrentPostsCannotBypassDailyLimit() throws Exception {
        assertConcurrentCadence(true);
    }

    private void assertConcurrentCadence(boolean daily) throws Exception {
        ConcurrentCadenceComments concurrentComments = new ConcurrentCadenceComments();
        SecondhandListingCommentApplicationService concurrentService = new SecondhandListingCommentApplicationService(
                listingService, concurrentComments, verifications, idempotency, time,
                com.feige.v2.kernel.tx.UnitOfWork.passthrough());
        concurrentService.setCommentCooldownSeconds(() -> daily ? 0 : 30);
        concurrentService.setCommentDailyLimit(() -> daily ? 1 : 50);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var tasks = java.util.List.of(
                    (java.util.concurrent.Callable<Throwable>) () -> postAndCapture(concurrentService, "并发甲", "parallel-daily-a"),
                    (java.util.concurrent.Callable<Throwable>) () -> postAndCapture(concurrentService, "并发乙", "parallel-daily-b"));
            var outcomes = executor.invokeAll(tasks, 10, java.util.concurrent.TimeUnit.SECONDS);
            long succeeded = outcomes.stream().filter(f -> {
                try {
                    return f.get() == null;
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            }).count();
            Throwable rejected = outcomes.stream().map(f -> {
                try {
                    return f.get();
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            }).filter(java.util.Objects::nonNull).findFirst().orElseThrow();
            assertThat(succeeded).as("同一作者并发发言只能放行一条").isEqualTo(1);
            assertThat(rejected).isInstanceOfSatisfying(V2Exception.class,
                    ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
            assertThat(concurrentComments.all()).hasSize(1);
            assertThat(concurrentComments.lockCalls.get()).isEqualTo(2);
        } finally {
            executor.shutdownNow();
        }
    }

    private Throwable postAndCapture(SecondhandListingCommentApplicationService target, String body, String key) {
        try {
            target.post(tenantOf(buyer), published.listingId(), body, false, IdempotencyKey.of(key));
            return null;
        } catch (Throwable ex) {
            return ex;
        }
    }

    /** 旧实现不进入锁回调，两个读操作在栅栏汇合以确定性复现先查后插；新实现串行后不再等待对方。 */
    private static final class ConcurrentCadenceComments extends CommerceFakes.SecondhandListingComments {
        private final java.util.concurrent.CountDownLatch reads = new java.util.concurrent.CountDownLatch(2);
        private final java.util.concurrent.atomic.AtomicInteger lockCalls =
                new java.util.concurrent.atomic.AtomicInteger();

        private ConcurrentCadenceComments() {
        }

        @Override
        public <T> T withAuthorCadenceLock(long tenantId, PublicId authorId,
                                            java.util.function.Supplier<T> action) {
            lockCalls.incrementAndGet();
            synchronized (this) {
                return action.get();
            }
        }

        @Override
        public Optional<Instant> lastAuthoredAt(long tenantId, PublicId authorId) {
            awaitOldRacingReads();
            return super.lastAuthoredAt(tenantId, authorId);
        }

        @Override
        public long countAuthoredSince(long tenantId, PublicId authorId, Instant since) {
            awaitOldRacingReads();
            return super.countAuthoredSince(tenantId, authorId, since);
        }

        private void awaitOldRacingReads() {
            if (lockCalls.get() == 0) {
                reads.countDown();
                try {
                    if (!reads.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                        throw new IllegalStateException("旧实现未按预期并发进入频控读取");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
        }
    }

    /** 作者状态端口替身：默认放行（其余用例不受影响）。 */
    private com.feige.v2.commerce.port.AuthorStandingPort authorsStanding() {
        return id -> java.util.Optional.of(new com.feige.v2.contracts.identity.AuthorSnapshot(
                id, "同学", TENANT, com.feige.v2.contracts.access.VerificationStatus.VERIFIED, false));
    }

    @Test
    @DisplayName("同键重放返回首次那条留言，商品页不落下第二条公开事实")
    void sameKeyReplayReturnsFirstCommentInsteadOfDuplicatingIt() {
        IdempotencyKey key = IdempotencyKey.of("comment-replay-0001");
        var first = service.post(tenantOf(buyer), published.listingId(), "还在吗？可以刀一点吗", false, key);
        var replay = service.post(tenantOf(buyer), published.listingId(), "还在吗？可以刀一点吗", false, key);

        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(comments.findPageByListing(TENANT, published.listingId(), null, 10).items())
                .as("弱网同键重试两次只能留下一条留言（(商品,作者,正文) 没有唯一约束，只靠这把键）")
                .hasSize(1);

        // 换一把键就是新的一次发言：幂等是"同键重放"的幂等，不是"同一句话只能发一次"
        // （P0-5 频控闸生效后，新发言必须先推离冷却窗口）。
        time.advance(java.time.Duration.ofSeconds(31));
        var again = service.post(tenantOf(buyer), published.listingId(), "还在吗？可以刀一点吗", false, freshKey());
        assertThat(again.id()).isNotEqualTo(first.id());
        assertThat(comments.findPageByListing(TENANT, published.listingId(), null, 10).items()).hasSize(2);
    }

    @Test
    @DisplayName("运营发布边界：留言按租户收紧码点上限，不影响其他租户")
    void tenantPublishBoundsTightenCommentLength() {
        service.setCommentLengthLimit(tenantId -> tenantId == TENANT ? 2 : 500);
        assertThat(catchThrowable(() -> service.post(tenantOf(buyer), published.listingId(),
                "🎓🎓🎓", false, freshKey()))).isInstanceOf(V2Exception.class);
        assertThat(comments.all()).isEmpty();
        assertThat(service.post(tenantOf(buyer), published.listingId(), "🎓🎓", false, freshKey()).body())
                .isEqualTo("🎓🎓");
    }

    // ------------------------------------------------------------------ 夹具

    @Test
    @DisplayName("发言落库段在显式工作单元内：键重放/快照/留言行/结算同边界；可见性闸与读用例不开事务")
    void commentWritesShareOneTransactionBoundary() {
        RecordingUnitOfWork tx = new RecordingUnitOfWork();
        SecondhandListingCommentApplicationService guarded =
                new SecondhandListingCommentApplicationService(listingService, comments, verifications, idempotency,
                        time, tx);

        // 边界外拒绝（不写任何东西，因此一次事务都不该开）：缺键 400、非 ON_SALE 409
        assertThat(catchThrowable(() -> guarded.post(tenantOf(buyer), published.listingId(), "缺键", false, null)))
                .isInstanceOf(V2Exception.class);
        listingService.remove(tenantOf(seller),
                new SecondhandListingApplicationService.RemoveListing(TENANT, published.listingId(), null));
        assertThat(catchThrowable(() -> guarded.post(tenantOf(buyer), published.listingId(), "下架了", false,
                freshKey()))).isInstanceOf(V2Exception.class);
        assertThat(tx.entered.get()).as("前置闸拒绝不得进入事务边界").isZero();

        // 边界内失败：正文非法由聚合在落库段抛出，异常必须原样逃出边界（生产实现据此回滚键占有）
        SecondhandListing onSale = listingService.publish(tenantOf(seller), publishCommand(),
                IdempotencyKey.of("boundary-seed-2"));
        assertThat(catchThrowable(() -> guarded.post(tenantOf(buyer), onSale.listingId(), "   ", false, freshKey())))
                .isInstanceOf(V2Exception.class);
        assertThat(tx.entered.get()).as("正文非法在边界内才被发现：占有与留言行同属一个工作单元").isEqualTo(1);

        int before = tx.entered.get();
        assertThat(guarded.post(tenantOf(buyer), onSale.listingId(), "还在吗", false, freshKey()).state())
                .isEqualTo(SecondhandListingComment.State.PUBLISHED);
        assertThat(tx.entered.get()).as("一次成功发言恰好一个工作单元").isEqualTo(before + 1);

        // 读路径与软删（单条条件更新）都不该开写事务
        guarded.list(tenantOf(buyer), onSale.listingId(), null, 20);
        time.advance(java.time.Duration.ofSeconds(31));
        var mine = guarded.post(tenantOf(buyer), onSale.listingId(), "稍后删", false, freshKey());
        before = tx.entered.get();
        guarded.delete(tenantOf(buyer), mine.id());
        assertThat(tx.entered.get()).as("列表读与单写删除不构成跨表原子事实，不该占用工作单元").isEqualTo(before);
    }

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

    private PublishListing publishCommand() {
        return new PublishListing(TENANT, "九成新考研英语真题", "无笔记", ConditionLevel.LIKE_NEW, PRICE, null,
                List.of(), ContactPolicy.DM_ONLY, false, null, null, null);
    }

    private ActiveTenant tenantOf(PublicId actor) {
        return new ActiveTenant(actor, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    }
}
