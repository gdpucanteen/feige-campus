package com.feige.v2.bootstrap.load;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import com.feige.v2.bootstrap.e2e.V2EndToEndFixture;
import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandFulfillmentConfigService;
import com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigPayload;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * 性能基线（W8-2 第二层）：关键路径的 P50/P95/P99 与吞吐，落成可比对的数字。
 *
 * <p><b>口径先说死</b>，否则数字会被当成容量结论：闭环、单机、容器化 MySQL+Redis、
 * Docker Desktop on Windows、与测试台架同进程、JIT 只预热固定次数。它衡量的是
 * "同一份代码在同样环境里有没有变慢"，不是"生产能扛多少 QPS"。
 * 因此断言用的是<b>宽松的回归警戒线</b>（慢一个数量级才红），真实读数写进
 * {@code docs/architecture-v2/PERFORMANCE-BASELINE.md} 与 JSON 报告——
 * 把当前观测值钉成期望值，等于让一次正常的机器变慢变成门禁红灯。
 *
 * <p>报告需要显式开启：{@code -Dv2.load.report=<file>}（{@code scripts/v2/run-e2e-suite.mjs} 会带上）。
 */
@DisplayName("性能基线：读/写/缓存命中/登录与跑腿订单列表的分位数与吞吐")
class V2PerformanceBaselineIT extends V2EndToEndFixture {

    /** 本类与其它 E2E 共用 Testcontainers 数据库；使用专属租户隔离校园广场基线。 */
    private static final long ERRAND_LOAD_SCHOOL = 7388L;
    private static final String ERRAND_LOAD_MERCHANT_ID = MERCHANT_ID + "-errand-load";
    private static final int ERRAND_HISTORY_ROWS = Math.max(20,
            Integer.getInteger("v2.load.errandRows", 100));
    private static final boolean ERRAND_VALID_RIDER_SAMPLE =
            Boolean.getBoolean("v2.load.errand.riderOwnedHistory");
    private static final int ERRAND_REQUESTS = Integer.getInteger("v2.load.errandRequests", 1_000);
    private static final int ERRAND_CONCURRENCY = Math.max(1, Integer.getInteger("v2.load.errandConcurrency", 1));
    private static final boolean ERRAND_OPEN_LOOP_ENABLED = Boolean.getBoolean("v2.load.errand.openLoop");
    private static final int ERRAND_OPEN_LOOP_RPS = Integer.getInteger("v2.load.errand.openLoopRps", 50);
    private static final Duration ERRAND_OPEN_LOOP_DURATION = Duration.parse(
            System.getProperty("v2.load.errand.openLoopDuration", "PT10S"));
    private static final Duration ERRAND_OPEN_LOOP_AUTH_REFRESH_INTERVAL = Duration.parse(
            System.getProperty("v2.load.errand.authRefreshInterval", "PT8M"));
    private static final int ERRAND_OPEN_LOOP_MAX_IN_FLIGHT = Math.max(1,
            Integer.getInteger("v2.load.errand.openLoopMaxInFlight", 256));
    private static final SecureRandom ERRAND_ID_RANDOM = new SecureRandom();

    /** 环境口径，写进 JSON 报告：换环境测出的数字不能直接横向比。 */
    private static final String ENVIRONMENT = "closed-loop, single host, Docker Desktop (Windows) + "
            + "Testcontainers mysql:8.4 / redis:7.4-alpine, same JVM as the test harness, "
            + "warmup: read=25/write=0, hikari pool=32; 不是生产容量结论";

    private final List<V2LoadHarness.LoadResult> results = new ArrayList<>();
    private String validRiderOwnedErrandId;
    private Session validRiderSession;

    @org.springframework.beans.factory.annotation.Autowired
    private ErrandApplicationService errands;

    @Autowired
    private com.feige.v2.money.application.PaymentApplicationService payments;

    @Autowired
    private ErrandFulfillmentConfigService fulfillmentConfigs;

    @org.springframework.test.context.bean.override.mockito.MockitoBean(name = "paymentGatewayPort")
    private com.feige.v2.money.port.PaymentGatewayPort paymentGateway;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of(
                "feige.v2.payment.wechat.merchant-tenants[" + MERCHANT_ID + "]", String.valueOf(SCHOOL_A),
                "feige.v2.payment.wechat.tenant-merchants[" + SCHOOL_A + "]", MERCHANT_ID,
                "feige.v2.payment.wechat.merchant-tenants[" + ERRAND_LOAD_MERCHANT_ID + "]", String.valueOf(ERRAND_LOAD_SCHOOL),
                "feige.v2.payment.wechat.tenant-merchants[" + ERRAND_LOAD_SCHOOL + "]", ERRAND_LOAD_MERCHANT_ID,
                "spring.datasource.hikari.maximum-pool-size", "32"));
    }

    @Test
    @DisplayName("读路径与写路径的延迟分位数落在警戒线内，并写入基线报告")
    void recordsLatencyPercentiles() {
        Session author = registerAndLoginWithWechatPayer(ERRAND_LOAD_SCHOOL);
        String contentId = author.publishText("基线采样内容 " + randomHex(6));
        seedErrandOrders(author, ERRAND_HISTORY_ROWS);
        List<String> paidErrandSampleIds = createPaidErrandSearchSamples(author, 2);
        V2LoadHarness harness = new V2LoadHarness(25);

        // 1) 纯 HTTP + 过滤器链的下限：连业务都不进，用来把后面几行的"净成本"读出来
        report(harness.run("GET /actuator/health/readiness", 1, 200,
                iteration -> get("/actuator/health/readiness", null).status()));

        // 2) 内容详情：首轮未命中，其余全部命中真 Redis 缓存
        report(harness.run("GET /contents/{id} (cache hit)", 1, 200,
                iteration -> author.get("/api/v2/contents/" + contentId).status()));

        // 3) 列表：SQL 排序 + 游标编解码 + 视图映射
        report(harness.run("GET /contents?limit=20", 1, 200,
                iteration -> author.get("/api/v2/contents?limit=20").status()));

        // 4) 登录：BCrypt 校验是身份路径的成本大头，必须单列
        String phone = newPhone();
        register(phone, SCHOOL_A);
        report(harness.run("POST /auth/login (bcrypt)", 1, 50,
                iteration -> post("/api/v2/auth/login", null, newKey("login"), body()
                        .put("identifier", phone)
                        .put("credential", PASSWORD)
                        .put("deviceId", "dev-baseline")
                        .put("deviceFingerprint", "fp-baseline")
                        .put("captchaId", "it-perf-captcha-id-01")
                        .put("captchaCode", "0000")).status()));

        // 5) 写路径：发布一条动态（内容 + 事实投影 + outbox + 缓存写）
        report(harness.run("POST /contents", 1, 100,
                iteration -> post("/api/v2/contents", author.accessToken, newKey("perf"), body()
                        .put("kind", "POST")
                        .put("body", "基线写入 " + iteration + " " + randomHex(4))).status()));

        // 6) 吞吐：列表读 16 并发，看 rps 而不是单请求延迟
        report(harness.run("GET /contents?limit=20 @concurrency=16", 16, 200,
                iteration -> author.get("/api/v2/contents?limit=20").status()));

        String errandListPath = "/api/v2/errand/orders?role=PUBLISHER&limit=20";
        List<Map<String, Object>> errandPlan = jdbc.queryForList(
                "EXPLAIN FORMAT=JSON SELECT id FROM errand_order WHERE tenant_id=? AND requester_id=? "
                        + "ORDER BY id LIMIT 21", author.tenantId,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(PublicId.parse(author.accountId).uuid()));
        System.out.println("[errand-list-explain] " + errandPlan);
        List<Map<String, Object>> errandReadPlan = jdbc.queryForList(
                "EXPLAIN ANALYZE SELECT errand_order.*, errand_completion_fact.* FROM errand_order "
                        + "LEFT JOIN errand_completion_fact ON errand_completion_fact.order_id=errand_order.id "
                        + "WHERE errand_order.tenant_id=? AND errand_order.requester_id=? "
                        + "ORDER BY errand_order.id LIMIT 21", author.tenantId,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(PublicId.parse(author.accountId).uuid()));
        System.out.println("[errand-list-explain-analyze] " + errandReadPlan);
        List<Map<String, Object>> errandForcedPlan = jdbc.queryForList(
                "EXPLAIN ANALYZE SELECT errand_order.*, errand_completion_fact.* FROM errand_order "
                        + "FORCE INDEX (idx_errand_publisher_page) "
                        + "LEFT JOIN errand_completion_fact ON errand_completion_fact.order_id=errand_order.id "
                        + "WHERE errand_order.tenant_id=? AND errand_order.requester_id=? "
                        + "ORDER BY errand_order.id LIMIT 21", author.tenantId,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(PublicId.parse(author.accountId).uuid()));
        System.out.println("[errand-list-explain-analyze-force-publisher-index] " + errandForcedPlan);
        List<Map<String, Object>> errandRiderPlan = jdbc.queryForList(
                "EXPLAIN ANALYZE SELECT errand_order.*, errand_completion_fact.* FROM errand_order "
                        + "FORCE INDEX (idx_errand_rider_page) "
                        + "LEFT JOIN errand_completion_fact ON errand_completion_fact.order_id=errand_order.id "
                        + "WHERE errand_order.tenant_id=? AND errand_order.rider_id=? "
                        + "ORDER BY errand_order.id LIMIT 21", author.tenantId,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(PublicId.parse(author.accountId).uuid()));
        System.out.println("[errand-rider-list-explain-analyze-force-index] " + errandRiderPlan);
        Response firstErrandPage = author.get(errandListPath);
        assertThat(firstErrandPage.status()).as("跑腿本人订单列表应可从真实 HTTP 读取").isEqualTo(200);
        assertThat(firstErrandPage.body().path("items").size())
                .as("%s 条样本下返回首屏 20 条", ERRAND_HISTORY_ROWS)
                .isEqualTo(20);
        String errandScenario = "GET /api/v2/errand/orders?limit=20 (self; "
                + ERRAND_HISTORY_ROWS + " rows, concurrency=" + ERRAND_CONCURRENCY + ")";
        report(harness.run(errandScenario, ERRAND_CONCURRENCY, ERRAND_REQUESTS,
                iteration -> author.get(errandListPath).status()));

        String riderErrandListPath = "/api/v2/errand/orders?role=RIDER&limit=20";
        Response emptyRiderPage = author.get(riderErrandListPath);
        assertThat(emptyRiderPage.status()).as("百千行 publisher 历史下骑手本人列表应正常返回").isEqualTo(200);
        int expectedRiderRows = 0;
        assertThat(emptyRiderPage.body().path("items").size())
                .as("发布者会话不得读取 RIDER 本人列表；批量 UNPAID 历史不得伪装成骑手订单")
                .isEqualTo(expectedRiderRows);
        if (ERRAND_VALID_RIDER_SAMPLE) {
            Response riderOwnPage = validRiderSession.get(riderErrandListPath);
            assertThat(riderOwnPage.status()).isEqualTo(200);
            assertThat(ids(riderOwnPage.body())).contains(validRiderOwnedErrandId);
        }
        String riderErrandScenario = "GET /api/v2/errand/orders?role=RIDER&limit=20 ("
                + (ERRAND_VALID_RIDER_SAMPLE ? "one-valid-rider-order" : "empty") + "; "
                + ERRAND_HISTORY_ROWS + " history rows, concurrency=" + ERRAND_CONCURRENCY + ")";
        report(harness.run(riderErrandScenario, ERRAND_CONCURRENCY, ERRAND_REQUESTS,
                iteration -> author.get(riderErrandListPath).status()));

        String errandOpenPoolPath = "/api/v2/errand/orders/open?limit=20";
        String errandSearchPath = "/api/v2/errand/orders/search?q=性能样本&limit=20";
        Response openPool = author.get(errandOpenPoolPath);
        assertThat(openPool.status()).as("校园广场列表 HTTP").isEqualTo(200);
        assertThat(ids(openPool.body())).as("真实支付回执后的有效 PAID 样本必须命中广场")
                .containsAll(paidErrandSampleIds);
        String openPoolScenario = "GET /api/v2/errand/orders/open?limit=20 (paid-hit " + paidErrandSampleIds.size() + "; "
                + ERRAND_HISTORY_ROWS + " unpaid history rows, concurrency=" + ERRAND_CONCURRENCY + ")";
        report(harness.run(openPoolScenario, ERRAND_CONCURRENCY, ERRAND_REQUESTS,
                iteration -> author.get(errandOpenPoolPath).status()));
        Response search = author.get(errandSearchPath);
        assertThat(search.status()).as("校园候选关键词搜索 HTTP").isEqualTo(200);
        assertThat(ids(search.body())).as("有效 PAID 样本必须命中关键词搜索")
                .containsAll(paidErrandSampleIds);
        String searchScenario = "GET /api/v2/errand/orders/search?q=性能样本&limit=20 (paid-hit " + paidErrandSampleIds.size() + "; "
                + ERRAND_HISTORY_ROWS + " unpaid history rows, concurrency=" + ERRAND_CONCURRENCY + ")";
        report(harness.run(searchScenario, ERRAND_CONCURRENCY, ERRAND_REQUESTS,
                iteration -> author.get(errandSearchPath).status()));

        List<Map<String, Object>> openPoolPlan = jdbc.queryForList(
                "EXPLAIN ANALYZE SELECT errand_order.*, errand_completion_fact.* FROM errand_order "
                        + "LEFT JOIN errand_completion_fact ON errand_completion_fact.order_id=errand_order.id "
                        + "WHERE errand_order.tenant_id=? AND errand_order.order_state='PAID' "
                        + "AND errand_order.rider_id IS NULL ORDER BY errand_order.id LIMIT 21",
                author.tenantId);
        System.out.println("[errand-open-pool-explain-analyze] " + openPoolPlan);
        List<Map<String, Object>> searchPlan = jdbc.queryForList(
                "EXPLAIN ANALYZE SELECT errand_order.*, errand_completion_fact.* FROM errand_order "
                        + "LEFT JOIN errand_completion_fact ON errand_completion_fact.order_id=errand_order.id "
                        + "WHERE errand_order.tenant_id=? AND errand_order.order_state IN "
                        + "('PAID','ACCEPTED','PICKED_UP','DELIVERED_AWAITING_CONFIRMATION') "
                + "AND (LOWER(errand_order.pickup_point) LIKE '%性能样本%' "
                + "OR LOWER(errand_order.item_description) LIKE '%性能样本%') "
                        + "ORDER BY errand_order.id LIMIT 21",
                author.tenantId);
        System.out.println("[errand-search-explain-analyze] " + searchPlan);
        if (ERRAND_OPEN_LOOP_ENABLED) {
            String role = System.getProperty("v2.load.errand.openLoopRole", "PUBLISHER")
                    .trim().toUpperCase(java.util.Locale.ROOT);
            Session loadSubject = switch (role) {
                case "PUBLISHER", "MIXED_80_15_5" -> author;
                case "RIDER" -> {
                    if (validRiderSession == null) {
                        throw new IllegalStateException("RIDER 开环必须设置 -Dv2.load.errand.riderOwnedHistory=true，建立合法已接订单和骑手会话");
                    }
                    yield validRiderSession;
                }
                default -> throw new IllegalArgumentException("open-loop role must be PUBLISHER or RIDER");
            };
            String openLoopPath = switch (role) {
                case "PUBLISHER" -> errandListPath;
                case "RIDER" -> riderErrandListPath;
                case "MIXED_80_15_5" -> errandListPath;
                default -> throw new IllegalArgumentException("open-loop role must be PUBLISHER, RIDER, or MIXED_80_15_5");
            };
            boolean mixedErrandReads = "MIXED_80_15_5".equals(role);
            AtomicInteger publisherListRequests = new AtomicInteger();
            AtomicInteger riderListRequests = new AtomicInteger();
            AtomicInteger openPlazaRequests = new AtomicInteger();
            AtomicInteger searchRequests = new AtomicInteger();
            java.util.EnumMap<V2OpenLoopLoadHarness.ErrandReadActor, LoadAuthState> authStates =
                    new java.util.EnumMap<>(V2OpenLoopLoadHarness.ErrandReadActor.class);
            if (mixedErrandReads) {
                if (validRiderSession == null) {
                    throw new IllegalStateException("MIXED_80_15_5 开环必须设置 -Dv2.load.errand.riderOwnedHistory=true，建立合法已接订单和骑手会话");
                }
                authStates.put(V2OpenLoopLoadHarness.ErrandReadActor.PUBLISHER, new LoadAuthState(author));
                authStates.put(V2OpenLoopLoadHarness.ErrandReadActor.RIDER, new LoadAuthState(validRiderSession));
            } else {
                V2OpenLoopLoadHarness.ErrandReadActor actor = "RIDER".equals(role)
                        ? V2OpenLoopLoadHarness.ErrandReadActor.RIDER
                        : V2OpenLoopLoadHarness.ErrandReadActor.PUBLISHER;
                authStates.put(actor, new LoadAuthState(loadSubject));
            }
            AtomicReference<Throwable> refreshFailure = new AtomicReference<>();
            ScheduledExecutorService tokenRefresher = Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "errand-load-token-refresher");
                thread.setDaemon(true);
                return thread;
            });
            List<ScheduledFuture<?>> scheduledRefreshes = new ArrayList<>();
            authStates.forEach((actor, state) -> scheduledRefreshes.add(tokenRefresher.scheduleAtFixedRate(() -> {
                        try {
                            rotateLoadAuth(actor, state);
                        } catch (Throwable failure) {
                            refreshFailure.compareAndSet(null, failure);
                        }
                    }, ERRAND_OPEN_LOOP_AUTH_REFRESH_INTERVAL.toMillis(),
                    ERRAND_OPEN_LOOP_AUTH_REFRESH_INTERVAL.toMillis(), TimeUnit.MILLISECONDS)));
            V2OpenLoopLoadHarness.Result openLoop;
            try {
                openLoop = new V2OpenLoopLoadHarness().run(
                        mixedErrandReads
                                ? "GET errand reads (publisher-list/rider-list 40/40, plaza/search 15/5; open-loop)"
                                : "GET /api/v2/errand/orders?role=" + role + "&limit=20 (open-loop)",
                        ERRAND_OPEN_LOOP_RPS, ERRAND_OPEN_LOOP_DURATION, ERRAND_OPEN_LOOP_MAX_IN_FLIGHT,
                        iteration -> {
                            V2OpenLoopLoadHarness.ErrandReadRoute route = mixedErrandReads
                                    ? V2OpenLoopLoadHarness.errandReadRouteFor(iteration)
                                    : V2OpenLoopLoadHarness.ErrandReadRoute.SELF_LIST;
                            V2OpenLoopLoadHarness.ErrandReadActor actor = route
                                    == V2OpenLoopLoadHarness.ErrandReadRoute.SELF_LIST
                                    ? (mixedErrandReads
                                            ? V2OpenLoopLoadHarness.errandReadActorFor(iteration)
                                            : authStates.keySet().iterator().next())
                                    : authStates.containsKey(V2OpenLoopLoadHarness.ErrandReadActor.PUBLISHER)
                                            ? V2OpenLoopLoadHarness.ErrandReadActor.PUBLISHER
                                            : authStates.keySet().iterator().next();
                            LoadAuthState auth = authStates.get(actor);
                            auth.tokenRotationLock.readLock().lock();
                            try {
                                String requestPath = openLoopPath;
                                if (mixedErrandReads) {
                                    requestPath = switch (route) {
                                        case SELF_LIST -> {
                                            if (actor == V2OpenLoopLoadHarness.ErrandReadActor.PUBLISHER) {
                                                publisherListRequests.incrementAndGet();
                                            } else {
                                                riderListRequests.incrementAndGet();
                                            }
                                            yield errandListPath;
                                        }
                                        case OPEN_PLAZA -> {
                                            openPlazaRequests.incrementAndGet();
                                            yield errandOpenPoolPath;
                                        }
                                        case SEARCH -> {
                                            searchRequests.incrementAndGet();
                                            yield errandSearchPath;
                                        }
                                    };
                                    if (route == V2OpenLoopLoadHarness.ErrandReadRoute.SELF_LIST
                                            && actor == V2OpenLoopLoadHarness.ErrandReadActor.RIDER) {
                                        requestPath = riderErrandListPath;
                                    }
                                }
                                Response response = get(requestPath, auth.accessToken.get());
                                if (response.status() != 200) {
                                    System.out.println("[errand-open-loop-non-200] iteration=" + iteration
                                            + " status=" + response.status() + " code=" + response.body().path("code")
                                            + " actor=" + actor + " tokenGeneration=" + auth.tokenGeneration.get());
                                }
                                return response.status();
                            } finally {
                                auth.tokenRotationLock.readLock().unlock();
                            }
                        });
            } finally {
                scheduledRefreshes.forEach(future -> future.cancel(true));
                tokenRefresher.shutdownNow();
            }
            assertThat(refreshFailure.get()).as("open-loop 认证令牌应在到期前成功轮换")
                    .isNull();
            System.out.println("[errand-open-loop] " + openLoop.summary());
            V2OpenLoopLoadHarness.appendToReport(openLoop,
                    ENVIRONMENT + "; 固定到达率; role=" + role + "; historyRows=" + ERRAND_HISTORY_ROWS);
            assertThat(openLoop.completed() + openLoop.dropped()).isEqualTo(openLoop.offered());
            assertThat(openLoop.dropped()).as("open-loop 客户端不得静默丢弃计划到达").isZero();
            assertThat(openLoop.outcomes()).as("open-loop 认证和业务响应必须全部成功").containsOnlyKeys("200");
            assertThat(openLoop.outcomes().getOrDefault("200", 0))
                    .as("open-loop 每个完成请求均应 HTTP 200")
                    .isEqualTo(openLoop.offered());
            if (mixedErrandReads) {
                int expectedPublisherList = 0;
                int expectedRiderList = 0;
                int expectedOpenPlaza = 0;
                int expectedSearch = 0;
                for (int iteration = 0; iteration < openLoop.offered(); iteration++) {
                    switch (V2OpenLoopLoadHarness.errandReadRouteFor(iteration)) {
                        case SELF_LIST -> {
                            if (V2OpenLoopLoadHarness.errandReadActorFor(iteration)
                                    == V2OpenLoopLoadHarness.ErrandReadActor.PUBLISHER) {
                                expectedPublisherList++;
                            } else {
                                expectedRiderList++;
                            }
                        }
                        case OPEN_PLAZA -> expectedOpenPlaza++;
                        case SEARCH -> expectedSearch++;
                    }
                }
                assertThat(publisherListRequests.get()).as("80%本人列表真实HTTP请求").isEqualTo(expectedPublisherList);
                assertThat(riderListRequests.get()).as("40%骑手本人列表真实HTTP请求").isEqualTo(expectedRiderList);
                assertThat(openPlazaRequests.get()).as("15%校园广场真实HTTP请求").isEqualTo(expectedOpenPlaza);
                assertThat(searchRequests.get()).as("5%关键词搜索真实HTTP请求").isEqualTo(expectedSearch);
                System.out.printf("[errand-mixed-routes] offered=%d publisherList=%d riderList=%d plaza=%d search=%d%n",
                        openLoop.offered(), publisherListRequests.get(), riderListRequests.get(),
                        openPlazaRequests.get(), searchRequests.get());
            }
        }

        // 充值是"订单 + 两张任务 + 幂等占有/完成 + 审计"的多写事务，单列一条
        Session payer = registerAndLoginWithWechatPayer(SCHOOL_A);
        report(harness.run("POST /wallet/top-up", 1, 60,
                iteration -> post("/api/v2/wallet/top-up", payer.accessToken, newKey("perf"), body()
                        .put("amountMinor", 1_000 + iteration)
                        .put("currency", "CNY").put("channel", "WECHAT")).status()));

        assertTripwires();
        assertThat(results).extracting(V2LoadHarness.LoadResult::scenario)
                .contains(errandScenario, riderErrandScenario, openPoolScenario, searchScenario);
        assertThat(ms(sample(errandScenario).p95Micros()))
                .as("%s 条历史订单下我的跑腿列表 P95（本机回归警戒线）ms", ERRAND_HISTORY_ROWS)
                .isLessThan(300.0);
        assertThat(ms(sample(errandScenario).p99Micros()))
                .as("%s 条历史订单下我的跑腿列表 P99（本机回归警戒线）ms", ERRAND_HISTORY_ROWS)
                .isLessThan(800.0);
        assertThat(ms(sample(riderErrandScenario).p95Micros()))
                .as("%s 条 publisher 历史订单下空 rider 列表 P95（本机回归警戒线）ms", ERRAND_HISTORY_ROWS)
                .isLessThan(300.0);
        assertThat(ms(sample(riderErrandScenario).p99Micros()))
                .as("%s 条 publisher 历史订单下空 rider 列表 P99（本机回归警戒线）ms", ERRAND_HISTORY_ROWS)
                .isLessThan(800.0);
        assertThat(ms(sample(openPoolScenario).p95Micros()))
                .as("%s 条无关 unpaid 历史下校园广场 P95（本机回归警戒线）ms", ERRAND_HISTORY_ROWS)
                .isLessThan(300.0);
        assertThat(ms(sample(openPoolScenario).p99Micros()))
                .as("%s 条无关 unpaid 历史下校园广场 P99（本机回归警戒线）ms", ERRAND_HISTORY_ROWS)
                .isLessThan(800.0);
        assertThat(ms(sample(searchScenario).p95Micros()))
                .as("%s 条无关 unpaid 历史下候选搜索 P95（本机回归警戒线）ms", ERRAND_HISTORY_ROWS)
                .isLessThan(300.0);
        assertThat(ms(sample(searchScenario).p99Micros()))
                .as("%s 条无关 unpaid 历史下候选搜索 P99（本机回归警戒线）ms", ERRAND_HISTORY_ROWS)
                .isLessThan(800.0);
    }

    private void seedErrandOrders(Session author, int count) {
        PublicId requester = PublicId.parse(author.accountId);
        publishErrandLoadConfiguration(author.tenantId);
        var now = java.time.Instant.now();

        // Bulk rows are unrelated UNPAID publisher history only. Rider IDs and paid/accepted state
        // are never fabricated here; the explicit PAID/search and optional RIDER samples below are
        // created through HTTP payment callbacks and acceptance APIs.
        String sql = "INSERT INTO errand_order (id, tenant_id, order_no, requester_id, rider_id, campus_id,"
                + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                + " service_type, fee_minor, currency, rider_income_minor, platform_fee_minor, pickup_point,"
                + " deliver_to_point, order_state, payment_state, settlement_state, accepted_at, version,"
                + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, 1, 800, ?, ?, 'DELIVERY', 1200,"
                + " 'CNY', NULL, 200, 'A1', 'B2', 'UNPAID', 'UNPAID', 'NOT_SETTLED', NULL, 1, ?, ?)";
        PublicId campus = PublicId.random();
        java.time.LocalDateTime createdBase = java.time.LocalDateTime.ofInstant(
                now.minusSeconds(120 + count / 1_000L), java.time.ZoneOffset.UTC);
        new TransactionTemplate(transactionManager).executeWithoutResult(ignored -> {
            for (int start = 0; start < count; start += 10_000) {
                int batchSize = Math.min(10_000, count - start);
                List<Object[]> batch = new ArrayList<>(batchSize);
                for (int index = start; index < start + batchSize; index++) {
                    // Insert UUIDv7 primary keys in ascending time order. Keep every synthetic unpaid
                    // row comfortably inside the real payment-expiry window so schedulers ignore it.
                    java.time.LocalDateTime created = createdBase.plus(index,
                            java.time.temporal.ChronoUnit.MILLIS);
                    batch.add(new Object[]{
                            com.feige.v2.infrastructure.db.UuidBytes.toBytes(PublicId.random(
                                    created.toInstant(java.time.ZoneOffset.UTC).toEpochMilli(), ERRAND_ID_RANDOM)
                                    .uuid()),
                            author.tenantId,
                            "PERF-" + String.format("%06d", index) + "-" + randomHex(6),
                            com.feige.v2.infrastructure.db.UuidBytes.toBytes(requester.uuid()),
                            null,
                            com.feige.v2.infrastructure.db.UuidBytes.toBytes(campus.uuid()),
                            created,
                            created.plusHours(1),
                            created,
                            created,
                    });
                }
                jdbc.batchUpdate(sql, batch);
            }
        });
    }

    private List<String> createPaidErrandSearchSamples(Session requester, int openOrderCount) {
        List<String> openOrderIds = new ArrayList<>();
        for (int index = 0; index < openOrderCount; index++) {
            openOrderIds.add(createPaidErrandOrder(requester, "性能样本"));
        }
        if (ERRAND_VALID_RIDER_SAMPLE) {
            Session rider = registerAndLogin(requester.tenantId);
            validRiderSession = rider;
            seedRiderProfile(rider);
            validRiderOwnedErrandId = createPaidErrandOrder(requester, "性能样本-合法骑手历史");
            Response accepted = rider.postWith("/api/v2/errand/orders/" + validRiderOwnedErrandId + "/accept",
                    newKey("perf-rider-accept"), body().put("consentVersion", 1)
                            .put("consentTextVersion", "rider-location-consent-v1")
                            .put("latitude", 30.6586).put("longitude", 104.0634).put("accuracyMeters", 20)
                            .put("capturedAt", Instant.now().toString()));
            assertThat(accepted.status()).as("合法已付款样本应经接单 API 进入 RIDER 历史: %s", accepted.body())
                    .isEqualTo(200);
            assertThat(accepted.body().path("state").asText()).isEqualTo("ACCEPTED");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM errand_order WHERE tenant_id=? AND id=UUID_TO_BIN(?) "
                            + "AND order_state='ACCEPTED' AND payment_state='PAID' AND rider_id=UUID_TO_BIN(?)",
                    Long.class, requester.tenantId, validRiderOwnedErrandId, rider.accountId)).isEqualTo(1L);
        }
        return openOrderIds;
    }

    private String createPaidErrandOrder(Session requester, String description) {
        Instant now = Instant.now();
        Response placed = requester.postWith("/api/v2/errand/orders", newKey("perf-errand-place"), body()
                .put("pickUpPoint", "性能样本图书馆")
                .put("deliverToPoint", "性能样本宿舍")
                .put("itemType", "DOCUMENT")
                .put("currency", "CNY")
                .put("feeAmountMinor", 500)
                .put("itemDescription", description)
                .put("serviceWindowStart", now.plusSeconds(3600).toString())
                .put("serviceWindowEnd", now.plusSeconds(7200).toString()));
        assertThat(placed.status()).as("通过 HTTP 创建性能样本跑腿单: %s", placed.body()).isEqualTo(201);
        String orderId = placed.body().required("id").asText();

        Response payIntent = requester.postWith("/api/v2/errand/orders/" + orderId + "/pay",
                newKey("perf-errand-pay"), body());
        assertThat(payIntent.status()).as("创建跑腿支付意图: %s", payIntent.body()).isEqualTo(201);
        PublicId paymentId = PublicId.parse(payIntent.body().required("id").asText());
        var intent = payments.requireOrder(paymentId);
        org.mockito.Mockito.when(paymentGateway.createPayment(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new com.feige.v2.money.port.PaymentGatewayPort.CheckoutTicket(
                        paymentId.value(), intent.expiresAt(), Map.of("prepayId", "fixture")));
        org.mockito.Mockito.when(paymentGateway.verifySignature(org.mockito.ArgumentMatchers.any())).thenReturn(true);
        org.mockito.Mockito.when(paymentGateway.supports(intent.channel())).thenReturn(true);
        payments.invokeChannelCreate(paymentId);
        var latest = payments.requireOrder(paymentId);
        payments.handleCallback(new com.feige.v2.money.port.PaymentGatewayPort.ChannelCallback(
                requester.tenantId, paymentId, latest.channel(), latest.channelTransactionId(),
                ERRAND_LOAD_MERCHANT_ID, latest.amount(),
                com.feige.v2.money.port.PaymentGatewayPort.ChannelPayOutcome.PAID, Instant.now(),
                "perf-notify-" + paymentId, "perf-digest-" + paymentId, "perf-raw-" + paymentId, "fixture"));
        var paid = errands.consumePaymentSucceeded(new ErrandApplicationService.PaymentSucceededNotice(
                requester.tenantId, PublicId.parse(orderId), paymentId,
                latest.amount(), "perf-errand-paid-" + paymentId.value(), "performance-baseline"));
        assertThat(paid.paymentState().name()).isEqualTo("PAID");
        return orderId;
    }

    private void publishErrandLoadConfiguration(long tenantId) {
        var author = PublicId.parse(registerAndLoginAdmin(tenantId).accountId);
        var reviewer = PublicId.parse(registerAndLoginAdmin(tenantId).accountId);
        var payload = new ConfigPayload("DISABLED", 0, 0, "DISABLED", 0, 0, 30, 48, 5, 180, 7,
                false, 200, 100_000, 300, 100, 30);
        var draft = fulfillmentConfigs.draft(tenantId, payload, "S23 合法搜索和骑手样本", author, "s23-performance");
        fulfillmentConfigs.publish(tenantId, draft.id(), reviewer, null, "s23-performance");
    }

    private final class LoadAuthState {
        private final Session session;
        private final AtomicReference<String> accessToken;
        private final AtomicReference<String> refreshToken;
        private final AtomicInteger tokenGeneration = new AtomicInteger();
        private final ReadWriteLock tokenRotationLock = new ReentrantReadWriteLock(true);

        private LoadAuthState(Session session) {
            this.session = session;
            this.accessToken = new AtomicReference<>(session.accessToken);
            this.refreshToken = new AtomicReference<>(session.refreshToken);
        }
    }

    private void rotateLoadAuth(V2OpenLoopLoadHarness.ErrandReadActor actor, LoadAuthState state) {
        state.tokenRotationLock.writeLock().lock();
        try {
            Response rotated = post("/api/v2/auth/refresh", null, newKey("load-refresh"), body()
                    .put("refreshToken", state.refreshToken.get())
                    .put("deviceId", state.session.deviceId)
                    .put("deviceFingerprint", state.session.fingerprint));
            if (rotated.status() != 200) {
                throw new IllegalStateException("性能测试会话刷新失败 actor=" + actor + ": HTTP " + rotated.status());
            }
            String nextAccessToken = rotated.body().path("accessToken").asText();
            String nextRefreshToken = rotated.body().path("refreshToken").asText();
            if (nextAccessToken.isBlank() || nextRefreshToken.isBlank()) {
                throw new IllegalStateException("性能测试会话刷新响应缺少轮换令牌 actor=" + actor);
            }
            state.refreshToken.set(nextRefreshToken);
            state.accessToken.set(nextAccessToken);
            int generation = state.tokenGeneration.incrementAndGet();
            String path = actor == V2OpenLoopLoadHarness.ErrandReadActor.RIDER
                    ? "/api/v2/errand/orders?role=RIDER&limit=20"
                    : "/api/v2/errand/orders?role=PUBLISHER&limit=20";
            Response probe = get(path, nextAccessToken);
            if (probe.status() != 200) {
                throw new IllegalStateException("轮换后访问令牌探测失败 actor=" + actor + " generation=" + generation
                        + ", HTTP " + probe.status() + ", code=" + probe.body().path("code")
                        + ", detail=" + probe.body().path("detail"));
            }
            System.out.println("[errand-load-auth] actor=" + actor + " generation=" + generation
                    + " rotated; expiresInSeconds=" + rotated.body().path("expiresInSeconds").asLong(-1));
        } finally {
            state.tokenRotationLock.writeLock().unlock();
        }
    }

    private void seedRiderProfile(Session rider) {
        jdbc.update("INSERT INTO errand_rider_profile(account_id,tenant_id,qualification_level,approved_at,online,version) "
                        + "VALUES(UUID_TO_BIN(?),?,'BASIC',UTC_TIMESTAMP(6),1,1)",
                rider.accountId, rider.tenantId);
    }

    private static List<String> ids(JsonNode page) {
        List<String> ids = new ArrayList<>();
        page.path("items").forEach(item -> ids.add(item.path("id").asText()));
        return ids;
    }

    /**
     * 警戒线：只抓"数量级回归"。
     *
     * <p>刻意不断言 p50 的具体毫秒数——那会把基线测试变成"谁重新跑了一次就谁负责改期望值"。
     */
    private void assertTripwires() {
        assertThat(sample("POST /wallet/top-up").okCount())
                .as("充值基线采样期间应全部成单（分布=%s）", sample("POST /wallet/top-up").outcomes())
                .isEqualTo(60);
        assertThat(rps("GET /contents?limit=20 @concurrency=16"))
                .as("16 并发列表读吞吐（rps）=%s", sample("GET /contents?limit=20 @concurrency=16").summary())
                .isGreaterThan(5);
        assertThat(ms(sample("GET /contents/{id} (cache hit)").p95Micros()))
                .as("详情读 P95（缓存命中路径）ms").isLessThan(2_000.0);
        assertThat(ms(sample("POST /contents").p95Micros())).as("发布 P95 ms").isLessThan(4_000.0);
        assertThat(ms(sample("POST /auth/login (bcrypt)").p95Micros())).as("登录 P95 ms").isLessThan(4_000.0);
        // 探针端点没有业务成本，它变慢说明是环境/过滤器链层面的问题，值得单独喊出来
        assertThat(ms(sample("GET /actuator/health/readiness").p95Micros()))
                .as("无业务成本的探针 P95 ms").isLessThan(500.0);
    }

    private V2LoadHarness.LoadResult sample(String scenario) {
        return results.stream().filter(result -> result.scenario().equals(scenario)).findFirst()
                .orElseThrow(() -> new IllegalStateException("场景没有跑到: " + scenario + "（已收集 "
                        + results.stream().map(V2LoadHarness.LoadResult::scenario).toList() + "）"));
    }

    private double rps(String scenario) {
        return sample(scenario).requestsPerSecond();
    }

    private static double ms(long micros) {
        return micros / 1000.0;
    }

    private void report(V2LoadHarness.LoadResult result) {
        results.add(result);
        System.out.println("[baseline] " + result.summary());
        V2LoadHarness.appendToReport(json, result, ENVIRONMENT);
    }
}
