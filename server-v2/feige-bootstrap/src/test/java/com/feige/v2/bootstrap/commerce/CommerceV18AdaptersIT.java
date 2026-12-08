package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.errand.RiderSelfService;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandEvidenceMediaPort;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.RiderDocumentRepository;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.commerce.JooqRiderDocumentRepository;
import com.feige.v2.infrastructure.db.commerce.JooqRiderProfileRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 交接文档 §12.8 点名的真库 IT 欠账（V18 交付面半区）：
 * {@code secondhand_listing} 五新列、{@code errand_rider_profile} 自助半区、
 * 新表 {@code errand_rider_document} 三个 jOOQ 适配器此前只有 MockConnection 语句形状单测，
 * 真库上的唯一键、CAS 守卫、DATETIME(6) 往返与软删过滤从未验证过。
 *
 * <p>每条用例各自建行、各用自己的租户；平台侧动作（审批/停用）在端口里<b>没有</b>写方法
 * （这正是 V18 的越权面设计），因此用 JDBC 直改模拟管理员事实，自助写一律走被测仓储。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("V18 交付面适配器（真库）：商品五列往返 / 软删与状态过滤 / 材料 PK 唯一 / 档案派生态守卫 CAS")
class CommerceV18AdaptersIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final byte[] CIPHER_KEY = new byte[32];

    static {
        java.util.Arrays.fill(CIPHER_KEY, (byte) 0x4A);
    }

    private static JdbcTemplate jdbc;
    private static SecondhandListingRepository listings;
    private static RiderProfileRepository riderProfiles;
    private static RiderDocumentRepository riderDocuments;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway（含 V18）必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, org.jooq.SQLDialect.MYSQL);
        listings = new JooqSecondhandListingRepository(dsl, new AesGcmCipher(CIPHER_KEY));
        riderProfiles = new JooqRiderProfileRepository(dsl);
        riderDocuments = new JooqRiderDocumentRepository(dsl);
    }

    // ------------------------------------------------------------------ 二手商品

    @Test
    @DisplayName("二手商品发布：V18 五列真落库且往返一致，正文列里存的是密文而不是明文；重复主键插入返回 false")
    void listingInsertRoundTripsV18Columns() {
        long tenant = 9451L;
        PublicId seller = PublicId.random();
        List<PublicId> media = List.of(PublicId.random(), PublicId.random(), PublicId.random());
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        SecondhandListing listing = SecondhandListing.publish(new SecondhandListing.NewListing(
                PublicId.random(), tenant, seller, "真库IT二手自行车", "八成新，前后刹车都灵",
                SecondhandListing.ConditionLevel.LIKE_NEW, Money.ofCnyMinor(2500), "sports", media,
                SecondhandListing.ContactPolicy.DM_OR_VERIFY, false, false, now, null, null, null));

        assertThat(listings.insert(listing)).as("首次发布必须插入成功").isTrue();

        var readBack = listings.findById(listing.listingId()).orElseThrow();
        assertThat(readBack.conditionLevel()).isEqualTo(SecondhandListing.ConditionLevel.LIKE_NEW);
        assertThat(readBack.category()).isEqualTo("sports");
        assertThat(readBack.mediaIds()).as("图片清单按提交顺序往返").containsExactlyElementsOf(media);
        assertThat(readBack.contactPolicy()).isEqualTo(SecondhandListing.ContactPolicy.DM_OR_VERIFY);
        assertThat(readBack.viewCount()).isZero();
        assertThat(readBack.state()).isEqualTo(SecondhandListing.State.ON_SALE);
        assertThat(readBack.description()).isEqualTo("八成新，前后刹车都灵");

        // 真库直查：五列确实落在各自的列上（而不是全塞在某个兜底列里），正文列不是明文。
        var row = jdbc.queryForMap("SELECT condition_level, category, media_ids, contact_policy, view_count,"
                + " description_ciphertext FROM secondhand_listing WHERE id = ?", bytes(listing.listingId()));
        assertThat(row.get("condition_level")).isEqualTo("LIKE_NEW");
        assertThat(row.get("category")).isEqualTo("sports");
        assertThat(row.get("media_ids")).isEqualTo(joinIds(media));
        assertThat(row.get("contact_policy")).isEqualTo("DM_OR_VERIFY");
        assertThat(((Number) row.get("view_count")).longValue()).isZero();
        assertThat(new String((byte[]) row.get("description_ciphertext")))
                .as("description_ciphertext 列里不允许出现明文正文")
                .doesNotContain("八成新");

        // 主键冲突：同一商品重复发布返回 false（而不是异常炸掉调用方），行不被覆盖。
        assertThat(listings.insert(listing)).as("重复主键插入返回 false").isFalse();
        assertThat(listings.findById(listing.listingId())).isPresent();

        assertThat(listings.findById(PublicId.random())).as("不存在的商品读出空").isEmpty();
    }

    @Test
    @DisplayName("卖家页与校内浏览页各守各的谓词：软删行不可见、非在售不进浏览页、他校/他人不串")
    void listingPagesFilterByStateTenantAndSoftDelete() {
        long tenant = 9461L;
        long otherTenant = 9462L;
        PublicId seller = PublicId.random();
        PublicId otherSeller = PublicId.random();

        SecondhandListing onSale1 = listing(PublicId.random(), tenant, seller, StateSpec.onSale());
        SecondhandListing onSale2 = listing(PublicId.random(), tenant, seller, StateSpec.onSale());
        SecondhandListing sold = listing(PublicId.random(), tenant, seller, StateSpec.sold());
        SecondhandListing removed = listing(PublicId.random(), tenant, seller, StateSpec.onSale());
        SecondhandListing othersOnSale = listing(PublicId.random(), tenant, otherSeller, StateSpec.onSale());
        SecondhandListing crossTenant = listing(PublicId.random(), otherTenant, seller, StateSpec.onSale());
        for (SecondhandListing l : List.of(onSale1, onSale2, sold, removed, othersOnSale, crossTenant)) {
            assertThat(listings.insert(l)).isTrue();
        }
        // 卖家"下架"在端口里是 CAS 迁移；这里借 jdbc 补软删事实，验证所有读路径都带 deleted_at IS NULL。
        jdbc.update("UPDATE secondhand_listing SET deleted_at = ? WHERE id = ?",
                utc(Instant.now()), bytes(removed.listingId()));

        var sellerPage = listings.findPageBySeller(tenant, seller, null, 10);
        assertThat(ids(sellerPage)).as("卖家页：自己的在售/已售都在，他人与软删不在（SELLER 页不过滤状态）")
                .containsExactlyInAnyOrder(onSale1.listingId().value(), onSale2.listingId().value(),
                        sold.listingId().value());

        var browsePage = listings.findPageByTenantForBrowse(tenant, null, null, 10);
        assertThat(ids(browsePage)).as("浏览页只放本校在售商品：已售/他人软删前的下架态/他校都不进")
                .containsExactlyInAnyOrder(onSale1.listingId().value(), onSale2.listingId().value(),
                        othersOnSale.listingId().value());

        assertThat(listings.findById(removed.listingId())).as("软删商品连 findById 都不可见").isEmpty();

        // 浏览页同样走游标：limit=2 翻两页不重不漏（本校在售恰 3 件）。
        var page1 = listings.findPageByTenantForBrowse(tenant, null, null, 2);
        assertThat(page1.items()).hasSize(2);
        assertThat(page1.hasMore()).isTrue();
        var page2 = listings.findPageByTenantForBrowse(tenant, null, page1.nextCursor(), 2);
        assertThat(page2.hasMore()).isFalse();
        assertThat(ids(page1).size() + ids(page2).size()).isEqualTo(3);
    }

    @Test
    @DisplayName("商品 CAS：状态+版本双守卫各挡一路；赢家推进状态且不碰价格与浏览数")
    void listingCasIsGuardedAndLeavesCountersAlone() {
        long tenant = 9471L;
        PublicId seller = PublicId.random();
        SecondhandListing listing = listing(PublicId.random(), tenant, seller, StateSpec.onSale());
        assertThat(listings.insert(listing)).isTrue();

        // 读路径先把浏览数推进（计数器是读路径的事实）。
        jdbc.update("UPDATE secondhand_listing SET view_count = 7 WHERE id = ?", bytes(listing.listingId()));

        // 版本守卫：写入侧版本连续（next = 期望 + 1），但库中版本已不是期望值 → 0 行受影响。
        SecondhandListing staleVersion = listing(listing.listingId(), tenant, seller,
                StateSpec.custom(SecondhandListing.State.SOLD, 1L));
        assertThat(listings.compareAndSet(staleVersion, SecondhandListing.State.ON_SALE, 0L))
                .as("期望版本 0 与库中 1 不符，必须输").isFalse();

        // 状态守卫：版本对但期望状态错 → false，行原样。
        SecondhandListing wrongState = listing(listing.listingId(), tenant, seller,
                StateSpec.custom(SecondhandListing.State.SOLD, 2L));
        assertThat(listings.compareAndSet(wrongState, SecondhandListing.State.LOCKED, 1L))
                .as("库中是 ON_SALE，按 LOCKED 期望写 SOLD 必须输").isFalse();
        assertThat(listings.findById(listing.listingId()).orElseThrow().state())
                .isEqualTo(SecondhandListing.State.ON_SALE);

        // 赢家：ON_SALE + v1 → SOLD + v2。next 故意带一个不同的价格哨兵（9999）与改写过的描述：
        // CAS 的 SET 清单若错误地含 price/view_count，这一笔状态迁移就会把库里的价格与浏览数抹掉。
        SecondhandListing winner = new SecondhandListing(listing.listingId(), tenant, seller,
                listing.title(), "CAS 赢家的新描述", SecondhandListing.ConditionLevel.GOOD,
                Money.ofCnyMinor(9999), "books", List.of(PublicId.random()),
                SecondhandListing.ContactPolicy.DM_ONLY, false, SecondhandListing.State.SOLD, 0L,
                listing.createdAt(), Instant.now().truncatedTo(ChronoUnit.MICROS), 2L, null, null, null);
        assertThat(listings.compareAndSet(winner, SecondhandListing.State.ON_SALE, 1L)).isTrue();
        var readBack = listings.findById(listing.listingId()).orElseThrow();
        assertThat(readBack.state()).isEqualTo(SecondhandListing.State.SOLD);
        assertThat(readBack.version()).isEqualTo(2L);
        assertThat(readBack.viewCount()).as("CAS 的 SET 清单不含 view_count：并发推进的计数不被状态迁移抹掉")
                .isEqualTo(7L);
        assertThat(readBack.price()).as("CAS 的 SET 清单不含价格：哨兵 9999 不得落库，保持建行价")
                .isEqualTo(Money.ofCnyMinor(1200));
        assertThat(readBack.description()).as("描述正文随 CAS 正常改写").isEqualTo("CAS 赢家的新描述");
        assertThat(listings.compareAndSet(winner, SecondhandListing.State.ON_SALE, 1L))
                .as("同一 CAS 重放：版本已进到 2，必须再输").isFalse();
    }

    // ------------------------------------------------------------------ 骑手自助档案

    @Test
    @DisplayName("自助建档：资质半区被 SQL 钉死为 BASIC/未审批/未停用，他校读不到，重复建档返回 false")
    void riderEnrollPinsQualificationHalf() {
        long tenant = 9481L;
        PublicId rider = PublicId.random();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        RiderSelfService enroll = RiderSelfService.enroll(rider, tenant,
                List.of("东门", "西区宿舍"), RiderSelfService.VehicleType.ELECTRIC, true, "terms-2026v1", now);

        assertThat(riderProfiles.insert(enroll)).as("首次自助建档成功").isTrue();

        RiderProfile profile = riderProfiles.findByRider(tenant, rider).orElseThrow();
        assertThat(profile.selfService().serviceAreas()).containsExactly("东门", "西区宿舍");
        assertThat(profile.selfService().vehicleType()).isEqualTo(RiderSelfService.VehicleType.ELECTRIC);
        assertThat(profile.selfService().online()).isTrue();
        assertThat(profile.selfService().acceptedTermsVersion()).isEqualTo("terms-2026v1");
        assertThat(profile.qualification().level()).as("自助建档不可能自带资质：SQL 写死 BASIC")
                .isEqualTo(com.feige.v2.commerce.domain.errand.RiderQualification.Level.BASIC);
        assertThat(profile.qualification().approvedAt()).as("未审批").isNull();
        assertThat(profile.qualification().suspendedUntil()).as("未停用").isNull();
        assertThat(profile.stateAt(now)).isEqualTo(RiderProfile.State.PENDING);

        var row = jdbc.queryForMap("SELECT qualification_level, approved_at, suspended_until, online,"
                + " terms_version, service_areas FROM errand_rider_profile WHERE account_id = ?", bytes(rider));
        assertThat(row.get("qualification_level")).isEqualTo("BASIC");
        assertThat(row.get("approved_at")).isNull();
        assertThat(row.get("online")).isEqualTo(Boolean.TRUE);
        assertThat(row.get("terms_version")).isEqualTo("terms-2026v1");
        assertThat(row.get("service_areas")).isEqualTo("东门,西区宿舍");

        assertThat(riderProfiles.findByRider(9999L, rider)).as("租户谓词在 SQL 里：他校读不到这份档案").isEmpty();
        assertThat(riderProfiles.findByRider(tenant, PublicId.random())).as("无档 riders 读出空").isEmpty();
        assertThat(riderProfiles.insert(RiderSelfService.enroll(rider, tenant, List.of("北门"),
                RiderSelfService.VehicleType.ON_FOOT, false, null, now)))
                .as("同一账号重复建档撞主键，返回 false 而不是覆盖").isFalse();
        assertThat(riderProfiles.findByRider(tenant, rider).orElseThrow().selfService().serviceAreas())
                .as("失败的重插不得改动原行").containsExactly("东门", "西区宿舍");
    }

    @Test
    @DisplayName("档案 CAS 派生态守卫：读到 PENDING 后管理员审批，旧判断写不进；ACTIVE 可写；停用后同理")
    void riderSelfServiceCasGuardsOnDerivedState() {
        long tenant = 9491L;
        PublicId rider = PublicId.random();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        assertThat(riderProfiles.insert(RiderSelfService.enroll(rider, tenant, List.of("东门"),
                null, false, null, now))).isTrue();

        // ① 状态守卫：档案未审批，按"可接单"期望写自助半区必须输。
        assertThat(riderProfiles.compareAndSet(selfService(rider, tenant, List.of("南门"), 2L),
                RiderProfile.State.ACTIVE, 1L, now)).as("未审批档案不能按 ACTIVE 判断写入").isFalse();

        // ② 平台侧审批（端口无此写法，JDBC 模拟管理员动作；version 不动，隔离出纯状态守卫）。
        jdbc.update("UPDATE errand_rider_profile SET approved_at = ? WHERE account_id = ?", utc(now), bytes(rider));

        assertThat(riderProfiles.compareAndSet(selfService(rider, tenant, List.of("南门"), 2L),
                RiderProfile.State.PENDING, 1L, now))
                .as("版本仍匹配，但档案已审批：陈旧的 PENDING 判断写不进").isFalse();
        assertThat(riderProfiles.compareAndSet(selfService(rider, tenant, List.of("南门"), 2L),
                RiderProfile.State.ACTIVE, 1L, now))
                .as("审批后的 ACTIVE 判断可以写入").isTrue();
        RiderProfile afterActive = riderProfiles.findByRider(tenant, rider).orElseThrow();
        assertThat(afterActive.version()).isEqualTo(2L);
        assertThat(afterActive.selfService().serviceAreas()).containsExactly("南门");
        assertThat(afterActive.qualification().approvedAt()).as("自助 CAS 不碰平台半区").isNotNull();

        // ③ 停用守卫：平台停用（有截止时刻），ACTIVE 判断写不进、SUSPENDED 判断可写。
        Instant suspendedUntil = now.plusSeconds(3600);
        jdbc.update("UPDATE errand_rider_profile SET suspended_until = ? WHERE account_id = ?",
                utc(suspendedUntil), bytes(rider));
        assertThat(riderProfiles.compareAndSet(selfService(rider, tenant, List.of("北门"), 3L),
                RiderProfile.State.ACTIVE, 2L, now)).as("停用期内按 ACTIVE 判断写入必须输").isFalse();
        assertThat(riderProfiles.compareAndSet(selfService(rider, tenant, List.of("北门"), 3L),
                RiderProfile.State.SUSPENDED, 2L, now))
                .as("按停用判断写入与库中事实一致，放行").isTrue();

        // ④ 版本守卫：写入侧版本连续（next = 期望 + 1），但库中版本已进一格 → 输。
        assertThat(riderProfiles.compareAndSet(selfService(rider, tenant, List.of("西门"), 3L),
                RiderProfile.State.SUSPENDED, 2L, now)).as("期望版本 2 与库中 3 不符").isFalse();
    }

    @Test
    @DisplayName("并发自助改档：同版本八写恰有一赢，行版本只进一格，赢家的自助字段整组生效")
    void concurrentSelfServiceCasHasExactlyOneWinner() throws Exception {
        long tenant = 9501L;
        PublicId rider = PublicId.random();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        assertThat(riderProfiles.insert(RiderSelfService.enroll(rider, tenant, List.of("东门"),
                null, false, null, now))).isTrue();
        jdbc.update("UPDATE errand_rider_profile SET approved_at = ? WHERE account_id = ?", utc(now), bytes(rider));

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger();
        List<String> payloads = IntStream.range(0, threads).mapToObj(index -> "区域-" + index).toList();
        List<? extends java.util.concurrent.Future<?>> futures = IntStream.range(0, threads)
                .mapToObj(index -> pool.submit(() -> {
                    await(start);
                    boolean won = riderProfiles.compareAndSet(
                            selfService(rider, tenant, List.of(payloads.get(index)), 2L),
                            RiderProfile.State.ACTIVE, 1L, now);
                    if (won) {
                        winners.incrementAndGet();
                    }
                }))
                .toList();
        start.countDown();
        for (var future : futures) {
            future.get(30, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        assertThat(winners.get()).as("行级 CAS：同版本并发写恰好一个赢家").isEqualTo(1);
        RiderProfile finalProfile = riderProfiles.findByRider(tenant, rider).orElseThrow();
        assertThat(finalProfile.version()).as("版本只进一格，绝不叠加").isEqualTo(2L);
        assertThat(finalProfile.selfService().serviceAreas())
                .as("整组替换：最终值是赢家提交的那一组，不是几路写入的拼盘")
                .containsAnyOf("区域-0", "区域-1", "区域-2", "区域-3", "区域-4", "区域-5", "区域-6", "区域-7")
                .hasSize(1);
    }

    // ------------------------------------------------------------------ 骑手材料

    @Test
    @DisplayName("骑手材料：同类型唯一一行、撤回不删行、重投整行替换；他校不可见；陈旧 CAS 输")
    void riderDocumentLifecycleKeepsOneRowPerType() {
        long tenant = 9511L;
        PublicId rider = PublicId.random();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        PublicId studentCard = PublicId.random();
        PublicId healthCode = PublicId.random();

        assertThat(riderDocuments.insert(RiderDocument.submit(rider, tenant,
                RiderDocument.Type.STUDENT_CARD, studentCard, now))).isTrue();
        assertThat(riderDocuments.insert(RiderDocument.submit(rider, tenant,
                RiderDocument.Type.HEALTH_CODE, healthCode, now))).isTrue();

        // 同类型重复提交：PK (account_id, doc_type) 挡下，返回 false 且行不被覆盖。
        assertThat(riderDocuments.insert(RiderDocument.submit(rider, tenant,
                RiderDocument.Type.STUDENT_CARD, PublicId.random(), now)))
                .as("同类型已有当前记录，重复提交返回 false").isFalse();
        assertThat(riderDocuments.find(tenant, rider, RiderDocument.Type.STUDENT_CARD).orElseThrow().mediaId())
                .isEqualTo(studentCard);

        // 他校视角读不到；未提交的类型读出空。
        assertThat(riderDocuments.find(9599L, rider, RiderDocument.Type.STUDENT_CARD)).isEmpty();
        assertThat(riderDocuments.find(tenant, rider, RiderDocument.Type.ID_CARD)).isEmpty();

        // 列表按 doc_type 排序（HEALTH_CODE < STUDENT_CARD），与提交顺序无关。
        List<RiderDocument> all = riderDocuments.findByRider(tenant, rider);
        assertThat(all).extracting(RiderDocument::type)
                .containsExactly(RiderDocument.Type.HEALTH_CODE, RiderDocument.Type.STUDENT_CARD);
        assertThat(all).allMatch(RiderDocument::submitted);

        // 撤回不删行：状态推到 WITHDRAWN、撤回时刻落列，媒体引用与提交时刻保留。
        RiderDocument beforeWithdraw = riderDocuments.find(tenant, rider, RiderDocument.Type.STUDENT_CARD)
                .orElseThrow();
        RiderDocument withdrawn = beforeWithdraw.withdraw(now.plusSeconds(10));
        assertThat(riderDocuments.compareAndSet(withdrawn, 1L)).isTrue();
        RiderDocument afterWithdraw = riderDocuments.find(tenant, rider, RiderDocument.Type.STUDENT_CARD)
                .orElseThrow();
        assertThat(afterWithdraw.state()).isEqualTo(RiderDocument.State.WITHDRAWN);
        assertThat(afterWithdraw.withdrawnAt()).isNotNull();
        assertThat(afterWithdraw.mediaId()).as("撤回保留原媒体引用，历史事实不断").isEqualTo(studentCard);
        assertThat(afterWithdraw.submittedAt()).isEqualTo(beforeWithdraw.submittedAt());

        // 重投：同类型换一份材料是整行替换（不是第二行），回到 SUBMITTED 且撤回时刻清空。
        PublicId replacement = PublicId.random();
        RiderDocument resubmitted = afterWithdraw.resubmit(replacement, now.plusSeconds(20));
        assertThat(riderDocuments.compareAndSet(resubmitted, 2L)).isTrue();
        RiderDocument afterResubmit = riderDocuments.find(tenant, rider, RiderDocument.Type.STUDENT_CARD)
                .orElseThrow();
        assertThat(afterResubmit.state()).isEqualTo(RiderDocument.State.SUBMITTED);
        assertThat(afterResubmit.mediaId()).isEqualTo(replacement);
        assertThat(afterResubmit.withdrawnAt()).isNull();

        // 陈旧版本重放重投 CAS 必须输；两轮生命周期下来仍只有两行。
        assertThat(riderDocuments.compareAndSet(resubmitted, 2L)).as("版本已进到 3，重放必输").isFalse();
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM errand_rider_document WHERE account_id = ?",
                Integer.class, bytes(rider));
        assertThat(rows).as("撤回与重投都不新增行：同类型永远一行当前记录").isEqualTo(2);
    }

    // ------------------------------------------------------------------ 骑手驳回 / 重新审核（P0-1 真库）

    @Test
    @DisplayName("骑手驳回 CAS：待审可驳回并落 denied_*、版本进格；重复驳回输；补件 clearDenial 回待审；已审批档案不可驳回")
    void riderDenialCasGuardsAndReAudit() {
        long tenant = 9521L;
        PublicId rider = PublicId.random();
        PublicId admin = PublicId.random();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        assertThat(riderProfiles.insert(RiderSelfService.enroll(rider, tenant, List.of("东门"),
                null, false, null, now))).isTrue();

        RiderProfile pending = riderProfiles.findByRider(tenant, rider).orElseThrow();
        assertThat(pending.stateAt(now)).isEqualTo(RiderProfile.State.PENDING);

        // ① 待审档案：setDenial 谓词 approved_at IS NULL AND denied_at IS NULL；平台半区写。
        assertThat(riderProfiles.setDenial(tenant, rider, admin, "证件照片不清晰", now, pending.version()))
                .as("待审档案可驳回").isTrue();
        RiderProfile denied = riderProfiles.findByRider(tenant, rider).orElseThrow();
        assertThat(denied.stateAt(now)).isEqualTo(RiderProfile.State.DENIED);
        assertThat(denied.qualification().deniedAt()).isNotNull();
        assertThat(denied.qualification().deniedReason()).isEqualTo("证件照片不清晰");
        assertThat(denied.qualification().deniedBy()).isEqualTo(admin);
        assertThat(denied.version()).as("驳回是平台半区一次写，版本进一格").isEqualTo(2L);

        // ② 重复驳回：denied_at 已非空 → 谓词失败，且不覆盖驳回人/原因。
        assertThat(riderProfiles.setDenial(tenant, rider, PublicId.random(), "二次驳回", now, denied.version()))
                .as("已驳回档案重复驳回必须输").isFalse();
        RiderProfile stillDenied = riderProfiles.findByRider(tenant, rider).orElseThrow();
        assertThat(stillDenied.qualification().deniedReason()).isEqualTo("证件照片不清晰");
        assertThat(stillDenied.qualification().deniedBy()).isEqualTo(admin);
        assertThat(stillDenied.version()).isEqualTo(2L);

        // ③ 补件重新审核：clearDenial 谓词 denied_at IS NOT NULL，清回 PENDING。
        assertThat(riderProfiles.clearDenial(tenant, rider, now, stillDenied.version()))
                .as("补件清除驳回回待审").isTrue();
        RiderProfile reaudited = riderProfiles.findByRider(tenant, rider).orElseThrow();
        assertThat(reaudited.stateAt(now)).isEqualTo(RiderProfile.State.PENDING);
        assertThat(reaudited.qualification().deniedAt()).isNull();
        assertThat(reaudited.qualification().deniedReason()).isNull();
        assertThat(reaudited.qualification().deniedBy()).isNull();
        assertThat(reaudited.version()).isEqualTo(3L);

        // ④ 已审批档案不可驳回：另一骑手先审批，再 setDenial 必须输（谓词 approved_at IS NULL 失效）。
        long tenant2 = 9522L;
        PublicId approvedRider = PublicId.random();
        assertThat(riderProfiles.insert(RiderSelfService.enroll(approvedRider, tenant2, List.of("南门"),
                null, false, null, now))).isTrue();
        RiderProfile fresh = riderProfiles.findByRider(tenant2, approvedRider).orElseThrow();
        jdbc.update("UPDATE errand_rider_profile SET approved_at = ? WHERE account_id = ?",
                utc(now), bytes(approvedRider));
        assertThat(riderProfiles.setDenial(tenant2, approvedRider, admin, "审批后驳回", now, fresh.version()))
                .as("已审批档案不可驳回（应走停用而非驳回）").isFalse();
        RiderProfile notDenied = riderProfiles.findByRider(tenant2, approvedRider).orElseThrow();
        assertThat(notDenied.qualification().deniedAt()).as("审批后驳回不得落库").isNull();
        assertThat(notDenied.qualification().approvedAt()).isNotNull();
    }

    @Test
    @DisplayName("考试尝试在 MySQL 持久化题版与作答：旧通过时间有效，首次通过事实不可被重考覆盖")
    void riderTrainingAttemptPersistsAndPreservesLegacyPass() {
        long tenant = 9531L;
        PublicId rider = PublicId.random();
        Instant firstAttemptAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        assertThat(riderProfiles.insert(RiderSelfService.enroll(rider, tenant, List.of("东门"),
                null, false, null, firstAttemptAt))).isTrue();

        String failedAnswers = "{\"rider-training-v1-q01\":3}";
        assertThat(riderProfiles.recordTrainingAttempt(tenant, rider, "rider-training-v1", 75,
                failedAnswers, firstAttemptAt, false)).isEmpty();
        assertThat(riderProfiles.findTrainingPassedAt(tenant, rider)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT training_exam_score FROM errand_rider_profile WHERE account_id = ?",
                Integer.class, bytes(rider))).isEqualTo(75);
        assertThat(jdbc.queryForObject("SELECT CAST(training_exam_answers_json AS CHAR)"
                        + " FROM errand_rider_profile WHERE account_id = ?", String.class, bytes(rider)))
                .contains("\"rider-training-v1-q01\": 3");

        Instant passedAt = firstAttemptAt.plusSeconds(30);
        String passingAnswers = "{\"rider-training-v1-q01\":1}";
        assertThat(riderProfiles.recordTrainingAttempt(tenant, rider, "rider-training-v1", 80,
                passingAnswers, passedAt, true)).contains(passedAt);
        assertThat(riderProfiles.findTrainingPassedAt(tenant, rider)).contains(passedAt);

        // 首次通过后，较低的重考成绩不能清除准入时间或覆盖通过凭据。
        assertThat(riderProfiles.recordTrainingAttempt(tenant, rider, "rider-training-v1", 60,
                failedAnswers, passedAt.plusSeconds(30), false)).contains(passedAt);
        assertThat(jdbc.queryForObject("SELECT training_exam_score FROM errand_rider_profile WHERE account_id = ?",
                Integer.class, bytes(rider))).isEqualTo(80);
        assertThat(jdbc.queryForObject("SELECT CAST(training_exam_answers_json AS CHAR)"
                        + " FROM errand_rider_profile WHERE account_id = ?", String.class, bytes(rider)))
                .contains("\"rider-training-v1-q01\": 1");

        // 旧数据只有 training_passed_at；没有题版快照也仍是有效通过事实。
        PublicId legacyRider = PublicId.random();
        Instant legacyPassAt = firstAttemptAt.minusSeconds(86_400);
        assertThat(riderProfiles.insert(RiderSelfService.enroll(legacyRider, tenant, List.of("西门"),
                null, false, null, firstAttemptAt))).isTrue();
        jdbc.update("UPDATE errand_rider_profile SET training_passed_at = ? WHERE account_id = ? AND tenant_id = ?",
                utc(legacyPassAt), bytes(legacyRider), tenant);
        assertThat(riderProfiles.findTrainingPassedAt(tenant, legacyRider)).contains(legacyPassAt);
        assertThat(jdbc.queryForObject("SELECT training_exam_version FROM errand_rider_profile WHERE account_id = ?",
                String.class, bytes(legacyRider))).isNull();
        assertThat(riderProfiles.findTrainingPassedAt(tenant + 1, legacyRider)).isEmpty();
    }

    @Test
    @DisplayName("首次考试服务在 MySQL 建最小待审档案并落判分，不代替材料与条款同意")
    void firstTrainingAttemptCreatesMinimalProfileInMySql() {
        long tenant = 9532L;
        PublicId rider = PublicId.random();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var service = new RiderApplicationService(riderProfiles,
                mock(RiderDocumentRepository.class), mock(RiderEligibilityPort.class),
                mock(ErrandOrderRepository.class), mock(ErrandEvidenceMediaPort.class),
                mock(DomainEventPublisher.class), mock(OrderNumberGenerator.class),
                TimeProvider.mutable(now), "rider-terms-v1");
        ActiveTenant actor = new ActiveTenant(rider, tenant, tenant, ActorRole.STUDENT, 1L, null);
        var exam = service.trainingExamCatalog(actor);
        int[] correctOptions = {1, 1, 1, 1, 2, 1, 2, 1, 2, 2, 1, 1, 1, 2, 2, 1, 1, 2, 1, 1};
        List<RiderApplicationService.TrainingExamAnswer> answers = IntStream.range(0, 20)
                .mapToObj(index -> new RiderApplicationService.TrainingExamAnswer(exam.questionIds().get(index),
                        correctOptions[index]))
                .toList();

        assertThat(riderProfiles.findByRider(tenant, rider)).isEmpty();
        RiderApplicationService.TrainingExamResult result = service.submitTrainingExam(actor, exam.examVersion(),
                answers);

        assertThat(result.passed()).isTrue();
        assertThat(riderProfiles.findTrainingPassedAt(tenant, rider)).contains(now);
        RiderProfile created = riderProfiles.findByRider(tenant, rider).orElseThrow();
        assertThat(created.stateAt(now)).isEqualTo(RiderProfile.State.PENDING);
        assertThat(created.selfService().acceptedTermsVersion()).isNull();
        assertThat(created.selfService().serviceAreas()).isEmpty();
        assertThat(created.selfService().online()).isFalse();
        assertThat(created.qualification().level()).isEqualTo(RiderQualification.Level.BASIC);
        assertThat(created.qualification().approved()).isFalse();
    }

    // ------------------------------------------------------------------ 工具

    private record StateSpec(SecondhandListing.State state, long version) {
        private static StateSpec onSale() {
            return new StateSpec(SecondhandListing.State.ON_SALE, 1L);
        }

        private static StateSpec sold() {
            return new StateSpec(SecondhandListing.State.SOLD, 1L);
        }

        private static StateSpec custom(SecondhandListing.State state, long version) {
            return new StateSpec(state, version);
        }
    }

    /** 直建聚合（绕开 publish 的 ON_SALE 钉死），供"已售/指定版本"行使用；时间截微秒对齐 DATETIME(6)。 */
    private static SecondhandListing listing(PublicId id, long tenant, PublicId seller, StateSpec spec) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        return new SecondhandListing(id, tenant, seller, "真库IT商品", "真库 IT 描述正文",
                SecondhandListing.ConditionLevel.GOOD, Money.ofCnyMinor(1200), "books",
                List.of(PublicId.random()), SecondhandListing.ContactPolicy.DM_ONLY, false, spec.state(), 0L,
                now, now, spec.version(), null, null, null);
    }

    private static RiderSelfService selfService(PublicId rider, long tenant, List<String> areas, long version) {
        return new RiderSelfService(rider, tenant, areas, RiderSelfService.VehicleType.BICYCLE, false,
                "terms-2026v1", Instant.now().truncatedTo(ChronoUnit.MICROS), version);
    }

    private static List<String> ids(com.feige.v2.kernel.pagination.CursorPage<SecondhandListing> page) {
        return page.items().stream().map(item -> item.listingId().value()).toList();
    }

    private static String joinIds(List<PublicId> media) {
        return String.join(",", media.stream().map(PublicId::value).toList());
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    private static java.time.LocalDateTime utc(Instant instant) {
        return java.time.LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    private static byte[] bytes(PublicId id) {
        UUID uuid = id.uuid();
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putLong(uuid.getMostSignificantBits());
        buffer.putLong(uuid.getLeastSignificantBits());
        return buffer.array();
    }
}
