package com.feige.v2.bootstrap.load;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.bootstrap.e2e.V2EndToEndFixture;
import com.feige.v2.infrastructure.db.UuidBytes;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 关键写路径的并发正确性（W8-2 第一层）：下单/支付/评论/点赞各 100 并发起在同一瞬间。
 *
 * <p>这一层的判据<b>不是</b>"没报错"，而是<b>库里的事实条数对得上</b>：
 * 竞态 bug 的典型表征恰恰是 HTTP 全 200、库里多出双份行（或资金多记一次分录）。
 * 所以每个场景都是"发压 → 直接 SELECT 数数"，并且额外盯住 5xx（5xx 说明竞态翻成了未预期异常）。
 *
 * <p>池子比默认宽（64）并把 connection-timeout 放宽到 10s：这台机器上 100 并发打 20 条连接
 * 会先撞上"拿不到连接"而不是被测语义；容量口径单独由
 * {@code V2PerformanceBaselineIT} 与基线文档负责，不混进正确性用例。
 */
@DisplayName("并发正确性：100 并发注册/发布/评论/点赞/充值幂等")
class V2ConcurrencyGuardIT extends V2EndToEndFixture {

    private static final int CONCURRENCY = 100;

    /** 手机号基址带随机偏移：整套 E2E/并发用例共用一个库，撞号会让行数断言互相污染。 */
    private final int phoneBase = 10_000_000 + new java.util.Random().nextInt(20_000_000);
    private final Map<String, String> seenPaymentIds = new ConcurrentHashMap<>();

    /** 无预热的台架：写路径的每一次调用都会留下真实事实，预热=多写几行。 */
    private final V2LoadHarness strict = new V2LoadHarness(0);

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of(
                "feige.v2.payment.wechat.merchant-tenants[" + MERCHANT_ID + "]", String.valueOf(SCHOOL_A),
                "feige.v2.payment.wechat.tenant-merchants[" + SCHOOL_A + "]", MERCHANT_ID,
                "spring.datasource.hikari.maximum-pool-size", "64",
                "spring.datasource.hikari.connection-timeout", "10000"));
    }

    @Test
    @DisplayName("100 并发注册：100 个账号恰好 100 行，凭据各自一条")
    void concurrentRegistrationHasNoDuplicates() {
        long baseline = count("SELECT COUNT(*) FROM account");
        V2LoadHarness.LoadResult result = strict.run("register x100", CONCURRENCY, CONCURRENCY,
                iteration -> post("/api/v2/auth/register", null, newKey("reg"), body()
                        .put("phone", phoneFor(iteration))
                        .put("nickname", "并发注册 " + iteration)
                        .put("credential", PASSWORD)
                        .put("homeSchoolId", String.valueOf(SCHOOL_A))).status());

        System.out.println("[concurrency] " + result.summary());
        assertThat(result.okCount()).as("全部注册应 201，实际分布=%s", result.outcomes()).isEqualTo(CONCURRENCY);
        assertThat(count("SELECT COUNT(*) FROM account") - baseline)
                .as("库里账号行数必须与请求数一一对应").isEqualTo(CONCURRENCY);
    }

    @Test
    @DisplayName("100 并发发布：一个作者的动态数不多不少，游标列表也不串租户")
    void concurrentPublishWritesExactlyOneRowEach() {
        Session author = registerAndLogin(SCHOOL_A);
        long baseline = count("SELECT COUNT(*) FROM content WHERE tenant_id = ?", SCHOOL_A);

        V2LoadHarness.LoadResult result = strict.run("publish x400", CONCURRENCY, 400,
                iteration -> post("/api/v2/contents", author.accessToken, newKey("pub"), body()
                        .put("kind", "POST")
                        .put("body", "并发发布 " + iteration + " " + randomHex(4))).status());

        System.out.println("[concurrency] " + result.summary());
        assertThat(result.outcomes().keySet()).as("发布分布=%s", result.outcomes())
                .allSatisfy(code -> assertThat(code).startsWith("2"));
        assertThat(count("SELECT COUNT(*) FROM content WHERE tenant_id = ?", SCHOOL_A) - baseline)
                .as("400 次发布 = 400 行内容").isEqualTo(400);
    }

    @Test
    @DisplayName("100 并发评论同一内容：行数精确，父计数不被读改写打乱")
    void concurrentCommentsKeepThreadCountsExact() {
        Session author = registerAndLogin(SCHOOL_A);
        String contentId = author.publishText("评论区并发 " + randomHex(6));
        byte[] contentKey = UuidBytes.toBytes(UUID.fromString(contentId));

        V2LoadHarness.LoadResult result = strict.run("comment x100", CONCURRENCY, CONCURRENCY,
                iteration -> post("/api/v2/contents/" + contentId + "/comments", author.accessToken,
                        newKey("cmt"), body().put("body", "并发评论 " + iteration)).status());

        System.out.println("[concurrency] " + result.summary());
        assertThat(result.okCount()).as("自评不触发通知扇出，应全部成功").isEqualTo(CONCURRENCY);
        assertThat(count("SELECT COUNT(*) FROM content_comment WHERE content_id = ?", contentKey))
                .as("评论行数精确等于请求数").isEqualTo(CONCURRENCY);
    }

    @Test
    @DisplayName("100 并发点赞同一条内容：唯一键吸收重复，只落一行事实且无 5xx")
    void concurrentReactionCollapsesToOneFact() {
        Session author = registerAndLogin(SCHOOL_A);
        String contentId = author.publishText("点赞并发 " + randomHex(6));

        V2LoadHarness.LoadResult result = strict.run("reaction x100", CONCURRENCY, CONCURRENCY,
                iteration -> post("/api/v2/reactions", author.accessToken, newKey("rct"), body()
                        .put("targetType", "CONTENT").put("targetId", contentId).put("kind", "LIKE")).status());

        System.out.println("[concurrency] " + result.summary());
        assertThat(result.outcomes().keySet())
                .as("竞态不得翻成 5xx（分布=%s）", result.outcomes())
                .allSatisfy(code -> assertThat(code).doesNotStartWith("5"));
        assertThat(count("""
                SELECT COUNT(*) FROM content_reaction
                 WHERE target_id = ? AND kind = 'LIKE' AND revoked_at IS NULL
                """, UuidBytes.toBytes(UUID.fromString(contentId))))
                .as("同一人对同一目标的 LIKE 只有一条事实").isEqualTo(1);
    }

    @Test
    @DisplayName("100 并发同一把幂等键充值：库里恰好一张订单，成功者看到同一个订单号")
    void concurrentTopUpOnOneIdempotencyKeyCreatesOneOrder() {
        Session payer = registerAndLogin(SCHOOL_A);
        String sharedKey = newKey("topup");
        long baseline = count("SELECT COUNT(*) FROM payment_order");

        V2LoadHarness.LoadResult result = strict.run("top-up same-key x100", CONCURRENCY, CONCURRENCY,
                iteration -> {
                    Response response = post("/api/v2/wallet/top-up", payer.accessToken, sharedKey, body()
                            .put("amountMinor", 4_200).put("currency", "CNY").put("channel", "WECHAT"));
                    String paymentId = response.body().path("paymentId").asText("");
                    if (!paymentId.isBlank()) {
                        seenPaymentIds.put(paymentId, paymentId);
                    }
                    return response.status();
                });

        System.out.println("[concurrency] " + result.summary());
        // 资金安全这一半必须先钉住：无论并发怎么输赢，同一把键只能有一张订单、一个订单号。
        assertThat(count("SELECT COUNT(*) FROM payment_order") - baseline)
                .as("100 个并发同一把键 → 恰好一张订单（分布=%s）", result.outcomes()).isEqualTo(1);
        assertThat(seenPaymentIds.keySet()).as("所有拿到结果的调用者看到同一个订单号").hasSize(1);
    }

    @Test
    @DisplayName("同键并发的可用性缺口：87/100 请求被 InnoDB 死锁翻成 500（已登记 P0）")
    @Disabled("W8-E2E-P0-3（真库真进程实测，HEAD=9090d4f2 复跑仍红）：100 路共用一把 Idempotency-Key 充值时，"
            + "幂等判重分支的 `select … from idempotency_record where scoped_key = ? … for update` 大面积死锁——"
            + "DeadlockLoserDataAccessException（MySQL 1213），实测分布 {201=13, 500=87}。"
            + "资金安全没坏：上一条 concurrentTopUpOnOneIdempotencyKeyCreatesOneOrder 在同一次跑里"
            + "仍拿到\"恰好一张订单 + 同一个订单号\"而**通过**（它自己那轮分布是 {201=5, 500=95}，"
            + "只是不判分布）——所以这两条必须都在：一条钉资金不变量，一条钉可用性。"
            + "坏在错误分类：死锁是可重试条件，应当 409/503 + retryable 让客户端重放，而不是 INTERNAL_ERROR(500)。"
            + "§16.3 的并发用例只开到 2 线程，所以躲过了这条。"
            + "复检轮的自记：本卡在 598bb57f 上曾测成\"绿→可摘\"，事后发现是用例体把 newKey() 写在了 lambda 里，"
            + "100 路各自一把键 → 根本不构成同键争用，判据空转。键必须取在并发体外。"
            + "归属 money（W2）：占有动作收敛成\"先 INSERT 撞 1062 再当前读\"的单一入口，并对 1213 做有界重试。"
            + "修复后去掉本注解即成为常驻回归。")
    void concurrentTopUpOnOneKeyIsNotDeadlocked() {
        Session payer = registerAndLogin(SCHOOL_A);
        // 键必须取在 lambda 之外：写在里面就成了"100 把各异的键"，那是另一条用例
        // （concurrentTopUpWithDistinctKeysOpensWalletOnce）的形状，测不出同键争用。
        String sharedKey = newKey("topup-availability");
        V2LoadHarness.LoadResult result = strict.run("top-up same-key availability x100",
                CONCURRENCY, CONCURRENCY,
                iteration -> post("/api/v2/wallet/top-up", payer.accessToken, sharedKey, body()
                        .put("amountMinor", 5_100).put("currency", "CNY").put("channel", "WECHAT")).status());

        System.out.println("[concurrency] " + result.summary());
        assertThat(result.outcomes().keySet())
                .as("同键并发只能有 2xx（重放同一次结果）；出现 500 说明幂等判重在争用下漏出内部错误"
                        + "（分布=%s）", result.outcomes())
                .allSatisfy(code -> assertThat(code).startsWith("2"));
    }

    @Test
    @DisplayName("100 并发各用各的键充值：订单 100 张，但钱包账户只开一次")
    void concurrentTopUpWithDistinctKeysOpensWalletOnce() {
        Session payer = registerAndLogin(SCHOOL_A);
        byte[] payerKey = UuidBytes.toBytes(UUID.fromString(payer.accountId));
        V2LoadHarness.LoadResult result = strict.run("top-up distinct-keys x100", CONCURRENCY, CONCURRENCY,
                iteration -> post("/api/v2/wallet/top-up", payer.accessToken, newKey("topup"), body()
                        .put("amountMinor", 1_000 + iteration)
                        .put("currency", "CNY").put("channel", "WECHAT")).status());

        System.out.println("[concurrency] " + result.summary());
        assertThat(result.okCount()).as("每把键各自成单（分布=%s）", result.outcomes()).isEqualTo(CONCURRENCY);
        assertThat(count("SELECT COUNT(*) FROM payment_order WHERE payer_id = ?", payerKey))
                .as("100 把键 = 100 张订单").isEqualTo(CONCURRENCY);
        assertThat(count("SELECT COUNT(*) FROM ledger_account WHERE owner_id = ? AND kind = 'USER_WALLET'",
                payerKey))
                .as("openAccount 对唯一键幂等：100 次充值只开一个钱包账户").isEqualTo(1);
    }

    // ------------------------------------------------------------------ 辅助

    private String phoneFor(int iteration) {
        return "139" + String.format("%08d", phoneBase + iteration);
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }
}
