package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SecondhandListingCommentApplicationService;
import com.feige.v2.commerce.application.SecondhandListingReviewApplicationService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListingComment;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.SecondhandListingCommentRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.commerce.JooqIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier;
import com.feige.v2.infrastructure.db.commerce.JooqOrderNumberAllocator;
import com.feige.v2.infrastructure.db.commerce.JooqReservationRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandGlobalSettingRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingCommentRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingReviewRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandMembershipEntitlementRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 二手写用例的真库回滚证据：审核决策与商品留言接上显式 {@link UnitOfWork} 之后，
 * 任一写失败都必须把本轮整体抹平——同 {@code SocialCommentRollbackIT} 的口径。
 *
 * <p>接边界之前留下的形状（本文件两条炸点用例正是它的判据）：
 * <ul>
 *   <li>审核：商品 CAS 先各自提交，决策行随后失败 ⇒ 库里留下一件已上架的商品，而
 *       "谁批的、为什么批"永久缺失；重放只会撞状态闸（已非 REVIEWING），没有任何一处能补上审计。</li>
 *   <li>留言：幂等占有先各自提交，留言行随后失败 ⇒ 键停在"执行中"，客户端按契约承诺以同键
 *       重试只会一直撞 409，这条公开事实再也发不出去。</li>
 * </ul>
 *
 * <p>装配与生产同构（池化数据源 + {@code ThreadLocalTransactionProvider}）：非池化连接下 jOOQ
 * 的事务提供者不生效，回滚断言会假绿——这是 money/commerce 侧 IT 的既有教训。每段都配
 * "不注入故障"的对照组，证明断言查的表真的参与了写入。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("二手商品审核/留言事务原子性（真库回滚）")
class SecondhandWriteAtomicityIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9602L;
    private static final byte[] CIPHER_KEY = new byte[32];

    static {
        java.util.Arrays.fill(CIPHER_KEY, (byte) 0x5C);
    }
    private static final PublicId SELLER = PublicId.random();

    private static JdbcTemplate jdbc;
    private static SecondhandListingRepository listings;
    private static SecondhandListingReviewRepository plainReviews;
    private static SecondhandListingCommentRepository plainComments;
    private static IdempotentCommandRepository idempotency;
    private static NotificationPort notifications;
    private static UnitOfWork unitOfWork;
    private static TimeProvider time;
    private static SecondhandListingApplicationService listingService;
    private static SecondhandPolicyApplicationService reviewPolicy;

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(flywaySource);
        // 池化 + ThreadLocal 事务提供者：只有这套装配下 inTransaction 才真的回滚
        javax.sql.DataSource dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        org.jooq.impl.DefaultConfiguration configuration = new org.jooq.impl.DefaultConfiguration();
        configuration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        configuration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                configuration.connectionProvider()));
        configuration.set(SQLDialect.MYSQL);
        org.jooq.DSLContext dsl = DSL.using(configuration);
        time = TimeProvider.system();
        AesGcmCipher cipher = new AesGcmCipher(CIPHER_KEY);
        unitOfWork = new JooqUnitOfWork(dsl);
        listings = new JooqSecondhandListingRepository(dsl, cipher);
        plainReviews = new JooqSecondhandListingReviewRepository(dsl);
        plainComments = new JooqSecondhandListingCommentRepository(dsl, cipher);
        idempotency = new JooqIdempotentCommandRepository(dsl);
        notifications = new JooqCommerceNotifier(dsl, cipher);
        reviewPolicy = new SecondhandPolicyApplicationService(listings,
                new JooqSecondhandGlobalSettingRepository(dsl),
                new JooqSecondhandMembershipEntitlementRepository(dsl), verifications(), time);
        listingService = new SecondhandListingApplicationService(listings,
                new JooqSecondhandOrderRepository(dsl, cipher),
                new JooqReservationRepository(dsl, time, Duration.ofMinutes(15)), idempotency,
                new JooqOrderNumberAllocator(dsl, time), time,
                reviewPolicy,
                com.feige.v2.kernel.observability.V2Metrics.noop(), unitOfWork);
    }

    @BeforeEach
    void clearTables() {
        jdbc.update("DELETE FROM secondhand_listing_review");
        jdbc.update("DELETE FROM secondhand_listing_comment");
        jdbc.update("DELETE FROM secondhand_listing");
        jdbc.update("DELETE FROM commerce_command_claim");
    }

    @Test
    @DisplayName("审核：决策行注入故障 ⇒ 商品状态 CAS 一并回滚，重放仍可完成审核")
    void failedReviewRollsBackListingState() {
        SecondhandListing pending = seed(SecondhandListing.State.REVIEWING);
        SecondhandListingReviewApplicationService service = new SecondhandListingReviewApplicationService(listings,
                new ExplodingReviews(), noopFeeSnapshots(), reviewPolicy, time, unitOfWork, idempotency, notifications);

        assertThatThrownBy(() -> service.review(admin(),
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, pending.listingId(),
                        SecondhandListingReviewRepository.ReviewRecord.Decision.APPROVE, "成色与描述一致")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("IT 注入");

        assertThat(stateOf(pending.listingId())).as("商品不能带着没有审计的迁移留在上架态")
                .isEqualTo("REVIEWING");
        assertThat(count("secondhand_listing_review")).isZero();
    }

    @Test
    @DisplayName("审核对照组（不注入故障）：状态迁移与决策行同时落库")
    void successfulReviewPersistsBothFacts() {
        SecondhandListing pending = seed(SecondhandListing.State.REVIEWING);
        SecondhandListingReviewApplicationService service = new SecondhandListingReviewApplicationService(listings,
                plainReviews, noopFeeSnapshots(), reviewPolicy, time, unitOfWork, idempotency, notifications);

        SecondhandListing after = service.review(admin(),
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, pending.listingId(),
                        SecondhandListingReviewRepository.ReviewRecord.Decision.APPROVE, "成色与描述一致"));

        assertThat(after.state()).isEqualTo(SecondhandListing.State.ON_SALE);
        assertThat(stateOf(pending.listingId())).isEqualTo("ON_SALE");
        assertThat(count("secondhand_listing_review")).as("决策留痕真进的是这张表").isEqualTo(1);
    }

    @Test
    void takedownClosesExpiredListingAccessAndRetainsHistoryOnAuditFailure() {
        var seeded = seed(SecondhandListing.State.REMOVED);
        var id = seeded.listingId();
        jdbc.update("UPDATE secondhand_listing SET sale_expired_at=UTC_TIMESTAMP(6) WHERE id=UUID_TO_BIN(?)", id.value());
        var viewer = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT, 1L, null);
        var admin = admin();
        var command = new SecondhandListingReviewApplicationService.AdminDelistCommand(TENANT, id, "核实为平台禁售物品", 1L);
        var key = IdempotencyKey.of("it-moderate-expired-listing");
        var expiredAt = listingService.detail(viewer, id).saleExpiredAt();
        assertThat(expiredAt).isNotNull();
        assertThat(listingService.expiredListingSummary(viewer, id, SELLER)).isPresent();
        assertThat(listingService.coverMediaIdsIn(TENANT, List.of(id))).containsKey(id);

        var failure = new SecondhandListingReviewApplicationService(listings, new ExplodingReviews(),
                noopFeeSnapshots(), reviewPolicy, time, unitOfWork, idempotency, notifications);
        assertThatThrownBy(() -> failure.adminDelist(admin, command, key)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("IT 注入");
        assertThat(listingService.detail(viewer, id).saleExpiredAt()).isEqualTo(expiredAt);
        assertThat(count("secondhand_listing_review")).isZero();
        assertThat(count("commerce_command_claim")).isZero();

        var service = new SecondhandListingReviewApplicationService(listings, plainReviews, noopFeeSnapshots(),
                reviewPolicy, time, unitOfWork, idempotency, notifications);
        assertThatThrownBy(() -> unitOfWork.inTransaction(() -> {
            service.adminDelist(admin, command, key);
            throw new IllegalStateException("operation audit unavailable");
        })).isInstanceOf(IllegalStateException.class).hasMessage("operation audit unavailable");
        assertThat(count("secondhand_listing_review")).isZero();
        assertThat(count("commerce_command_claim")).isZero();
        assertThat(takedownNotices(id)).isZero();

        var result = service.adminDelist(admin, command, key);
        assertThat(result.replayed()).isFalse();
        assertThat(result.listing().saleExpiredAt()).isEqualTo(expiredAt);
        assertThat(result.listing().takedownAt()).isNotNull();
        assertThat(result.listing().version()).isEqualTo(2);
        var replay = service.adminDelist(admin, command, key);
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.listing().takedownAt()).isEqualTo(result.listing().takedownAt());
        assertThatThrownBy(() -> service.adminDelist(admin,
                new SecondhandListingReviewApplicationService.AdminDelistCommand(TENANT, id, "另一份违规处置理由", 1L), key))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class, ex ->
                        assertThat(ex.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.IDEMPOTENT_KEY_REUSED));
        assertThat(listingService.expiredListingSummary(viewer, id, SELLER)).isEmpty();
        assertThat(listingService.coverMediaIdsIn(TENANT, List.of(id))).isEmpty();
        assertThatThrownBy(() -> listingService.detail(viewer, id))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> listingService.relist(student(),
                new SecondhandListingApplicationService.RelistListing(TENANT, id)))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThat(count("secondhand_listing_review")).isEqualTo(1);
        assertThat(takedownNotices(id)).isEqualTo(1);
    }

    @Test
    void firstPublicSaleIsRecordedOnInsertOrApprovalAndPreservedAcrossRelist() {
        var live = seed(SecondhandListing.State.ON_SALE);
        assertThat(firstSaleAt(live.listingId())).isEqualTo(live.createdAt());
        assertThat(firstSaleCategory(live.listingId())).isEqualTo("books");
        jdbc.update("UPDATE secondhand_listing SET category='other', trade_mode='EXPRESS' WHERE id=UUID_TO_BIN(?)",
                live.listingId().value());
        var edited = listings.findByIdInTenant(live.listingId(), TENANT).orElseThrow();
        var removed = edited.remove(edited.state(), edited.version(), edited.updatedAt().plusSeconds(10));
        assertThat(listings.compareAndSet(removed, live.state(), live.version())).isTrue();
        var relisted = removed.relistTo(removed.state(), removed.version(), SecondhandListing.State.ON_SALE,
                removed.updatedAt().plusSeconds(10));
        assertThat(listings.compareAndSet(relisted, removed.state(), removed.version())).isTrue();
        assertThat(firstSaleAt(live.listingId())).isEqualTo(live.createdAt());
        assertThat(firstSaleCategory(live.listingId())).isEqualTo("books");
        assertThat(firstSaleMode(live.listingId())).isNull();

        var pending = seed(SecondhandListing.State.REVIEWING);
        assertThat(firstSaleAt(pending.listingId())).isNull();
        jdbc.update("UPDATE secondhand_listing SET trade_mode='F2F' WHERE id=UUID_TO_BIN(?)",
                pending.listingId().value());
        var service = new SecondhandListingReviewApplicationService(listings, plainReviews, noopFeeSnapshots(),
                reviewPolicy, time, unitOfWork, idempotency, notifications);
        var approved = service.review(admin(), new SecondhandListingReviewApplicationService.ReviewCommand(
                TENANT, pending.listingId(), SecondhandListingReviewRepository.ReviewRecord.Decision.APPROVE,
                "审核确认商品符合规则"));
        assertThat(firstSaleAt(pending.listingId())).isEqualTo(approved.updatedAt());
        assertThat(firstSaleCategory(pending.listingId())).isEqualTo("books");
        assertThat(firstSaleMode(pending.listingId())).isEqualTo("F2F");

        var legacy = seed(SecondhandListing.State.REMOVED);
        jdbc.update("UPDATE secondhand_listing SET first_sale_observed=0 WHERE id=UUID_TO_BIN(?)",
                legacy.listingId().value());
        var legacyRelist = legacy.relistTo(legacy.state(), legacy.version(), SecondhandListing.State.ON_SALE,
                legacy.updatedAt().plusSeconds(10));
        assertThat(listings.compareAndSet(legacyRelist, legacy.state(), legacy.version())).isTrue();
        assertThat(firstSaleAt(legacy.listingId())).isNull();
    }

    private Instant firstSaleAt(PublicId id) {
        var seeded = jdbc.queryForObject("SELECT first_on_sale_at FROM secondhand_listing WHERE id=UUID_TO_BIN(?)",
                java.time.LocalDateTime.class, id.value());
        return seeded == null ? null : seeded.toInstant(java.time.ZoneOffset.UTC);
    }

    private String firstSaleCategory(PublicId id) {
        return jdbc.queryForObject("SELECT first_on_sale_category FROM secondhand_listing WHERE id=UUID_TO_BIN(?)",
                String.class, id.value());
    }

    private String firstSaleMode(PublicId id) {
        return jdbc.queryForObject("SELECT first_on_sale_trade_mode FROM secondhand_listing WHERE id=UUID_TO_BIN(?)",
                String.class, id.value());
    }

    private int takedownNotices(PublicId listingId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE kind='secondhand.sale.takedown' "
                + "AND target_id=UUID_TO_BIN(?)", Integer.class, listingId.value());
    }

    @Test
    @DisplayName("留言：留言行注入故障 ⇒ 幂等占有一起回滚，同键重试不会被自己占死的键挡住")
    void failedCommentPostRollsBackIdempotencyClaim() {
        SecondhandListing onSale = seed(SecondhandListing.State.ON_SALE);
        SecondhandListingCommentApplicationService service = new SecondhandListingCommentApplicationService(
                listingService, new ExplodingComments(), verifications(), idempotency, time, unitOfWork);
        IdempotencyKey key = IdempotencyKey.of("it-comment-boom-" + System.nanoTime());

        assertThatThrownBy(() -> service.post(student(), onSale.listingId(), "还在吗", false, key))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("IT 注入");

        assertThat(count("commerce_command_claim")).as("占有不回滚会让这把键永久停在执行中").isZero();
        assertThat(count("secondhand_listing_comment")).isZero();
    }

    @Test
    @DisplayName("留言对照组（不注入故障）：留言行与占有同事务落库，同键重放返回首次那条")
    void successfulCommentPostPersistsBothFacts() {
        SecondhandListing onSale = seed(SecondhandListing.State.ON_SALE);
        SecondhandListingCommentApplicationService service = new SecondhandListingCommentApplicationService(
                listingService, plainComments, verifications(), idempotency, time, unitOfWork);
        IdempotencyKey key = IdempotencyKey.of("it-comment-ok-" + System.nanoTime());

        SecondhandListingComment first = service.post(student(), onSale.listingId(), "还在吗", false, key);
        SecondhandListingComment replay = service.post(student(), onSale.listingId(), "还在吗", false, key);

        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(count("secondhand_listing_comment")).isEqualTo(1);
        assertThat(count("commerce_command_claim")).as("一次成功发言留下一把已结算的键").isEqualTo(1);
    }

    // ------------------------------------------------------------------ 夹具

    /**
     * 残局对照（本文件的自证）：同一炸点打在 {@code passthrough} 上，两条事实就分家了——
     * 商品已上架而没有审计、键被占死而留言不存在，且重放只会撞闸而无法自愈。
     * 它钉的是"接边界之前库里真的长这样"，同时证明上面两条回滚断言不是恒真。
     */
    @Test
    @DisplayName("残局对照：无事务边界时，审核留下已上架无审计的商品，留言留下占死的幂等键")
    void withoutBoundaryTheResidueIsReal() {
        SecondhandListing pending = seed(SecondhandListing.State.REVIEWING);
        UnitOfWork noBoundary = UnitOfWork.passthrough();

        assertThatThrownBy(() -> new SecondhandListingReviewApplicationService(listings, new ExplodingReviews(),
                noopFeeSnapshots(), reviewPolicy, time, noBoundary, idempotency, notifications).review(admin(),
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, pending.listingId(),
                        SecondhandListingReviewRepository.ReviewRecord.Decision.APPROVE, "成色与描述一致")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(stateOf(pending.listingId())).as("半条事实：状态已迁移而决策行没落").isEqualTo("ON_SALE");
        assertThat(count("secondhand_listing_review")).isZero();
        assertThatThrownBy(() -> new SecondhandListingReviewApplicationService(listings, plainReviews, noopFeeSnapshots(), reviewPolicy, time,
                noBoundary, idempotency, notifications).review(admin(),
                new SecondhandListingReviewApplicationService.ReviewCommand(TENANT, pending.listingId(),
                        SecondhandListingReviewRepository.ReviewRecord.Decision.REJECT, "补一条审计")))
                .as("重放补不上审计：商品已非 REVIEWING，先被状态闸挡住")
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);

        SecondhandListing onSale = seed(SecondhandListing.State.ON_SALE);
        IdempotencyKey stuck = IdempotencyKey.of("it-comment-stuck-" + System.nanoTime());
        assertThatThrownBy(() -> new SecondhandListingCommentApplicationService(listingService,
                new ExplodingComments(), verifications(), idempotency, time, noBoundary)
                .post(student(), onSale.listingId(), "还在吗", false, stuck))
                .isInstanceOf(IllegalStateException.class);
        assertThat(count("commerce_command_claim")).as("键被占住而留言行不存在").isEqualTo(1);
        assertThat(count("secondhand_listing_comment")).isZero();
        assertThatThrownBy(() -> new SecondhandListingCommentApplicationService(listingService, plainComments,
                verifications(), idempotency, time, noBoundary)
                .post(student(), onSale.listingId(), "还在吗", false, stuck))
                .as("同键重试只会被自己占死的键挡住：这条公开事实再也发不出去")
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }

    /** 认证快照桩：留言用例只看商品可见性，作者认证事实与回滚无关。 */
    private static com.feige.v2.commerce.port.StudentVerificationSnapshotPort verifications() {
        return (accountId, tenantId) -> new com.feige.v2.commerce.port
                .StudentVerificationSnapshotPort.Snapshot(com.feige.v2.contracts.access.VerificationStatus.VERIFIED,
                tenantId, true);
    }

    private SecondhandListing seed(SecondhandListing.State state) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        SecondhandListing listing = new SecondhandListing(PublicId.random(), TENANT, SELLER, "真库IT二手商品",
                "回滚用例描述正文", SecondhandListing.ConditionLevel.GOOD, Money.ofCnyMinor(1_990L), "books",
                List.of(PublicId.random()), SecondhandListing.ContactPolicy.DM_ONLY, false, state, 0L,
                now, now, 1L, null, null, null);
        assertThat(listings.insert(listing)).as("种子行必须真的落库").isTrue();
        return listing;
    }

    private ActiveTenant admin() {
        return new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, null);
    }

    private ActiveTenant student() {
        return new ActiveTenant(SELLER, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    }

    private String stateOf(PublicId listingId) {
        return jdbc.queryForObject("SELECT state FROM secondhand_listing WHERE id = UNHEX(REPLACE(?, '-', ''))",
                String.class, listingId.value());
    }

    private int count(String table) {
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return rows == null ? 0 : rows;
    }

    // ------------------------------------------------------------------ 故障注入

    /** 决策行落库上抛注入异常（该端口只有这一个写方法，无需委托真假件）。 */
    private static final class ExplodingReviews implements SecondhandListingReviewRepository {

        @Override
        public void insert(SecondhandListingReviewRepository.ReviewRecord record) {
            throw new IllegalStateException("IT 注入的审核决策行落库故障");
        }
    }

    /** 留言行 INSERT 上抛注入异常，其余调用原样透传给真件（炸点只打在写上）。 */
    private static final class ExplodingComments implements SecondhandListingCommentRepository {

        @Override
        public boolean insert(SecondhandListingComment comment) {
            throw new IllegalStateException("IT 注入的留言行落库故障");
        }

        @Override
        public CursorPage<SecondhandListingComment> findPageByListing(long tenantId, PublicId listingId,
                                                                      String cursor, int limit) {
            return plainComments.findPageByListing(tenantId, listingId, cursor, limit);
        }

        @Override
        public CursorPage<SecondhandListingComment> findPublicPageByListing(long tenantId, PublicId listingId,
                                                                            String cursor, int limit) {
            return plainComments.findPublicPageByListing(tenantId, listingId, cursor, limit);
        }

        @Override
        public CursorPage<SecondhandListingComment> findLegacyAnonymousPageByAuthor(long tenantId, PublicId authorId,
                                                                                     String cursor, int limit) {
            return plainComments.findLegacyAnonymousPageByAuthor(tenantId, authorId, cursor, limit);
        }

        @Override
        public CursorPage<SecondhandListingCommentRepository.LegacyCommentNotice> findLegacyAnonymousNoticePage(
                String cursor, int limit) {
            return plainComments.findLegacyAnonymousNoticePage(cursor, limit);
        }

        @Override
        public Optional<SecondhandListingComment> findById(PublicId commentId) {
            return plainComments.findById(commentId);
        }

        @Override
        public boolean softDelete(PublicId commentId, long tenantId, Instant at) {
            return plainComments.softDelete(commentId, tenantId, at);
        }

        @Override
        public java.util.Optional<Instant> lastAuthoredAt(long tenantId, PublicId authorId) {
            return plainComments.lastAuthoredAt(tenantId, authorId);
        }

        @Override
        public long countAuthoredSince(long tenantId, PublicId authorId, Instant since) {
            return plainComments.countAuthoredSince(tenantId, authorId, since);
        }

        @Override
        public <T> T withAuthorCadenceLock(long tenantId, PublicId authorId,
                                           java.util.function.Supplier<T> action) {
            return plainComments.withAuthorCadenceLock(tenantId, authorId, action);
        }
    }
    /** noop 快照端口替身：审核回滚用例不触碰费用快照面。 */
    private static com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository noopFeeSnapshots() {
        return new com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository() {
            @Override public boolean insert(com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot snapshot) {
                return true;
            }

            @Override public java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot> find(
                    long tenantId, PublicId orderId) {
                return java.util.Optional.empty();
            }

            @Override public boolean update(com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot snapshot) {
                return true;
            }

            @Override public com.feige.v2.kernel.pagination.CursorPage<
                    com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot> listForAdmin(
                    long tenantId, PublicId cursor, int limit) {
                return com.feige.v2.kernel.pagination.CursorPage.empty();
            }

            @Override public long sumPlatformRevenueMinor(long tenantId) {
                return 0L;
            }
        };
    }

}
