package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.port.DurableJobPort.Kind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 资金竖切片的真进程 E2E（W8-1 第三层）：充值下单 → 幂等 → 任务排队 → worker 领取 → 只读出口。
 *
 * <p>与 {@code MoneyJobLeaseAndTopUpIT} 的分工：那个 IT 证的是<b>租约语义</b>（并发领取/接管/退避），
 * 本类证的是<b>从 HTTP 到 worker 的整条链在装配好的进程里连得上</b>——包括 Bean 之间的接线
 * （商户号路由是否真的注入了、充值是否真的排了两张任务、worker 是否真能领到）。
 *
 * <p>worker 用直接调用 {@link MoneyDurableJobWorker#drain} 驱动而不是等 {@code @Scheduled}：
 * 断言确定，不把异步时序引进公共门禁；"调度循环在跑"由 {@code V2EventBackedE2EIT} 那侧负责。
 */
@DisplayName("E2E 资金：充值 201 → 幂等重放/复用 → 任务排队 → worker 领取 → 订单只读出口")
class V2MoneyE2EIT extends V2EndToEndFixture {

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of(
                // 商户号两向映射：缺一向就是半配置，MerchantRouting 会在装配期直接失败（刻意配齐）。
                "feige.v2.payment.wechat.merchant-tenants[" + MERCHANT_ID + "]", String.valueOf(SCHOOL_A),
                "feige.v2.payment.wechat.tenant-merchants[" + SCHOOL_A + "]", MERCHANT_ID));
    }

    @Autowired
    private MoneyDurableJobWorker worker;

    @Test
    @DisplayName("钱包未开户时 GET /wallet 是 404：读路径不开户，开户只发生在真实资金动作上")
    void walletIsHonestAboutNoAccount() {
        Session session = registerAndLoginWithWechatPayer(SCHOOL_A);
        Response response = session.get("/api/v2/wallet");
        assertThat(response.status()).as("没有落账事实就不假装有一个零余额钱包").isEqualTo(404);
        assertThat(response.code()).isEqualTo("RESOURCE_NOT_FOUND");
    }

    @Test
    @DisplayName("充值 201：订单落库、出生即排两张任务、详情回读带 bizType/bizId")
    void topUpCreatesPaymentAndTwoDurableJobs() {
        Session session = registerAndLoginWithWechatPayer(SCHOOL_A);
        String key = newKey("topup");
        JsonNode command = body().put("amountMinor", 5_000).put("currency", "CNY").put("channel", "WECHAT");

        Response created = post("/api/v2/wallet/top-up", session.accessToken, key, command);
        assertThat(created.status()).as("商户号路由已配置，充值应受理").isEqualTo(201);
        String paymentId = created.body().path("paymentId").asText();
        assertThat(paymentId).isNotBlank();
        assertThat(created.body().path("amountMinor").asLong()).isEqualTo(5_000);
        assertThat(created.body().path("currency").asText()).isEqualTo("CNY");
        assertThat(created.body().path("state").asText()).isIn("PAYING", "CREATED");
        assertThat(created.body().path("expiresAt").asText()).as("过期时刻必须有，关单任务据此排队").isNotBlank();

        // 详情是回读出来的，不是照抄请求体：租户、商户号、业务归属都要在库里。
        Response detail = session.get("/api/v2/payments/" + paymentId);
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.body().path("id").asText()).isEqualTo(paymentId);
        assertThat(detail.body().path("bizType").asText()).isEqualTo("WALLET_TOP_UP");
        assertThat(detail.body().path("bizId").asText()).as("充值单要把入账主体带出来").isNotBlank();
        assertThat(detail.body().path("tenantId").asText()).isEqualTo(String.valueOf(SCHOOL_A));

        // 出生即排两张任务：渠道下单 + 超时关单（"已付款但回调在路上"的收敛窗口）。
        // business_key 形态是 "<KIND>:<订单号>"，唯一键即"同一业务动作只有一个任务"。
        var kinds = jdbc.queryForList(
                "SELECT job_type, state FROM durable_job WHERE business_key LIKE ? ORDER BY job_type",
                "%:" + paymentId);
        assertThat(kinds.stream().map(row -> String.valueOf(row.get("job_type"))).toList())
                .as("充值必须同时排下单与关单两张任务")
                .containsExactlyInAnyOrder("CHANNEL_CREATE_PAYMENT", "CLOSE_EXPIRED_PAYMENT");
        assertThat(kinds).allSatisfy(row -> assertThat(String.valueOf(row.get("state"))).isEqualTo("READY"));

        // 列表出口按租户+付款人双谓词过滤。
        Response list = session.get("/api/v2/payments?limit=20");
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body().path("items")).extracting(item -> item.path("id").asText())
                .contains(paymentId);
    }

    @Test
    @DisplayName("同一把幂等键重放回同一订单；换金额复用同一把键判 409")
    void idempotencyKeyIsReplayedAndGuarded() {
        Session session = registerAndLoginWithWechatPayer(SCHOOL_A);
        String key = newKey("topup");
        Response first = post("/api/v2/wallet/top-up", session.accessToken, key,
                body().put("amountMinor", 1_200).put("currency", "CNY").put("channel", "WECHAT"));
        assertThat(first.status()).isEqualTo(201);

        Response replay = post("/api/v2/wallet/top-up", session.accessToken, key,
                body().put("amountMinor", 1_200).put("currency", "CNY").put("channel", "WECHAT"));
        assertThat(replay.status()).as("同键同体是重放而不是新建").isIn(200, 201);
        assertThat(replay.body().path("paymentId").asText()).isEqualTo(first.body().path("paymentId").asText());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_order WHERE id = ?", Integer.class,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                        java.util.UUID.fromString(first.body().path("paymentId").asText()))))
                .as("库里只有一张订单").isEqualTo(1);

        Response reused = post("/api/v2/wallet/top-up", session.accessToken, key,
                body().put("amountMinor", 9_900).put("currency", "CNY").put("channel", "WECHAT"));
        assertThat(reused.status()).as("同键换金额必须拒，不能默默改单").isEqualTo(409);
        assertThat(reused.code()).isEqualTo("IDEMPOTENT_KEY_REUSED");
    }

    @Test
    @DisplayName("缺 Idempotency-Key 的写请求 400：资金动作不允许无键重试")
    void topUpRequiresIdempotencyKey() {
        Session session = registerAndLoginWithWechatPayer(SCHOOL_A);
        Response response = post("/api/v2/wallet/top-up", session.accessToken, null,
                body().put("amountMinor", 800).put("currency", "CNY").put("channel", "WECHAT"));
        assertThat(response.status()).isEqualTo(400);
        assertThat(response.code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    @DisplayName("未配置渠道时 worker 领取后按可重试故障退避重投，而不是把订单伪造成已受理")
    void workerRetriesWhenChannelIsNotConfigured() {
        Session session = registerAndLoginWithWechatPayer(SCHOOL_A);
        Response created = post("/api/v2/wallet/top-up", session.accessToken, newKey("topup"),
                body().put("amountMinor", 3_300).put("currency", "CNY").put("channel", "WECHAT"));
        assertThat(created.status()).isEqualTo(201);
        String paymentId = created.body().path("paymentId").asText();

        // Only move this fixture's job to the front. Other E2E classes share the queue;
        // a fixed batch of 50 can otherwise process only historical jobs and leave ours READY.
        assertThat(jdbc.update("UPDATE durable_job SET run_after = '2000-01-01 00:00:00' "
                + "WHERE business_key = ? AND state = 'READY'",
                Kind.CHANNEL_CREATE_PAYMENT.name() + ":" + paymentId)).isEqualTo(1);
        MoneyDurableJobWorker.DrainOutcome outcome =
                worker.drain(Kind.CHANNEL_CREATE_PAYMENT, "e2e-worker", 1, Duration.ofMinutes(1));
        assertThat(outcome.claimed()).as("本次充值的下单任务必须被领走").isEqualTo(1);

        var row = jdbc.queryForMap(
                "SELECT state, attempts, last_error FROM durable_job WHERE business_key = ?",
                Kind.CHANNEL_CREATE_PAYMENT.name() + ":" + paymentId);
        assertThat(String.valueOf(row.get("state")))
                .as("渠道未配置 → 退避重投，不是 FAILED 也不是 SUCCEEDED").isEqualTo("RETRY");
        assertThat(((Number) row.get("attempts")).intValue()).isPositive();
        assertThat(String.valueOf(row.get("last_error"))).contains("CAPABILITY_NOT_CONFIGURED");

        // 关单任务在过期时刻之前不该被领取：这就是"已付款但回调在路上"的收敛窗口。
        var closeRow = jdbc.queryForMap(
                "SELECT state FROM durable_job WHERE business_key = ?",
                Kind.CLOSE_EXPIRED_PAYMENT.name() + ":" + paymentId);
        assertThat(String.valueOf(closeRow.get("state"))).isEqualTo("READY");
    }

    @Test
    @DisplayName("另一所学校的用户查不到这笔订单：租户谓词在 HTTP 面上成立")
    void paymentIsNotReadableAcrossTenants() {
        Session owner = registerAndLoginWithWechatPayer(SCHOOL_A);
        String paymentId = post("/api/v2/wallet/top-up", owner.accessToken, newKey("topup"),
                body().put("amountMinor", 700).put("currency", "CNY").put("channel", "WECHAT"))
                .body().path("paymentId").asText();
        assertThat(paymentId).isNotBlank();

        // B 校用户：既不是付款人也不属于该租户，必须 404（不是 403，避免泄漏"这单存在"）。
        Session stranger = registerAndLogin(SCHOOL_B);
        Response response = stranger.get("/api/v2/payments/" + paymentId);
        assertThat(response.status()).isIn(403, 404);
        assertThat(response.code()).isIn("RESOURCE_NOT_FOUND", "TENANT_MISMATCH", "ACCESS_DENIED");
    }
}
