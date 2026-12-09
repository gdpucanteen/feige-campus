package com.feige.v2.bootstrap.load;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;

import com.feige.v2.bootstrap.e2e.V2EndToEndFixture;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;

class V2SecondhandReadCapacityIT extends V2EndToEndFixture {
    private static final String LISTINGS = "/api/v2/secondhand/listings";
    private static final String ORDERS = "/api/v2/secondhand/orders";

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, Map.of("spring.datasource.hikari.maximum-pool-size", "32"));
        props.add("spring.datasource.url", MYSQL::getJdbcUrl);
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @Test
    void measuresMarketplaceReadsAtAFixedArrivalRate() throws Exception {
        seedSchool(SCHOOL_A, "二手容量测试学校");
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "二手只读容量测试", codes);
        var seller = registerAndLogin(SCHOOL_A);
        var originalBuyer = registerAndLogin(SCHOOL_A);
        submitAndApproveVerification(seller, admin, codes);
        submitAndApproveVerification(originalBuyer, admin, codes);

        var published = seller.post(LISTINGS, body().put("title", "Capacity sample textbook")
                .put("description", "合成教材，校内自提").put("conditionLevel", "GOOD")
                .put("priceAmountMinor", 2500).put("currency", "CNY").put("category", "图书"));
        assertThat(published.status()).as("%s", published.body()).isEqualTo(201);
        String listingId = published.body().required("id").asText();
        String details = LISTINGS + "/" + listingId;
        String quote = ORDERS + "/quote?listingId=" + listingId;
        int volume = Integer.getInteger("v2.load.secondhand.rows", 100);
        assertThat(volume).isBetween(20, 10_000);
        int rps = Integer.getInteger("v2.load.secondhand.rps", 10);
        Duration duration = Duration.parse(System.getProperty("v2.load.secondhand.duration", "PT5S"));
        int offeredRequests = offeredRequestCount(rps, duration);
        assertThat(offeredRequests).as("mixed run must include reads and writes").isGreaterThanOrEqualTo(10);
        int expectedOrders = mixedWriteCount(offeredRequests);
        assertThat(volume).as("synthetic rows must cover each planned unique order")
                .isGreaterThanOrEqualTo(expectedOrders + 1);
        List<Session> orderBuyers = registerVerifiedBuyers(expectedOrders, admin, codes);
        List<String> orderListingIds = seedMoreListings(seller, listingId, volume - 1);
        Session buyer = originalBuyer.refresh();
        jdbc.queryForList("ANALYZE TABLE secondhand_listing");
        var pricePlan = jdbc.queryForObject("""
                EXPLAIN FORMAT=JSON SELECT id, title, price_minor FROM secondhand_listing
                WHERE tenant_id = ? AND state = 'ON_SALE' AND anonymous = FALSE AND deleted_at IS NULL
                    AND (LOWER(title) LIKE '%textbook%' OR LOWER(category) LIKE '%textbook%')
                ORDER BY price_minor, id LIMIT 21
                """, String.class, seller.tenantId);
        assertThat(pricePlan).as("price ordering query plan").doesNotContain("\"using_filesort\": true");
        assertThat(pricePlan).contains("idx_sh_listing_browse_price");
        var firstPage = buyer.get(LISTINGS + "?limit=20");
        assertThat(firstPage.status()).as("%s", firstPage.body()).isEqualTo(200);
        assertThat(firstPage.body().required("items").size()).isEqualTo(20);
        assertThat(buyer.get(details).body().required("id").asText()).isEqualTo(listingId);
        assertThat(buyer.get(quote).body().required("quoteFingerprint").isString()).isTrue();

        var load = new V2OpenLoopLoadHarness();
        V2OpenLoopLoadHarness.Call traffic = index -> switch (index % 10) {
            case 0, 1 -> placeOrder(orderBuyers.get(mixedWriteIndex(index)),
                    orderListingIds.get(mixedWriteIndex(index))).status();
            case 2, 3, 4, 5 -> buyer.get(LISTINGS + "?limit=20").status();
            case 6, 7 -> buyer.get(LISTINGS + "?limit=20&keyword=textbook&sort=PRICE_ASC").status();
            case 8 -> buyer.get(details).status();
            default -> buyer.get(quote).status();
        };
        for (int index = 0; index < 25; index++) {
            int status = switch (index % 10) {
                case 0, 1, 2, 3 -> buyer.get(LISTINGS + "?limit=20").status();
                case 4, 5 -> buyer.get(LISTINGS + "?limit=20&keyword=textbook&sort=PRICE_ASC").status();
                case 6, 7 -> buyer.get(details).status();
                default -> buyer.get(quote).status();
            };
            assertThat(status).isEqualTo(200);
        }
        long ordersBeforeLoad = jdbc.queryForObject(
                "SELECT COUNT(*) FROM secondhand_order WHERE tenant_id = ?", Long.class, SCHOOL_A);
        long reservationsBeforeLoad = countReservations(SCHOOL_A);
        long availableBeforeLoad = availableStock(SCHOOL_A);
        var result = load.run("secondhand mixed reads/writes (list/filter/detail/quote/place 40/20/10/10/20)",
                rps, duration, 64, traffic);
        System.out.println("[secondhand-open-loop] " + result.summary());
        V2OpenLoopLoadHarness.appendToReport(result, "Local single application, Docker MySQL 8.4 and Redis 7.4; "
                + volume + " synthetic listings, Hikari pool 32, HTTP rate limiter disabled, local network");
        assertThat(result.offered()).isPositive();
        assertThat(result.dropped()).isZero();
        assertThat(result.timedOut()).isZero();
        assertThat(result.completed()).isEqualTo(result.offered());
        assertThat(result.outcomes()).containsExactlyEntriesOf(Map.of(
                "200", result.offered() - expectedOrders,
                "201", expectedOrders));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order WHERE tenant_id = ?",
                Long.class, SCHOOL_A) - ordersBeforeLoad).isEqualTo(expectedOrders);
        assertThat(countReservations(SCHOOL_A) - reservationsBeforeLoad).isEqualTo(expectedOrders);
        assertThat(activeReservationCount(SCHOOL_A)).isEqualTo(expectedOrders);
        assertThat(orphanedReservationCount(SCHOOL_A)).isZero();
        assertThat(availableStock(SCHOOL_A)).isEqualTo(availableBeforeLoad - expectedOrders);
    }

    private Response placeOrder(Session buyer, String listingId) {
        return buyer.post("/api/v2/secondhand/orders", body().put("listingId", listingId)
                .put("amountMinor", 2500).put("currency", "CNY"));
    }

    private List<Session> registerVerifiedBuyers(int count, Session admin, TotpCodes codes) {
        var buyers = new ArrayList<Session>(count);
        Session approver = admin;
        for (int index = 0; index < count; index++) {
            // Every approval uses a fresh TOTP window. Large fixtures can outlive the first access token.
            if (index > 0 && index % 10 == 0) approver = approver.refresh();
            Session orderBuyer = registerAndLogin(SCHOOL_A);
            submitAndApproveVerification(orderBuyer, approver, codes);
            buyers.add(orderBuyer);
        }
        return buyers.stream().map(Session::refresh).toList();
    }

    private List<String> seedMoreListings(Session seller, String sourceId, int count) {
        // Listing description uses the listing ID as encryption context, so synthetic rows leave it empty.
        var listingIds = IntStream.range(0, count).mapToObj(index -> PublicId.random().value()).toList();
        var rows = IntStream.range(0, count).mapToObj(index -> new Object[] {listingIds.get(index),
                seller.tenantId, seller.accountId, "Capacity textbook " + index, 2500}).toList();
        int[] inserted = jdbc.batchUpdate("""
                INSERT INTO secondhand_listing(id, tenant_id, seller_id, title, price_minor, category,
                    state, anonymous, created_at, updated_at)
                VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), ?, ?, '图书', 'ON_SALE', FALSE,
                    UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, rows);
        assertThat(Arrays.stream(inserted).sum()).isEqualTo(count);
        int stock = jdbc.update("""
                INSERT INTO secondhand_listing_stock(listing_id, tenant_id, available, updated_at)
                SELECT id, tenant_id, 1, UTC_TIMESTAMP(6) FROM secondhand_listing
                WHERE tenant_id = ? AND id <> UUID_TO_BIN(?)
                """, seller.tenantId, sourceId);
        assertThat(stock).isEqualTo(count);
        return listingIds;
    }

    private long countReservations(long tenantId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_listing_reservation WHERE tenant_id = ?",
                Long.class, tenantId);
    }

    private long activeReservationCount(long tenantId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM secondhand_listing_reservation
                WHERE tenant_id = ? AND state = 'ACTIVE'
                """, Long.class, tenantId);
    }

    private long orphanedReservationCount(long tenantId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM secondhand_listing_reservation reservation
                LEFT JOIN secondhand_order orders
                    ON orders.tenant_id = reservation.tenant_id AND orders.id = reservation.order_id
                WHERE reservation.tenant_id = ? AND orders.id IS NULL
                """, Long.class, tenantId);
    }

    private long availableStock(long tenantId) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(available), 0) FROM secondhand_listing_stock
                WHERE tenant_id = ?
                """, Long.class, tenantId);
    }

    private static int offeredRequestCount(int rps, Duration duration) {
        long nanos = duration.toNanos();
        return Math.toIntExact(Math.floorDiv(Math.multiplyExact(nanos, rps) + 999_999_999L, 1_000_000_000L));
    }

    private static int mixedWriteCount(int offered) {
        return offered / 10 * 2 + Math.min(offered % 10, 2);
    }

    private static int mixedWriteIndex(int requestIndex) {
        return requestIndex / 10 * 2 + requestIndex % 10;
    }
}
