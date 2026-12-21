package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import tools.jackson.core.JacksonException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.StreamSupport;

import tools.jackson.databind.JsonNode;
import com.feige.v2.content.application.ContentCacheKeyFactory;
import com.feige.v2.content.application.ContentCacheKeyFactory.ViewerClass;
import com.feige.v2.content.port.ContentCachePort;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.EventTransport;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.channel.TianqueCodec;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * 事件链路的真进程 E2E（W8-1 第四层）：<b>用仓库自己的 rabbitmq.conf + definitions.json 起一个干净节点</b>，
 * 再让真实装配的 OutboxDispatcher 把事件投出去、真实监听容器把它消费掉。
 *
 * <p>三条此前没有自动化覆盖面的事实：
 * <ol>
 *   <li>HANDOFF §15.7.8 登记过"docker-v2 的 rabbitmq 服务从未在干净节点上起过"；§17.2 修掉两颗部署雷
 *       （缺 {@code vhosts} 段、quorum 队列带 {@code x-max-priority}）是<b>人工</b>验证的。
 *       本类把那份验证变成常驻哨兵——拓扑被改坏时在 CI 里炸，而不是在切换窗口炸。</li>
 *   <li>{@code events.transport=rabbit} 这条分支从未在跑起来的应用里被真实使用过（dev 缺省 memory）。</li>
 *   <li>消费侧登记制装配（监听容器 → 解码 → Inbox → 业务处理器）只有真上下文能证明 Bean 接得上。</li>
 * </ol>
 *
 * <p>刻意<b>不</b>由测试自己声明队列：拓扑的唯一事实源是被测的 definitions.json，测试自建队列
 * 就变成"测了自己搭的东西"。
 */
@DisplayName("E2E 事件链路：干净 broker 节点 + 真 Outbox 投递 + 真消费落 Inbox")
class V2EventBackedE2EIT extends V2EndToEndFixture {

    private static final Path DEFINITIONS = repoFile("docker-v2/rabbitmq/definitions.json");
    private static final String BROKER_USER = "feige_v2";
    private static final String BROKER_PASSWORD = "e2e-only-broker-passw0rd";
    private static final String TIANQUE_MERCHANT = "TQ-E2E-7301";
    private static final String TIANQUE_MERCHANT_KEY = "tianque-e2e-key-only-not-production";
    private PublicId seededPaymentId;

    /** 静态初始化即启动：@DynamicPropertySource 的取值要等映射端口就绪。 */
    private static final RabbitMQContainer BROKER = new RabbitMQContainer(
            DockerImageName.parse(V2E2EContainers.RABBIT_IMAGE))
            // 与 docker-v2/docker-compose.yml 挂同样三个文件，跑部署期那条代码路径。
            // VC-175 起 conf 的 load_definitions 是**目录**形态（/etc/rabbitmq/definitions.d，
            // compose 里由 mq-definitions 渲染 20-users.json 进同一目录），所以拓扑事实源
            // 也必须落进该目录——单文件路径会换来 BOOT FAILED
            // （"load_definitions invalid, file does not exist or cannot be read by the node"）。
            .withCopyToContainer(MountableFile.forHostPath(repoFile("docker-v2/rabbitmq/rabbitmq.conf")),
                    "/etc/rabbitmq/rabbitmq.conf")
            .withCopyToContainer(MountableFile.forHostPath(DEFINITIONS), "/etc/rabbitmq/definitions.d")
            .withCopyToContainer(MountableFile.forHostPath(repoFile("docker-v2/rabbitmq/enabled_plugins")),
                    "/etc/rabbitmq/enabled_plugins")
            // 用一个非 guest 的应用账号连：definitions.json 只含 vhosts/exchanges/queues/bindings 四段，
            // 没有 users/permissions —— 生产靠 compose 的 RABBITMQ_DEFAULT_USER 在首启建号。
            // guest 还被镜像默认的 loopback_users 限制在本机，宿主机映射端口连不上它。
            // 这条限制是 W8 恢复演练要写进手册的事实（见 docs/architecture-v2/RECOVERY-DRILL.md）。
            // 账号不靠首启环境变量：见 static 块里的实测事实。
            ;

    static {
        BROKER.start();
        // 实测事实（本轮 probe 两次对照）：挂载仓库 rabbitmq.conf + definitions.json 的节点上，
        // 靠 RABBITMQ_DEFAULT_USER 首启建的账号在 Testcontainers 起法下不见了
        // （rabbitmqctl list_users 返回空、list_permissions -p / 返回空），应用侧一律 ACCESS_REFUSED；
        // 而 16 条队列与 2 个交换机都建成了。definitions.json 只有 vhosts/exchanges/queues/bindings 四段，
        // 没有 users/permissions —— 也就是说<b>凭据的生命周期不在拓扑事实源里</b>。
        // 本用例因此显式建号（与恢复演练手册给运维的指令一致），并把这条差异登记进 HANDOFF §37：
        // 归因未做完之前不写成"definitions 会删用户"的结论，只写成"节点必须显式建账号与 vhost 权限"。
        createApplicationAccount();
    }

    private static void createApplicationAccount() {
        execOnBroker("rabbitmqctl", "add_user", BROKER_USER, BROKER_PASSWORD);
        execOnBroker("rabbitmqctl", "set_user_tags", BROKER_USER, "administrator");
        execOnBroker("rabbitmqctl", "set_permissions", "-p", "/", BROKER_USER, ".*", ".*", ".*");
    }

    private static void execOnBroker(String... command) {
        try {
            var result = BROKER.execInContainer(command);
            if (result.getExitCode() != 0) {
                throw new IllegalStateException("broker 命令失败 " + String.join(" ", command)
                        + " -> " + result.getStderr());
            }
        } catch (java.io.IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("broker 命令无法执行 " + String.join(" ", command), ex);
        }
    }

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("feige.v2.events.transport", "rabbit");
        extra.put("feige.v2.events.outbox.poll-interval", "1s");
        extra.put("feige.v2.payment.tianque.enabled", "true");
        extra.put("feige.v2.payment.tianque.protocol", "legacy-md5");
        extra.put("feige.v2.payment.tianque.merchant-id", TIANQUE_MERCHANT);
        extra.put("feige.v2.payment.tianque.merchant-key", TIANQUE_MERCHANT_KEY);
        extra.put("feige.v2.payment.wechat.merchant-tenants[" + TIANQUE_MERCHANT + "]", Long.toString(SCHOOL_A));
        extra.put("feige.v2.payment.callback-ips", "127.0.0.1");
        extra.putAll(Map.of(
                "spring.rabbitmq.listener.simple.auto-startup", "true",
                "spring.rabbitmq.host", BROKER.getHost(),
                "spring.rabbitmq.port", BROKER.getFirstMappedPort(),
                "spring.rabbitmq.username", BROKER_USER,
                "spring.rabbitmq.password", BROKER_PASSWORD));
        registerMiddleware(props, extra);
    }

    @Autowired
    private ConnectionFactory rabbitConnectionFactory;

    @Autowired
    private org.springframework.context.ApplicationContext context;

    @Autowired
    private EventTransport eventTransport;

    @Autowired
    private AesGcmCipher cipher;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private ContentCachePort contentCache;

    @Autowired
    private JacksonEventCodec eventCodec;

    @Test
    @DisplayName("definitions.json 在干净节点上完整建成：16 队列 + 2 交换机全部存在")
    void topologyFromRepositoryBuildsOnCleanNode() throws IOException {
        JsonNode definitions = readDefinitions();
        assertThat(StreamSupport.stream(definitions.path("vhosts").spliterator(), false)
                .map(node -> node.path("name").asText()).toList())
                .as("缺 vhosts 段时节点启动阶段直接崩溃退出（§15.6 复现过）").contains("/");

        List<String> queues = queueNames(definitions);
        assertThat(queues).hasSizeGreaterThanOrEqualTo(16);

        List<String> missing = new ArrayList<>();
        for (String queue : queues) {
            // 每个探针各用一条 channel：被动声明失败会关掉整条 channel，不能复用。
            try (Connection connection = rabbitConnectionFactory.createConnection();
                 com.rabbitmq.client.Channel channel = connection.createChannel(false)) {
                channel.queueDeclarePassive(queue);
            } catch (IOException | java.util.concurrent.TimeoutException ex) {
                missing.add(queue);
            }
        }
        assertThat(missing).as("清单里声明的队列必须逐个建成").isEmpty();

        try (Connection connection = rabbitConnectionFactory.createConnection();
             com.rabbitmq.client.Channel channel = connection.createChannel(false)) {
            for (JsonNode exchange : definitions.path("exchanges")) {
                channel.exchangeDeclarePassive(exchange.path("name").asText());
            }
        } catch (IOException | java.util.concurrent.TimeoutException ex) {
            throw new AssertionError("交换机未建成（拓扑导入半途失败）", ex);
        }

        // quorum 队列带 x-max-priority 会让整份 definitions 导入 precondition_failed（§17.2 第二颗雷）。
        for (JsonNode queue : definitions.path("queues")) {
            assertThat(queue.path("name").asText()).isNotBlank();
            assertThat(queue.path("arguments").has("x-max-priority"))
                    .as("quorum 队列不支持 x-max-priority: " + queue.path("name").asText()).isFalse();
        }
    }

    @Test
    @DisplayName("HTTP 发布内容 → OutboxDispatcher 真投到 broker（PENDING 变 PUBLISHED）")
    @Timeout(value = 90, unit = java.util.concurrent.TimeUnit.SECONDS)
    void publishedContentReachesRealBroker() {
        Session author = registerAndLogin(SCHOOL_A);
        String contentId = author.publishText("走一遍事件链 " + randomHex(6));

        // 1) 发布留下 outbox 事实（投递前 PENDING，worker 领取后 PUBLISHING/PUBLISHED）。
        List<Map<String, Object>> rows = awaitRows(
                "SELECT event_id, event_type, queue_name, status FROM outbox_event WHERE aggregate_id = ?",
                contentId);
        assertThat(rows).as("发布必须留下 outbox 事实").isNotEmpty();
        Map<String, Object> event = rows.get(0);
        String eventId = String.valueOf(event.get("event_id"));
        assertThat(String.valueOf(event.get("queue_name")))
                .as("内容事件按 EventKind 路由").isEqualTo("feige.v2.search.queue");

        // 2) mandatory 投递下 PUBLISHED 才等于 broker 真收下了——这条分支（events.transport=rabbit）
        //    在此之前从未在跑起来的应用里被真实走过（dev 缺省 memory）。
        awaitUntil("OutboxDispatcher 必须把事件投给 broker（status=PUBLISHED）",
                () -> count("SELECT COUNT(*) FROM outbox_event WHERE event_id = ? AND status = 'PUBLISHED'",
                        eventId) == 1,
                "SELECT event_id, queue_name, status FROM outbox_event ORDER BY created_at DESC LIMIT 5");
    }

    @Test
    @DisplayName("消费闭环：容器 SmartLifecycle 启停 + 业务处理器登记 → 事件落 inbox 且 PROCESSED（P0-2 常驻回归）")
    @Timeout(value = 90, unit = java.util.concurrent.TimeUnit.SECONDS)
    void consumedEventLandsInInbox() {
        Session author = registerAndLogin(SCHOOL_A);
        String contentId = author.publishText("消费闭环走一遍 " + randomHex(6));
        String eventId = awaitRows(
                "SELECT event_id FROM outbox_event WHERE aggregate_id = ? AND status = 'PUBLISHED'",
                contentId).stream().map(row -> String.valueOf(row.get("event_id"))).findFirst().orElse("");
        assertThat(eventId).as("事件必须先投递成功才谈消费").isNotBlank();

        awaitUntil("消费侧必须把该事件写进 Inbox",
                () -> count("SELECT COUNT(*) FROM inbox_event WHERE event_id = ?", eventId) > 0,
                "SELECT event_id, state, consumer_group FROM inbox_event ORDER BY first_seen_at DESC LIMIT 5");
        Map<String, Object> inbox = jdbc.queryForMap(
                "SELECT consumer_group, state FROM inbox_event WHERE event_id = ?", eventId);
        assertThat(String.valueOf(inbox.get("consumer_group"))).as("消费方署名不能空着").isNotBlank();
        assertThat(String.valueOf(inbox.get("state"))).as("消费结论要可复核，不能停在 RECEIVED")
                .isEqualTo("PROCESSED");
    }

    @Test
    @DisplayName("二手在途支付：HTTP 回调 → payment.succeeded Outbox → Rabbit money consumer → 订单已付款且重投幂等")
    @Timeout(value = 120, unit = java.util.concurrent.TimeUnit.SECONDS)
    void secondhandPaymentCallbackReachesMoneyConsumerAndAdvancesOrderExactlyOnce()
            throws Exception {
        Session buyer = registerAndLoginWithWechatPayer(SCHOOL_A);
        PublicId orderId = seedSecondhandPaymentFixture(buyer.accountId);
        PublicId paymentId = seededPaymentId;

        assertThat(secondhandOrderState(orderId)).isEqualTo("RESERVED/UNPAID/1");
        Response callback = post("/api/v2/callbacks/tianque/pay", null, null,
                json.readTree(signedTianqueCallback(paymentId.value())));
        assertThat(callback.status()).as("渠道回调: %s", callback.body()).isEqualTo(200);
        assertThat(callback.body().path("code").asText()).isEqualTo("success");

        String eventId = awaitRows("SELECT event_id FROM outbox_event WHERE aggregate_id=? "
                + "AND event_type='payment.succeeded'", paymentId.value()).stream()
                .map(row -> String.valueOf(row.get("event_id"))).findFirst().orElseThrow();
        awaitUntil("payment.succeeded 必须由真实 OutboxDispatcher 发布",
                () -> count("SELECT COUNT(*) FROM outbox_event WHERE event_id=? AND status='PUBLISHED'", eventId) == 1,
                "SELECT event_id,event_type,queue_name,status,attempts,last_error FROM outbox_event WHERE event_id='"
                        + eventId + "'");
        awaitUntil("money queue consumer 必须将 payment.succeeded 落到 PROCESSED Inbox",
                () -> count("SELECT COUNT(*) FROM inbox_event WHERE event_id=? AND consumer_group=? AND state='PROCESSED'",
                        eventId, "feige.v2.money.queue") == 1,
                "SELECT event_id,state,consumer_group,result_summary FROM inbox_event WHERE event_id='" + eventId + "'");

        assertThat(jdbc.queryForObject("SELECT state FROM payment_order WHERE id=UUID_TO_BIN(?)",
                String.class, paymentId.value())).isEqualTo("PAID");
        assertThat(secondhandOrderState(orderId)).isEqualTo("PAID/PAID/2");
        double duplicateCountBefore = inboxDuplicateCount("feige.v2.money.queue");
        long idempotencyBeforeReplay = count("SELECT COUNT(*) FROM idempotency_record "
                + "WHERE scoped_key LIKE CONCAT('%secondhand.payment-consumed:', ?)", eventId);
        long outboxBeforeReplay = count("SELECT COUNT(*) FROM outbox_event WHERE aggregate_id=?", orderId.value());
        DomainEventEnvelope<?> replay = replayEnvelope(eventId);
        eventTransport.send(EventKind.PAYMENT_SUCCEEDED.queueName(), replay);
        awaitUntil("同一 payment.succeeded 重投必须进入 Inbox 幂等分支",
                () -> inboxDuplicateCount("feige.v2.money.queue") >= duplicateCountBefore + 1,
                "SELECT event_id,state,consumer_group,result_summary FROM inbox_event WHERE event_id='" + eventId + "'");
        assertThat(count("SELECT COUNT(*) FROM inbox_event WHERE event_id=? AND consumer_group=?", eventId,
                "feige.v2.money.queue")).isEqualTo(1);
        assertThat(secondhandOrderState(orderId)).isEqualTo("PAID/PAID/2");
        assertThat(count("SELECT COUNT(*) FROM idempotency_record "
                + "WHERE scoped_key LIKE CONCAT('%secondhand.payment-consumed:', ?)", eventId))
                .isEqualTo(idempotencyBeforeReplay);
        assertThat(count("SELECT COUNT(*) FROM outbox_event WHERE aggregate_id=?", orderId.value()))
                .isEqualTo(outboxBeforeReplay);
    }

    @Test
    @DisplayName("处分期间跑腿在途支付：HTTP 回调继续履约，Rabbit money consumer 推进订单且重投幂等")
    @Timeout(value = 120, unit = java.util.concurrent.TimeUnit.SECONDS)
    void errandPaymentCallbackDuringPlacementAndPaySanctionReachesMoneyConsumerExactlyOnce()
            throws Exception {
        Session requester = registerAndLoginWithWechatPayer(SCHOOL_A);
        ErrandPaymentFixture fixture = seedErrandPaymentFixture(requester.accountId);
        assertThat(errandOrderState(fixture.orderId())).isEqualTo("UNPAID/UNPAID/1");

        Session administrator = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes otp = bindTotp(administrator);
        var sanction = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", requester.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", Instant.now().minusSeconds(1).toString())
                .put("endsAt", Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时限制新跑腿订单和新支付操作")
                .put("internalEvidence", "既有在途支付回调必须完成账务与订单履约")
                .put("caseReference", "case-errand-payment-in-flight")
                .put("otpCode", otp.next());
        sanction.putArray("actions").add("errand.order.place").add("errand.order.pay");
        Response created = administrator.postWith("/api/v2/admin/users/" + requester.accountId + "/sanctions",
                newKey("errand-payment-in-flight-sanction"), sanction);
        assertThat(created.status()).as("真实管理员处分：%s", created.body()).isEqualTo(201);

        Response deniedRetry = requester.postWith("/api/v2/errand/orders/" + fixture.orderId().value() + "/pay",
                newKey("errand-payment-sanction-retry"), body());
        assertThat(deniedRetry.status()).as("处分不得建立新的跑腿支付意图：%s", deniedRetry.body()).isEqualTo(403);
        assertThat(deniedRetry.body().path("details").path("reasonCode").asText()).isEqualTo("USER_SANCTION");
        assertThat(count("SELECT COUNT(*) FROM payment_order WHERE id=UUID_TO_BIN(?) AND state='CREATED'",
                fixture.paymentId().value())).isEqualTo(1);

        var invalidPayload = (tools.jackson.databind.node.ObjectNode)
                json.readTree(signedTianqueCallback(fixture.paymentId().value()));
        invalidPayload.put("totalFeeMinor", "1201"); // 保留旧签名，确保验签失败发生在任何资金/事件写入之前。
        Response invalidCallback = post("/api/v2/callbacks/tianque/pay", null, null, invalidPayload);
        assertThat(invalidCallback.status()).as("篡改金额的回调必须验签失败").isEqualTo(400);
        assertThat(count("SELECT COUNT(*) FROM payment_order WHERE id=UUID_TO_BIN(?) AND state='CREATED'",
                fixture.paymentId().value())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM payment_callback_inbox WHERE tenant_id=? "
                + "AND channel='TIANQUE' AND payment_order_id=UUID_TO_BIN(?)", SCHOOL_A,
                fixture.paymentId().value())).isZero();
        assertThat(count("SELECT COUNT(*) FROM money_ledger_entry WHERE source_type='PAYMENT_CAPTURE' "
                + "AND source_id=UUID_TO_BIN(?)", fixture.paymentId().value())).isZero();
        assertThat(count("SELECT COUNT(*) FROM outbox_event WHERE aggregate_id=? "
                + "AND event_type='payment.succeeded'", fixture.paymentId().value())).isZero();

        Response callback = post("/api/v2/callbacks/tianque/pay", null, null,
                json.readTree(signedTianqueCallback(fixture.paymentId().value())));
        assertThat(callback.status()).as("既有渠道回调不得被个人处分拦截：%s", callback.body()).isEqualTo(200);
        assertThat(callback.body().path("code").asText()).isEqualTo("success");

        String eventId = awaitRows("SELECT event_id FROM outbox_event WHERE aggregate_id=? "
                + "AND event_type='payment.succeeded'", fixture.paymentId().value()).stream()
                .map(row -> String.valueOf(row.get("event_id"))).findFirst().orElseThrow();
        awaitUntil("payment.succeeded 必须由真实 OutboxDispatcher 发布",
                () -> count("SELECT COUNT(*) FROM outbox_event WHERE event_id=? AND status='PUBLISHED'", eventId) == 1,
                "SELECT event_id,event_type,queue_name,status,attempts,last_error FROM outbox_event WHERE event_id='"
                        + eventId + "'");
        awaitUntil("money consumer 必须处理跑腿 payment.succeeded",
                () -> count("SELECT COUNT(*) FROM inbox_event WHERE event_id=? AND consumer_group=? "
                        + "AND state='PROCESSED'", eventId, "feige.v2.money.queue") == 1,
                "SELECT event_id,state,consumer_group,result_summary FROM inbox_event WHERE event_id='" + eventId + "'");

        assertThat(jdbc.queryForObject("SELECT state FROM payment_order WHERE id=UUID_TO_BIN(?)",
                String.class, fixture.paymentId().value())).isEqualTo("PAID");
        assertThat(errandOrderState(fixture.orderId())).isEqualTo("PAID/PAID/2");
        assertThat(count("SELECT COUNT(*) FROM money_ledger_entry WHERE source_type='PAYMENT_CAPTURE' "
                + "AND source_id=UUID_TO_BIN(?)", fixture.paymentId().value())).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM notification WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) "
                + "AND kind='errand.order.paid' AND target_type='order' AND target_id=UUID_TO_BIN(?)",
                SCHOOL_A, requester.accountId, fixture.orderId().value()))
                .as("既有在途跑腿支付完成后，订单本人应收到付款通知").isEqualTo(1);
        Map<String, Object> paidNotice = jdbc.queryForMap(
                "SELECT BIN_TO_UUID(id) AS id,title_ciphertext,body_ciphertext FROM notification "
                        + "WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) AND kind='errand.order.paid' "
                        + "AND target_id=UUID_TO_BIN(?)",
                SCHOOL_A, requester.accountId, fixture.orderId().value());
        String noticeId = String.valueOf(paidNotice.get("id"));
        assertThat(cipher.decryptToText((byte[]) paidNotice.get("title_ciphertext"),
                "notification:" + noticeId + ":title")).isEqualTo("跑腿订单已付款");
        assertThat(cipher.decryptToText((byte[]) paidNotice.get("body_ciphertext"),
                "notification:" + noticeId + ":body")).contains("已付款，等待接单");

        double duplicateCountBefore = inboxDuplicateCount("feige.v2.money.queue");
        long outboxBeforeReplay = count("SELECT COUNT(*) FROM outbox_event WHERE aggregate_id=?",
                fixture.orderId().value());
        DomainEventEnvelope<?> replay = replayEnvelope(eventId);
        eventTransport.send(EventKind.PAYMENT_SUCCEEDED.queueName(), replay);
        awaitUntil("同一支付事件重投进入 money Inbox 幂等分支",
                () -> inboxDuplicateCount("feige.v2.money.queue") >= duplicateCountBefore + 1,
                "SELECT event_id,state,consumer_group,result_summary FROM inbox_event WHERE event_id='" + eventId + "'");
        assertThat(count("SELECT COUNT(*) FROM inbox_event WHERE event_id=? AND consumer_group=?", eventId,
                "feige.v2.money.queue")).isEqualTo(1);
        assertThat(errandOrderState(fixture.orderId())).isEqualTo("PAID/PAID/2");
        assertThat(count("SELECT COUNT(*) FROM money_ledger_entry WHERE source_type='PAYMENT_CAPTURE' "
                + "AND source_id=UUID_TO_BIN(?)", fixture.paymentId().value())).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM notification WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) "
                + "AND kind='errand.order.paid' AND target_type='order' AND target_id=UUID_TO_BIN(?)",
                SCHOOL_A, requester.accountId, fixture.orderId().value()))
                .as("重复投递不得重复通知").isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM outbox_event WHERE aggregate_id=?", fixture.orderId().value()))
                .isEqualTo(outboxBeforeReplay);
    }

    @Test
    @DisplayName("Rabbit CACHE listener 消费认证变化事件：真实 Redis 定向失效且 Inbox 重投幂等")
    @Timeout(value = 90, unit = java.util.concurrent.TimeUnit.SECONDS)
    void studentVerificationChangedReachesCacheListenerAndEvictsOnlyTargetAccount()
            throws EventTransport.TransportException {
        Session account = registerAndLogin(SCHOOL_A);
        PublicId accountId = PublicId.parse(account.accountId);
        PublicId otherAccountId = PublicId.random();
        PublicId contentId = PublicId.random();
        long policyVersion = schoolAccessPolicyRepository.findBySchoolId(SCHOOL_A)
                .map(com.feige.v2.identity.domain.SchoolAccessPolicy::policyVersion).orElse(1L);
        ContentCacheKeyFactory keys = new ContentCacheKeyFactory();
        List<String> targetKeys = keys.viewerVerificationChangeKeys(SCHOOL_A, policyVersion, accountId,
                ViewerClass.PENDING, List.of());
        String untouchedKey = keys.viewerVerificationChangeKeys(SCHOOL_A, policyVersion, otherAccountId,
                ViewerClass.PENDING, List.of()).getFirst();
        seedAuthorFeedKeys(targetKeys, contentId, accountId, policyVersion);
        seedAuthorFeedKeys(List.of(untouchedKey), contentId, otherAccountId, policyVersion);
        assertThat(targetKeys).isNotEmpty().allSatisfy(key -> assertThat(redis.hasKey(key)).isTrue());
        assertThat(redis.hasKey(untouchedKey)).isTrue();

        String eventId = java.util.UUID.randomUUID().toString();
        DomainEventEnvelope<JsonNode> event = DomainEventEnvelope.of(EventKind.STUDENT_VERIFICATION_CHANGED,
                eventId, PublicId.random().value(), SCHOOL_A, Instant.now(), "e2e-rabbit-cache-change",
                json.valueToTree(Map.of("verificationId", PublicId.random().value(),
                        "accountId", accountId.value(), "schoolId", SCHOOL_A,
                        "previousStatus", "PENDING", "status", "VERIFIED", "changedAt", Instant.now().toString(),
                        "policyVersion", policyVersion)));
        double duplicateCountBefore = inboxDuplicateCount(EventKind.STUDENT_VERIFICATION_CHANGED.queueName());
        try {
            // 2026-12-22 CI run #32 偶发：两次 send 都先于第一条处理时，prefetch 并发下第二条
            // 可能久等未进入幂等分支（30s 超时窗口内只看到一条 PROCESSED、重复计数不增）。
            // 先确认首条落 Inbox/PROCESSED，再发第二条同 eventId 报文，确定地走 alreadyProcessed
            // 重复分支；并发幂等/同载荷冲突仍由 InboxIdempotency/幂等专项用例覆盖。
            eventTransport.send(EventKind.STUDENT_VERIFICATION_CHANGED.queueName(), event);

            awaitUntil("Rabbit CACHE listener 必须将认证变化事件消费到 Inbox 并完成处理",
                    () -> count("SELECT COUNT(*) FROM inbox_event WHERE event_id = ? AND state = 'PROCESSED'",
                            eventId) == 1,
                    "SELECT event_id, state, consumer_group FROM inbox_event WHERE event_id = '" + eventId + "'");
            eventTransport.send(EventKind.STUDENT_VERIFICATION_CHANGED.queueName(), event);
            awaitUntil("CACHE 队列第二次 Rabbit 投递必须进入 Inbox 幂等分支",
                    () -> inboxDuplicateCount(EventKind.STUDENT_VERIFICATION_CHANGED.queueName())
                            >= duplicateCountBefore + 1,
                    "SELECT event_id, state, consumer_group FROM inbox_event WHERE event_id = '" + eventId + "'");

            assertThat(targetKeys).as("真实 CACHE listener 经 MySQL Inbox 调用生产 handler 后只删除目标账户作者流 key")
                    .allSatisfy(key -> assertThat(redis.hasKey(key)).isFalse());
            assertThat(redis.hasKey(untouchedKey)).as("同校另一账户缓存仍保留").isTrue();
            Map<String, Object> inbox = jdbc.queryForMap(
                    "SELECT consumer_group, state FROM inbox_event WHERE event_id = ?", eventId);
            assertThat(String.valueOf(inbox.get("consumer_group")))
                    .isEqualTo(EventKind.STUDENT_VERIFICATION_CHANGED.queueName());
            assertThat(String.valueOf(inbox.get("state"))).isEqualTo("PROCESSED");
        } finally {
            redis.delete(targetKeys);
            redis.delete(untouchedKey);
        }
    }

    @Test
    @DisplayName("认证审核真实上游闭环：审核 Outbox → Rabbit CACHE listener → 目标读者缓存失效")
    @Timeout(value = 150, unit = java.util.concurrent.TimeUnit.SECONDS)
    void verificationApprovalOutboxReachesCacheListenerAndEvictsTargetAccount() {
        Session account = registerAndLogin(SCHOOL_D);
        PublicId accountId = PublicId.parse(account.accountId);
        PublicId otherAccountId = PublicId.random();
        PublicId contentId = PublicId.random();
        Session administrator = registerAndLoginAdmin(SCHOOL_D);
        TotpCodes otp = bindTotp(administrator);
        changeAccessPolicy(administrator, SCHOOL_D, "OFF", "认证事件 Outbox 到缓存消费闭环 E2E", otp);
        long policyVersion = schoolAccessPolicyRepository.findBySchoolId(SCHOOL_D)
                .map(com.feige.v2.identity.domain.SchoolAccessPolicy::policyVersion).orElse(1L);
        ContentCacheKeyFactory keys = new ContentCacheKeyFactory();
        List<String> targetKeys = keys.viewerVerificationChangeKeys(SCHOOL_D, policyVersion, accountId,
                ViewerClass.PENDING, List.of());
        String untouchedKey = keys.viewerVerificationChangeKeys(SCHOOL_D, policyVersion, otherAccountId,
                ViewerClass.PENDING, List.of()).getFirst();
        seedAuthorFeedKeys(targetKeys, contentId, accountId, policyVersion);
        seedAuthorFeedKeys(List.of(untouchedKey), contentId, otherAccountId, policyVersion);

        try {
            String verificationId;
            try {
                verificationId = submitAndApproveVerification(account, administrator, otp);
            } catch (RuntimeException ex) {
                throw new AssertionError("真实审核动作应经 Outbox 产生认证变化事件", ex);
            }
            String eventId = awaitRows("SELECT event_id FROM outbox_event WHERE aggregate_id=? AND event_type=? "
                            + "ORDER BY created_at DESC LIMIT 1", verificationId,
                    EventKind.STUDENT_VERIFICATION_CHANGED.eventType()).stream()
                    .map(row -> String.valueOf(row.get("event_id"))).findFirst().orElse("");
            assertThat(eventId).as("审核事务必须持久化 STUDENT_VERIFICATION_CHANGED Outbox").isNotBlank();
            awaitUntil("OutboxDispatcher 必须把真实审核产生的事件发布到 broker",
                    () -> count("SELECT COUNT(*) FROM outbox_event WHERE event_id=? AND status='PUBLISHED'",
                            eventId) == 1,
                    "SELECT event_id, queue_name, status FROM outbox_event WHERE event_id='" + eventId + "'");
            awaitUntil("真实 Rabbit CACHE listener 必须处理审核产生的事件",
                    () -> count("SELECT COUNT(*) FROM inbox_event WHERE event_id=? AND state='PROCESSED'",
                            eventId) == 1,
                    "SELECT i.event_id, i.state, i.consumer_group, i.result_summary, "
                            + "(SELECT GROUP_CONCAT(error_message SEPARATOR ' | ') FROM dead_letter_event d "
                            + "WHERE d.event_id=i.event_id) AS dead_letter_errors FROM inbox_event i "
                            + "WHERE i.event_id='" + eventId + "'");
            awaitUntil("事件消费后只失效该认证账户旧读者类别的作者流 key",
                    () -> targetKeys.stream().noneMatch(redis::hasKey),
                    "SELECT event_id, state FROM inbox_event WHERE event_id='" + eventId + "'");

            assertThat(targetKeys).allSatisfy(key -> assertThat(redis.hasKey(key)).isFalse());
            assertThat(redis.hasKey(untouchedKey)).as("同校另一账户的缓存不得被误删").isTrue();
            Map<String, Object> inbox = jdbc.queryForMap(
                    "SELECT consumer_group, state FROM inbox_event WHERE event_id=?", eventId);
            assertThat(String.valueOf(inbox.get("consumer_group")))
                    .isEqualTo(EventKind.STUDENT_VERIFICATION_CHANGED.queueName());
            assertThat(String.valueOf(inbox.get("state"))).isEqualTo("PROCESSED");
        } finally {
            redis.delete(targetKeys);
            redis.delete(untouchedKey);
        }
    }

    @Test
    @DisplayName("学校策略发布真实闭环：策略 Outbox → Rabbit 搜索消费者 → 镜像升版与旧缓存失效")
    @Timeout(value = 180, unit = java.util.concurrent.TimeUnit.SECONDS)
    void accessPolicyPublishOutboxReindexesSearchMirrorAndEvictsOldCache() {
        Session administrator = registerAndLoginAdmin(SCHOOL_F);
        TotpCodes otp = bindTotp(administrator);
        changeAccessPolicy(administrator, SCHOOL_F, "OFF", "策略事件 E2E 开放认证申请", otp);
        Session author = registerAndLogin(SCHOOL_F);
        Session reader = registerAndLogin(SCHOOL_F);
        submitAndApproveVerification(author, administrator, otp);
        assertThat(reader.get("/api/v2/auth/me").body().path("verification").asText())
                .as("策略收紧场景使用未认证读者").isEqualTo("UNVERIFIED");

        long stalePolicyVersion = schoolAccessPolicyRepository.findBySchoolId(SCHOOL_F)
                .map(com.feige.v2.identity.domain.SchoolAccessPolicy::policyVersion).orElse(1L);
        String uniqueTail = "policy-search-cache-" + randomHex(8);
        String contentId = publishApprovedText(author, administrator,
                "学校策略变更需要重算这条搜索镜像。" + uniqueTail);
        byte[] contentKey = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                java.util.UUID.fromString(contentId));

        awaitUntil("真实内容发布事件应先写入当前学校策略版本的 MySQL 搜索镜像",
                () -> count("SELECT COUNT(*) FROM search_document_content WHERE content_id=? "
                        + "AND tenant_id=? AND policy_version=?", contentKey, SCHOOL_F, stalePolicyVersion) == 1,
                "SELECT tenant_id,policy_version,state FROM search_document_content WHERE content_id=UUID_TO_BIN('"
                        + contentId + "')");
        Response beforePolicyChange = reader.get("/api/v2/contents/" + contentId);
        assertThat(beforePolicyChange.status()).as("old policy read: %s", beforePolicyChange.body()).isEqualTo(200);
        assertThat(beforePolicyChange.body().path("accessGranted").asBoolean()).isTrue();
        assertThat(beforePolicyChange.body().path("body").asText()).contains(uniqueTail);
        String oldDetailKey = "v2:content:" + SCHOOL_F + ":" + stalePolicyVersion
                + ":UNVERIFIED:detail:" + contentId;
        assertThat(redis.hasKey(oldDetailKey)).as("先经 HTTP 真实读路径填入旧策略详情缓存").isTrue();

        JsonNode changed = changeAccessPolicy(administrator, SCHOOL_F, "VERIFIED_ONLY",
                "策略事件驱动搜索镜像重算 E2E", otp);
        long currentPolicyVersion = changed.path("policyVersion").asLong();
        assertThat(currentPolicyVersion).isEqualTo(stalePolicyVersion + 1);
        assertThat(jdbc.queryForObject("SELECT mode FROM school_access_policy WHERE school_id=?",
                String.class, SCHOOL_F)).isEqualTo("VERIFIED_ONLY");
        String eventId = awaitRows("SELECT event_id FROM outbox_event WHERE tenant_id=? AND aggregate_id=? "
                        + "AND event_type=? ORDER BY created_at DESC LIMIT 1",
                SCHOOL_F, String.valueOf(SCHOOL_F), EventKind.ACCESS_POLICY_CHANGED.eventType()).stream()
                .map(row -> String.valueOf(row.get("event_id"))).findFirst().orElse("");
        assertThat(eventId).as("真实策略发布事务必须写入 ACCESS_POLICY_CHANGED Outbox").isNotBlank();

        awaitUntil("策略 Outbox 应被真实 dispatcher 投递到 broker",
                () -> count("SELECT COUNT(*) FROM outbox_event WHERE event_id=? AND status='PUBLISHED'",
                        eventId) == 1,
                "SELECT event_id,event_type,queue_name,status FROM outbox_event WHERE event_id='" + eventId + "'");
        awaitUntil("ACCESS_POLICY_CHANGED 应由真实 Rabbit 搜索队列消费者处理完成",
                () -> count("SELECT COUNT(*) FROM inbox_event WHERE event_id=? AND state='PROCESSED'",
                        eventId) == 1,
                "SELECT event_id,state,consumer_group,result_summary FROM inbox_event WHERE event_id='"
                        + eventId + "'");
        awaitUntil("生产消费者必须将陈旧搜索镜像重写到当前策略版本",
                () -> count("SELECT COUNT(*) FROM search_document_content WHERE content_id=? "
                        + "AND tenant_id=? AND policy_version=?", contentKey, SCHOOL_F, currentPolicyVersion) == 1,
                "SELECT tenant_id,policy_version,state FROM search_document_content WHERE content_id=UUID_TO_BIN('"
                        + contentId + "')");
        awaitUntil("策略事件处理后旧版本详情缓存必须被定向删除", () -> !redis.hasKey(oldDetailKey),
                "SELECT event_id,state,result_summary FROM inbox_event WHERE event_id='" + eventId + "'");

        Response afterPolicyChange = reader.get("/api/v2/contents/" + contentId);
        assertThat(afterPolicyChange.status()).as("denied projection stays a normal content response")
                .isEqualTo(200);
        assertThat(afterPolicyChange.body().path("accessGranted").asBoolean())
                .as("school mode=VERIFIED_ONLY, reader=UNVERIFIED, response=%s", afterPolicyChange.body())
                .isFalse();
        assertThat(afterPolicyChange.body().has("body")).as("new policy must not return cached old body").isFalse();
        assertThat(afterPolicyChange.body().toString()).doesNotContain(uniqueTail);
        assertThat(afterPolicyChange.body().path("excerpt").asText()).isEqualTo("[内容因学生认证策略不可见]");
    }

    private void seedAuthorFeedKeys(List<String> cacheKeys, PublicId contentId, PublicId exposedAuthorId,
                                    long policyVersion) {
        for (String key : cacheKeys) {
            String viewerClass = key.substring(("v2:content:" + SCHOOL_A + ":" + policyVersion + ":").length(),
                    key.indexOf(":list:author:"));
            contentCache.put(key, new ContentCachePort.CachedProjection(contentId, policyVersion, viewerClass,
                    true, false, "cached-author-feed", exposedAuthorId, "student", "VERIFIED", Instant.now()),
                    Duration.ofMinutes(5));
        }
    }


    @Test
    @DisplayName("Rabbit 真消费跑腿接单事件：通知只落发布者收件箱，重复投递不重复建通知")
    @Timeout(value = 90, unit = java.util.concurrent.TimeUnit.SECONDS)
    void errandAcceptedEventReachesPublisherNotificationExactlyOnce() throws EventTransport.TransportException {
        PublicId orderId = PublicId.random();
        PublicId riderId = PublicId.random();
        PublicId publisherId = PublicId.random();
        String eventId = java.util.UUID.randomUUID().toString();
        DomainEventEnvelope<Map<String, Object>> event = new DomainEventEnvelope<>(eventId,
                EventKind.ERRAND_ACCEPTED.eventType(), EventKind.ERRAND_ACCEPTED.eventVersion(),
                "errand_order", orderId.value(), SCHOOL_A, java.time.Instant.now(), "errand-notice-e2e",
                EventKind.ERRAND_ACCEPTED.producer(), Map.of(
                        "orderId", orderId.value(),
                        "riderId", riderId.value(),
                        "publisherId", publisherId.value(),
                        "tenantId", SCHOOL_A), Map.of());

        double duplicateCountBefore = inboxDuplicateCount();
        eventTransport.send("feige.v2.trade.queue", event);
        eventTransport.send("feige.v2.trade.queue", event);

        awaitUntil("Rabbit trade listener 必须消费跑腿接单事件并推进 Inbox",
                () -> count("SELECT COUNT(*) FROM inbox_event WHERE event_id = ? AND state = 'PROCESSED'",
                        eventId) == 1,
                "SELECT event_id, state, consumer_group FROM inbox_event WHERE event_id = '" + eventId + "'");
        awaitUntil("处理结论必须为发布者产生唯一一条跑腿接单通知",
                () -> count("SELECT COUNT(*) FROM notification WHERE event_id = ?",
                        eventId) == 1,
                "SELECT BIN_TO_UUID(recipient_id), tenant_id, kind, target_type, BIN_TO_UUID(target_id) "
                        + "FROM notification WHERE event_id = '" + eventId + "'");
        awaitUntil("第二次 Rabbit 投递必须到达消费侧 Inbox 幂等分支",
                () -> inboxDuplicateCount() >= duplicateCountBefore + 1,
                "SELECT event_id, state, consumer_group FROM inbox_event WHERE event_id = '" + eventId + "'");

        Map<String, Object> notice = jdbc.queryForMap(
                "SELECT BIN_TO_UUID(recipient_id) AS recipient_id, tenant_id, kind, target_type, "
                        + "BIN_TO_UUID(target_id) AS target_id, title_ciphertext "
                        + "FROM notification WHERE event_id = ?", eventId);
        assertThat(String.valueOf(notice.get("recipient_id"))).isEqualTo(publisherId.value());
        assertThat(((Number) notice.get("tenant_id")).longValue()).isEqualTo(SCHOOL_A);
        assertThat(String.valueOf(notice.get("kind"))).isEqualTo("ERRAND_ACCEPTED");
        assertThat(String.valueOf(notice.get("target_type"))).isEqualTo("errand_order");
        assertThat(String.valueOf(notice.get("target_id"))).isEqualTo(orderId.value());
        assertThat((byte[]) notice.get("title_ciphertext")).isNotEmpty();
        assertThat(count("SELECT COUNT(*) FROM notification WHERE event_id = ? AND recipient_id = UUID_TO_BIN(?)",
                eventId, riderId.value())).as("接单骑手是操作者，不是接单通知收件人").isZero();
        assertThat(count("SELECT COUNT(*) FROM notification WHERE event_id = ?", eventId))
                .as("同一 eventId 的 Rabbit 重投必须由 Inbox/通知幂等收敛为一行").isEqualTo(1);
    }

    private double inboxDuplicateCount() {
        return inboxDuplicateCount("feige.v2.trade.queue");
    }

    private double inboxDuplicateCount(String consumerGroup) {
        var counter = context.getBean(io.micrometer.core.instrument.MeterRegistry.class)
                .find("feige_v2_inbox_duplicate_total")
                .tag("consumer_group", consumerGroup)
                .counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    @DisplayName("Rabbit 真消费跑腿认证和定向邀约事件：通知只落骑手收件箱，重复投递幂等")
    @Timeout(value = 90, unit = java.util.concurrent.TimeUnit.SECONDS)
    void errandRiderEventsReachOnlyTheirIntendedRecipientsExactlyOnce()
            throws EventTransport.TransportException {
        PublicId approvedRiderId = PublicId.random();
        PublicId deniedRiderId = PublicId.random();
        PublicId invitedRiderId = PublicId.random();
        PublicId invitedOrderId = PublicId.random();
        PublicId invitedInviteId = PublicId.random();
        String approvedEventId = java.util.UUID.randomUUID().toString();
        String deniedEventId = java.util.UUID.randomUUID().toString();
        String invitedEventId = java.util.UUID.randomUUID().toString();

        DomainEventEnvelope<Map<String, Object>> approved = new DomainEventEnvelope<>(approvedEventId,
                EventKind.ERRAND_RIDER_APPROVED.eventType(), EventKind.ERRAND_RIDER_APPROVED.eventVersion(),
                EventKind.ERRAND_RIDER_APPROVED.aggregateType(), approvedRiderId.value(), SCHOOL_A,
                java.time.Instant.now(), "errand-rider-notification-e2e",
                EventKind.ERRAND_RIDER_APPROVED.producer(), Map.of("tenantId", SCHOOL_A), Map.of());
        DomainEventEnvelope<Map<String, Object>> denied = new DomainEventEnvelope<>(deniedEventId,
                EventKind.ERRAND_RIDER_DENIED.eventType(), EventKind.ERRAND_RIDER_DENIED.eventVersion(),
                EventKind.ERRAND_RIDER_DENIED.aggregateType(), deniedRiderId.value(), SCHOOL_A,
                java.time.Instant.now(), "errand-rider-notification-e2e",
                EventKind.ERRAND_RIDER_DENIED.producer(),
                Map.of("tenantId", SCHOOL_A, "reason", "证件照片不清晰"), Map.of());
        DomainEventEnvelope<Map<String, Object>> invited = new DomainEventEnvelope<>(invitedEventId,
                EventKind.ERRAND_RIDER_INVITED.eventType(), EventKind.ERRAND_RIDER_INVITED.eventVersion(),
                EventKind.ERRAND_RIDER_INVITED.aggregateType(), invitedInviteId.value(), SCHOOL_A,
                java.time.Instant.now(), "errand-rider-notification-e2e",
                EventKind.ERRAND_RIDER_INVITED.producer(), Map.of(
                        "tenantId", SCHOOL_A,
                        "orderId", invitedOrderId.value(),
                        "riderId", invitedRiderId.value(),
                        "inviteId", invitedInviteId.value(),
                        "orderNo", "E202612020001",
                        "ttlMinutes", "360"), Map.of());
        assertThat(invited.aggregateType()).isEqualTo("errand_rider_invite");
        assertThat(invited.aggregateId()).isEqualTo(invitedInviteId.value());
        assertThat(invited.payload()).containsEntry("inviteId", invitedInviteId.value());
        List<DomainEventEnvelope<Map<String, Object>>> events = List.of(approved, denied, invited);
        double duplicateCountBefore = inboxDuplicateCount();

        for (DomainEventEnvelope<Map<String, Object>> event : events) {
            eventTransport.send("feige.v2.trade.queue", event);
            eventTransport.send("feige.v2.trade.queue", event);
        }

        for (String eventId : List.of(approvedEventId, deniedEventId, invitedEventId)) {
            awaitUntil("Rabbit trade listener 必须处理事件并推进 Inbox: " + eventId,
                    () -> count("SELECT COUNT(*) FROM inbox_event WHERE event_id = ? AND state = 'PROCESSED'",
                            eventId) == 1,
                    "SELECT event_id, state, consumer_group FROM inbox_event WHERE event_id = '" + eventId + "'");
        }
        awaitUntil("三类重复 Rabbit delivery 均必须进入 Inbox 幂等分支",
                () -> inboxDuplicateCount() >= duplicateCountBefore + events.size(),
                "SELECT event_id, state, consumer_group FROM inbox_event "
                        + "WHERE event_id IN ('" + approvedEventId + "','" + deniedEventId + "','" + invitedEventId
                        + "')");

        assertErrandNotification(approvedEventId, approvedRiderId, "RIDER_CERT", "rider_profile", approvedRiderId,
                "骑手认证已通过", "骑手认证已通过，可开始接单");
        assertErrandNotification(deniedEventId, deniedRiderId, "RIDER_CERT", "rider_profile", deniedRiderId,
                "骑手认证未通过", "骑手认证未通过：证件照片不清晰");
        assertErrandNotification(invitedEventId, invitedRiderId, "ERRAND_RIDER_INVITE", "errand_order",
                invitedOrderId, "有人点名请你接单", "订单 E202612020001 邀你接单，请在 360 分钟内回应");
    }

    private void assertErrandNotification(String eventId, PublicId recipientId, String kind,
            String targetType, PublicId targetId, String expectedTitle, String expectedBody) {
        assertThat(count("SELECT COUNT(*) FROM notification WHERE event_id = ?", eventId))
                .as("每个跑腿通知事件只能写一条收件人事实").isEqualTo(1);
        Map<String, Object> notice = jdbc.queryForMap(
                "SELECT BIN_TO_UUID(id) AS id, BIN_TO_UUID(recipient_id) AS recipient_id, tenant_id, kind, target_type, "
                        + "BIN_TO_UUID(target_id) AS target_id, title_ciphertext, body_ciphertext "
                        + "FROM notification WHERE event_id = ?", eventId);
        assertThat(String.valueOf(notice.get("recipient_id"))).isEqualTo(recipientId.value());
        assertThat(((Number) notice.get("tenant_id")).longValue()).isEqualTo(SCHOOL_A);
        assertThat(String.valueOf(notice.get("kind"))).isEqualTo(kind);
        assertThat(String.valueOf(notice.get("target_type"))).isEqualTo(targetType);
        assertThat(String.valueOf(notice.get("target_id"))).isEqualTo(targetId.value());
        String notificationId = String.valueOf(notice.get("id"));
        assertThat(cipher.decryptToText((byte[]) notice.get("title_ciphertext"),
                "notification:" + notificationId + ":title")).isEqualTo(expectedTitle);
        assertThat(cipher.decryptToText((byte[]) notice.get("body_ciphertext"),
                "notification:" + notificationId + ":body")).isEqualTo(expectedBody);
    }


    @Test
    @DisplayName("畸形报文经真容器交 DLX：原件必须落在 feige.v2.search.dlq（台账 §50.3 的 ack 模式缺口就藏在这条分支后面）")
    @Timeout(value = 90, unit = java.util.concurrent.TimeUnit.SECONDS)
    void malformedMessageIsDeadLetteredByTheRealContainer() throws Exception {
        // 只有事件 ID 头、其余必填头一律不给：decode 必然判畸形。这类报文永远不可能变合法，
        // 唯一正确的处置是 nack(requeue=false) 让它进 DLX——原件必须在死信队列里取得到。
        String eventId = java.util.UUID.randomUUID().toString();
        byte[] body = "not-a-sealed-payload".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try (Connection connection = rabbitConnectionFactory.createConnection();
             com.rabbitmq.client.Channel channel = connection.createChannel(false)) {
            com.rabbitmq.client.AMQP.BasicProperties headers =
                    new com.rabbitmq.client.AMQP.BasicProperties.Builder()
                            .headers(Map.of(com.feige.v2.infrastructure.rabbit.RabbitEventPublisher.HEADER_EVENT_ID,
                                    eventId))
                            .build();
            channel.basicPublish("", "feige.v2.search.queue", headers, body);
        }

        // W8 复验（HEAD=7d9155b3 首跑即红）：`feige.v2.search.dlq` 在同一个台架运行里不是只有我们
        // 这一条——更早被死信的真实事件原件（sealed 报文）会排在前面，"取第一条并判等"必然误伤，
        // 而且它判的还不是自己那条。改成按我们显式写上的 event-id 头认领，别人的原件 ack 掉继续找，
        // 并把它的 event-type 留下——"有别的原件"只是现象，"是哪个契约路径在被死信"才是可交接的事实。
        byte[] retrieved = null;
        java.util.List<String> foreign = new java.util.ArrayList<>();
        for (int attempt = 0; attempt < 120 && retrieved == null; attempt++) {
            try (Connection connection = rabbitConnectionFactory.createConnection();
                 com.rabbitmq.client.Channel channel = connection.createChannel(false)) {
                for (int pick = 0; pick < 10 && retrieved == null; pick++) {
                    com.rabbitmq.client.GetResponse got = channel.basicGet("feige.v2.search.dlq", false);
                    if (got == null) {
                        break;
                    }
                    String seenId = headerOf(got,
                            com.feige.v2.infrastructure.rabbit.RabbitEventPublisher.HEADER_EVENT_ID);
                    if (eventId.equals(seenId)) {
                        retrieved = got.getBody();
                    } else {
                        foreign.add(headerOf(got,
                                com.feige.v2.infrastructure.rabbit.RabbitEventPublisher.HEADER_EVENT_TYPE)
                                + "#" + (seenId.length() > 8 ? seenId.substring(0, 8) : seenId)
                                // 成因要由 broker 自己说，不能由读代码的人推：x-death 的 reason 分得开
                                // "消费者 nack(requeue=false)"（会落 dead_letter_event 授权台账）与
                                // "队列 x-delivery-limit 到数后 broker 收走"（授权台账里一行都没有）。
                                + xDeathOf(got));
                    }
                    channel.basicAck(got.getEnvelope().getDeliveryTag(), false);
                }
                if (retrieved == null) {
                    pause(500);
                }
            }
        }
        if (!foreign.isEmpty()) {
            // 不拿它当判据（这条用例证的是"畸形必进 DLX"），但必须留痕：真事件被死信是另一码事。
            System.out.println("[dlx-audit] 在本用例那条畸形报文之前，DLQ 里排着 " + foreign.size()
                    + " 条非本用例的死信原件（event-type#event-id 前 8 位）=" + foreign);
        }
        assertThat(new String(retrieved == null ? new byte[0] : retrieved, java.nio.charset.StandardCharsets.UTF_8))
                .as("原件必须由真容器 nack 进 DLX。EventDeliveryIT 用 basicGet 手工驱动，量不到真容器这一格；"
                        + "而容器缺省 AUTO ack 时每条消息处理完都会被容器再 ack 一次，"
                        + "broker 以 406 unknown delivery tag 关通道——台账 §50 实测。")
                .isEqualTo("not-a-sealed-payload");
        assertThat(count("SELECT COUNT(*) FROM inbox_event WHERE event_id = ?", eventId))
                .as("畸形报文不可能建立 Inbox 事实").isZero();
    }

    /**
     * 死信必须按分类 1:1 落到自己那条 DLQ（台账 §66）。
     *
     * <p>{@code feige.v2.dlx} 曾经是 {@code fanout} 且 8 条绑定的路由键全为空串——fanout 无条件
     * 忽略路由键、把消息投给每一条绑定，本轮在隔离节点实测"1 条死信 → 8 条 DLQ 各 1 份副本"。
     * 代价不只是存储：资金事件的原件会同时躺在搜索/统计等 7 条与它无关的队列里（重放只按
     * 自己那条 DLQ 找，其余 7 份永远没人清），而 {@code V2DlqNotEmpty} 按 {@code feige.v2.*.dlq}
     * 正则覆盖全部死信队列，于是同一次死信叫醒 8 次。
     *
     * <p>判据<b>不数队列深度</b>：同一颗 broker 里别的用例也在死信，按深度判会把别人的读数算成
     * 自己的（§51.8 栽过的同一类坑）。改成按 event-id 逐条 DLQ 认领——8 个分类各投 1 条，
     * 每条只允许出现在"它自己那条 DLQ"。扫描时看过的每条都用 {@code nack(requeue=true)} 放回，
     * 所以这条用例既不销毁别人的原件，也不依赖别人的原件不在。
     *
     * <p>投的是"畸形报文 + TTL=1ms"：broker 到期、真容器 nack、本用例自己 nack 三条路都以同一
     * 分类收尾，谁先到 DLX 都算。刻意不写成"该队列今天没有消费者"——那样将来给 money/ai
     * 接上消费者，这条用例会变成一条靠时序才绿的用例。
     */
    @Test
    @DisplayName("死信按分类 1:1：8 个分类各死信一次，原件只出现在自己那条 DLQ")
    @Timeout(value = 180, unit = java.util.concurrent.TimeUnit.SECONDS)
    void eachDeadLetterLandsInExactlyItsOwnQueue() throws Exception {
        Map<String, EventKind.Category> ownerOfEventId = new LinkedHashMap<>();
        String foreignEventId = "foreign-" + java.util.UUID.randomUUID();
        try (Connection connection = rabbitConnectionFactory.createConnection();
             com.rabbitmq.client.Channel channel = connection.createChannel(false)) {
            // 模拟同一 broker 上其他事件已经留下的 DLQ 原件。它必须排在本用例 stats 原件前面；
            // 扫描器若读取后立即 requeue，就会反复命中队首而永远看不到后续消息。
            channel.basicPublish("", EventKind.Category.STATS.deadLetterQueueName(),
                    new com.rabbitmq.client.AMQP.BasicProperties.Builder()
                            .headers(Map.of(com.feige.v2.infrastructure.rabbit.RabbitEventPublisher
                                    .HEADER_EVENT_ID, foreignEventId))
                            .deliveryMode(2)
                            .build(),
                    "pre-existing-dead-letter".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            for (EventKind.Category category : EventKind.Category.values()) {
                String eventId = java.util.UUID.randomUUID().toString();
                channel.basicPublish("", category.queueName(),
                        new com.rabbitmq.client.AMQP.BasicProperties.Builder()
                                .headers(Map.of(com.feige.v2.infrastructure.rabbit.RabbitEventPublisher
                                        .HEADER_EVENT_ID, eventId))
                                // 队列上挂着 x-dead-letter-exchange：TTL 到期就由 broker 按队列参数投出去，
                                // 不需要有人先消费它。投递侧的畸形报文头保证"真被消费者抢到了也只进同一条 DLQ"。
                                .expiration("1")
                                .deliveryMode(2)
                                .build(),
                        "not-a-sealed-payload".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                ownerOfEventId.put(eventId, category);
            }
        }
        assertThat(ownerOfEventId).as("分母必须是 8 个分类，少一个就有分类没被判到")
                .hasSize(EventKind.Category.values().length);

        Map<String, java.util.Set<String>> queuesHolding = new LinkedHashMap<>();
        ownerOfEventId.keySet().forEach(id -> queuesHolding.put(id, new java.util.LinkedHashSet<>()));
        Map<String, java.util.Set<String>> observedIdsByQueue = new LinkedHashMap<>();
        for (EventKind.Category category : EventKind.Category.values()) {
            observedIdsByQueue.put(category.deadLetterQueueName(), new java.util.LinkedHashSet<>());
        }
        try {
            awaitUntil("8 条死信原件都要能在某条 DLQ 里被认领到（不能有一条永远不出现）",
                    () -> {
                        scanAllDeadLetterQueues(queuesHolding, observedIdsByQueue);
                        return queuesHolding.values().stream().noneMatch(java.util.Set::isEmpty);
                    },
                    "SELECT event_id, state, consumer_group FROM inbox_event ORDER BY first_seen_at DESC LIMIT 5");
        } catch (AssertionError failure) {
            throw new AssertionError(failure.getMessage() + System.lineSeparator()
                    + "  expectedIds=" + ownerOfEventId.keySet() + System.lineSeparator()
                    + "  observedIdsByQueue=" + observedIdsByQueue, failure);
        }
        // 全部命中之后再扫一轮：fanout 的副本是同一次路由动作产生的，理论上不会迟到，
        // 但"只在自己那条"这条判据不能建立在"我扫的那一刻恰好没有"上。
        observedIdsByQueue.values().forEach(java.util.Set::clear);
        scanAllDeadLetterQueues(queuesHolding, observedIdsByQueue);
        assertThat(observedIdsByQueue.get(EventKind.Category.STATS.deadLetterQueueName()))
                .as("扫描完成后，队首预置的其他死信原件仍应留在原 DLQ")
                .contains(foreignEventId);

        queuesHolding.forEach((eventId, queues) -> assertThat(queues)
                .as("原件 %s（分类 %s）出现在这些 DLQ 里；期望且只期望它自己那一条 %s",
                        eventId, ownerOfEventId.get(eventId), ownerOfEventId.get(eventId).deadLetterQueueName())
                .containsExactly(ownerOfEventId.get(eventId).deadLetterQueueName()));
    }

    /** 逐条 DLQ 非破坏性扫描：认领目标 event-id，看过的每条都 nack(requeue=true) 放回原队列。 */
    private void scanAllDeadLetterQueues(Map<String, java.util.Set<String>> queuesHolding,
            Map<String, java.util.Set<String>> observedIdsByQueue) {
        try (Connection connection = rabbitConnectionFactory.createConnection()) {
            com.rabbitmq.client.Channel channel = connection.createChannel(false);
            for (EventKind.Category category : EventKind.Category.values()) {
                String queue = category.deadLetterQueueName();
                int readyAtScanStart = channel.queueDeclarePassive(queue).getMessageCount();
                java.util.List<Long> deliveriesToRequeue = new java.util.ArrayList<>();
                for (int pick = 0; pick < readyAtScanStart; pick++) {
                    com.rabbitmq.client.GetResponse got = channel.basicGet(queue, false);
                    if (got == null) {
                        break;
                    }
                    String seenId = headerOf(got,
                            com.feige.v2.infrastructure.rabbit.RabbitEventPublisher.HEADER_EVENT_ID);
                    observedIdsByQueue.get(queue).add(seenId);
                    java.util.Set<String> buckets = queuesHolding.get(seenId);
                    if (buckets != null) {
                        buckets.add(queue);
                    }
                    // 暂存本队列已认领的消息，等遍历到后续项后再放回；读一条就 requeue 会把队首
                    // 立即推回队首，循环反复看到同一条，遮住该 DLQ 中其余原件。
                    deliveriesToRequeue.add(got.getEnvelope().getDeliveryTag());
                }
                for (Long deliveryTag : deliveriesToRequeue) {
                    channel.basicNack(deliveryTag, false, true);
                }
            }
            channel.close();
        } catch (Exception ex) {
            throw new IllegalStateException("扫描死信队列失败（判据宁可红也不要在异常上假装通过）", ex);
        }
    }

    /**
     * 运维配的 {@code spring.rabbitmq.listener.simple.*} 必须真的走到线上（台账 §50.5 的收口）。
     *
     * <p>判据取在 <b>broker 侧</b>而不是容器对象上：Spring AMQP 对 prefetch / 并发数没有 public
     * getter，在 Java 侧断言只能靠反射（那就是自证）。而 {@code rabbitmqctl} 读到的是 AMQP 帧
     * 实际协商出来的数——手搓容器（缺省 prefetch 250、并发 1）与走工厂的容器在这里必然分开。
     *
     * <p>只断言并发<b>下限</b>：quorum 队列空闲时 Spring AMQP 的缩放器不会把消费者加到
     * {@code max-concurrency}，把上限写进判据会变成一条靠负载时序才绿的用例。
     * 另注：money/trade/job 三条队列在 definitions.json 里带 {@code x-single-active-consumer=true}，
     * broker 仍会登记 concurrency 颗消费者、只放一颗活跃 ⇒ 这里数的是"注册数"，
     * 不是"活跃数"（要量活跃得读 {@code list_consumers} 的 active 列，那是 rabbitmq 自己的特性）。
     */
    @Test
    @DisplayName("真 broker 读数：每条登记队列有 concurrency 个消费者，消费者通道的 prefetch 等于配置值")
    @Timeout(value = 90, unit = java.util.concurrent.TimeUnit.SECONDS)
    void listenerConsumersCarryConfiguredPrefetchAndConcurrency() {
        var simple = context.getBean(org.springframework.boot.amqp.autoconfigure.RabbitProperties.class)
                .getListener().getSimple();
        assertThat(simple.getPrefetch())
                .as("前提自证：yml 不给 prefetch 就没有对照面（容器会停在缺省 250，正是 §50.5 的读数）")
                .isNotNull();
        assertThat(simple.getConcurrency())
                .as("前提自证：yml 不给 concurrency 就没有对照面").isNotNull();

        var containers = context.getBean(
                com.feige.v2.bootstrap.config.V2EventConsumerConfiguration.EventConsumerContainers.class);
        List<String> queues = new ArrayList<>();
        containers.containers().forEach(container -> queues.addAll(List.of(container.getQueueNames())));
        assertThat(queues).as("登记表为空时这条断言会在空集上空转，必须先有分母").isNotEmpty();

        int expectedConsumers = simple.getConcurrency();
        int expectedPrefetch = simple.getPrefetch();
        awaitUntil("每条队列的消费者数必须升到配置的并发下限（当前期望 " + expectedConsumers + "）",
                () -> {
                    Map<String, List<Integer>> byQueue = consumersByQueue();
                    return queues.stream().allMatch(queue
                            -> byQueue.getOrDefault(queue, List.of()).size() >= expectedConsumers);
                },
                "SELECT event_id, state, consumer_group FROM inbox_event ORDER BY first_seen_at DESC LIMIT 5");
        Map<String, List<Integer>> byQueue = consumersByQueue();
        for (String queue : queues) {
            assertThat(byQueue.getOrDefault(queue, List.of()))
                    .as("队列 %s：消费者数=spring.rabbitmq.listener.simple.concurrency(%d)，"
                                    + "每个消费者的 prefetch=spring.rabbitmq.listener.simple.prefetch(%d)。"
                                    + "读到 250 就说明容器又是手搓的（不读配置），读到 1 个消费者同理——台账 §50.5",
                            queue, expectedConsumers, expectedPrefetch)
                    .hasSizeGreaterThanOrEqualTo(expectedConsumers)
                    .containsOnly(expectedPrefetch);
        }
    }


    @Test
    @DisplayName("ES 缺席时 search.indexUpsert 要记账跳过，不能把每次发布都推进死信队列")
    void indexUpsertDegradesInsteadOfDeadLettering() {
        Session author = registerAndLogin(SCHOOL_A);
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        String contentId = publishApprovedText(author, admin, "会触发索引镜像的内容 " + randomHex(6));

        java.util.Map<String, Object> inbox = java.util.Map.of();
        for (int second = 0; second < 60; second++) {
            // 只能经 outbox 认领：Inbox 现在保留真实 event_type / aggregate_id，
            // 这里仍通过 outbox 交叉约束事件来源，避免把同一 contentId 的其他事件误认成目标事件。
            var rows = jdbc.queryForList("SELECT i.event_id, i.consumer_group, i.state, i.result_summary, i.attempts "
                    + "FROM inbox_event i JOIN outbox_event o ON o.event_id = i.event_id "
                    + "WHERE o.event_type = 'search.indexUpsert' AND o.aggregate_id = ? ORDER BY i.first_seen_at",
                    contentId);
            if (!rows.isEmpty()) {
                inbox = rows.get(0);
                // 行出现 ≠ 已处理：InboxConsumerTemplate 先登记 RECEIVED、处理后才 CAS 到 PROCESSED，
                // 只等"有行"会稳定读到 attempts=0 的中间态。这里只认终态（PROCESSED / FAILED），
                // 60 秒内停在 RECEIVED 则按下面的断言失败报出——那是"消费者没推进"，不是竞态。
                Object state = inbox.get("state");
                if ("PROCESSED".equals(state) || "FAILED".equals(state)) {
                    break;
                }
            }
            pause(1_000);
        }
        if (inbox.isEmpty()) {
            // 当场分辨"事件根本没发"与"发了但没认出来"：outbox 侧的行是独立事实。
            throw new AssertionError("60s 内没有这条发布的 search.indexUpsert 的 Inbox 事实；outbox 侧同期行="
                    + jdbc.queryForList("SELECT event_id, event_type, status, attempts, last_error FROM outbox_event "
                            + "WHERE aggregate_id = ? ORDER BY created_at", contentId));
        }
        assertThat(String.valueOf(inbox.get("state")))
                .as("ES 缺席是出厂默认形态（feige.v2.search.enabled=false），这条分支必须和兄弟分支一样记账跳过，"
                        + "而不是抛 SearchUnavailableException 把原件送进 DLQ。Inbox 现场："
                        + "consumer_group=%s result_summary=%s attempts=%s",
                        inbox.get("consumer_group"), inbox.get("result_summary"), inbox.get("attempts"))
                .isEqualTo("PROCESSED");
        assertThat(String.valueOf(inbox.get("result_summary")))
                .as("降级要留在结论里（对齐其余三条分支的 degraded 口径）；当前 attempts=%s",
                        inbox.get("attempts"))
                .contains("degraded");
    }


    // ------------------------------------------------------------------ 辅助

    /**
     * 取 AMQP 头并转成字符串：短串头是 {@code String}，长串头是 {@code LongString}，
     * 有些客户端版本会把 {@code byte[]} 直接交回来——三种形状都得认，否则"没头"和"读不出头"分不清。
     */
    private static String headerOf(com.rabbitmq.client.GetResponse response, String name) {
        if (response.getProps() == null || response.getProps().getHeaders() == null) {
            return "<无头>";
        }
        Object value = response.getProps().getHeaders().get(name);
        if (value == null) {
            return "<缺头:" + name + '>';
        }
        if (value instanceof byte[] raw) {
            return new String(raw, java.nio.charset.StandardCharsets.UTF_8);
        }
        return String.valueOf(value);
    }

    /**
     * broker 给的死信成因（{@code x-death[0]} 的 reason/count/queue）。
     *
     * <p>刻意**只认 Map 这一种形状并且认不出时如实报类名**：amqp-client 5.25 把 x-death 解成
     * {@code List<Map>}（V1 的 {@code MessageProperties#getXDeathHeader} 同一口径），
     * 但这是一条 trace 而不是判据——把"读不出来"伪装成"没有死信履历"比打印一个陌生类名恶劣得多。
     */
    private static String xDeathOf(com.rabbitmq.client.GetResponse response) {
        if (response.getProps() == null || response.getProps().getHeaders() == null) {
            return "<无 x-death>";
        }
        Object raw = response.getProps().getHeaders().get("x-death");
        if (!(raw instanceof java.util.List<?> deaths) || deaths.isEmpty()) {
            return "<无 x-death:" + raw + ">";
        }
        if (!(deaths.get(0) instanceof java.util.Map<?, ?> death)) {
            return "<x-death 形状不认识:" + deaths.get(0).getClass().getName() + ">";
        }
        return "{reason=" + death.get("reason") + ", count=" + death.get("count")
                + ", queue=" + death.get("queue") + "}";
    }

    private JsonNode readDefinitions() {
        try {
            return json.readTree(DEFINITIONS.toFile());
        } catch (JacksonException ex) {
            throw new IllegalStateException("读不到 definitions.json: " + DEFINITIONS, ex);
        }
    }

    private static List<String> queueNames(JsonNode definitions) {
        return StreamSupport.stream(definitions.path("queues").spliterator(), false)
                .map(node -> node.path("name").asText()).toList();
    }

    private PublicId seedSecondhandPaymentFixture(String buyerId) {
        PublicId orderId = PublicId.random();
        PublicId listingId = PublicId.random();
        jdbc.update("INSERT INTO secondhand_order (id, tenant_id, order_no, item_title, listing_id, buyer_id, "
                        + "seller_id, amount_minor, currency, paid_minor, refunded_minor, order_state, payment_state, "
                        + "shipping_state, escrow_state, settlement_state, version, created_at, updated_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, ?, 'event callback fixture', UUID_TO_BIN(?), UUID_TO_BIN(?), "
                        + "UUID_TO_BIN(?), 1200, 'CNY', 0, 0, 'RESERVED', 'UNPAID', 'NOT_SHIPPED', 'NONE', "
                        + "'NOT_SETTLED', 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                orderId.value(), SCHOOL_A, "SH-EVENT-" + orderId.value().substring(24), listingId.value(),
                buyerId, PublicId.random().value());

        jdbc.update("INSERT INTO secondhand_listing_reservation (id, tenant_id, listing_id, order_id, quantity, "
                        + "idempotency_key, state, expires_at, created_at, updated_at) VALUES "
                        + "(UUID_TO_BIN(?), ?, UUID_TO_BIN(?), UUID_TO_BIN(?), 1, ?, 'ACTIVE', "
                        + "DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 15 MINUTE), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                PublicId.random().value(), SCHOOL_A, listingId.value(), orderId.value(),
                "fixture-reservation-" + orderId.value());

        PublicId wallet = PublicId.random();
        String escrowId = ensurePlatformEscrowAccount();
        jdbc.update("INSERT INTO ledger_account (id, tenant_id, kind, owner_id, currency, balance_minor, "
                        + "frozen_minor, version, frozen, account_nature, opened_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, 'USER_WALLET', UUID_TO_BIN(?), 'CNY', 0, 0, 1, 0, "
                        + "'LIABILITY', UTC_TIMESTAMP(6))",
                wallet.value(), SCHOOL_A, buyerId);
        jdbc.update("INSERT INTO wallet_account (account_id, tenant_id, wallet_ledger_id, available_minor, "
                        + "frozen_minor, version, updated_at) VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), 0, 0, 1, "
                        + "UTC_TIMESTAMP(6))", wallet.value(), SCHOOL_A, wallet.value());
        seededPaymentId = PublicId.random();
        jdbc.update("INSERT INTO payment_order (id, tenant_id, payer_id, biz_type, biz_id, amount_minor, "
                        + "currency, state, channel, merchant_id, out_trade_no, idempotency_key, wallet_account_id, "
                        + "payee_account_id, expires_at, created_at, updated_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), 'SECONDHAND', UUID_TO_BIN(?), 1200, 'CNY', "
                        + "'CREATED', 'TIANQUE', ?, ?, ?, UUID_TO_BIN(?), UUID_TO_BIN(?), "
                        + "DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 15 MINUTE), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                seededPaymentId.value(), SCHOOL_A, buyerId, orderId.value(), TIANQUE_MERCHANT,
                seededPaymentId.value(), "historical-tianque-secondhand-" + seededPaymentId.value(),
                wallet.value(), escrowId);
        return orderId;
    }

    private ErrandPaymentFixture seedErrandPaymentFixture(String requesterId) {
        PublicId orderId = PublicId.random();
        PublicId campusId = PublicId.random();
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, requester_id, campus_id, "
                        + "required_rider_tier, distance_meters, service_window_start, service_window_end, "
                        + "service_type, fee_minor, paid_minor, refunded_minor, currency, pickup_point, "
                        + "deliver_to_point, order_state, payment_state, settlement_state, accept_window_minutes, "
                        + "pickup_window_minutes, delivery_window_minutes, version, created_at, updated_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, ?, UUID_TO_BIN(?), UUID_TO_BIN(?), 1, 800, "
                        + "DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 1 MINUTE), "
                        + "DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 1 HOUR), 'DELIVERY', 1200, 0, 0, 'CNY', "
                        + "'fixture-pickup', 'fixture-delivery', 'UNPAID', 'UNPAID', 'NOT_SETTLED', 10, 10, 10, "
                        + "1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                orderId.value(), SCHOOL_A, "E2E-" + orderId.value().substring(24), requesterId, campusId.value());

        PublicId wallet = PublicId.random();
        String escrowId = ensurePlatformEscrowAccount();
        jdbc.update("INSERT INTO ledger_account (id, tenant_id, kind, owner_id, currency, balance_minor, "
                        + "frozen_minor, version, frozen, account_nature, opened_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, 'USER_WALLET', UUID_TO_BIN(?), 'CNY', 0, 0, 1, 0, "
                        + "'LIABILITY', UTC_TIMESTAMP(6))",
                wallet.value(), SCHOOL_A, requesterId);
        jdbc.update("INSERT INTO wallet_account (account_id, tenant_id, wallet_ledger_id, available_minor, "
                        + "frozen_minor, version, updated_at) VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), 0, 0, 1, "
                        + "UTC_TIMESTAMP(6))", wallet.value(), SCHOOL_A, wallet.value());
        PublicId paymentId = PublicId.random();
        jdbc.update("INSERT INTO payment_order (id, tenant_id, payer_id, biz_type, biz_id, amount_minor, "
                        + "currency, state, channel, merchant_id, out_trade_no, idempotency_key, wallet_account_id, "
                        + "payee_account_id, expires_at, created_at, updated_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), 'ERRAND', UUID_TO_BIN(?), 1200, 'CNY', "
                        + "'CREATED', 'TIANQUE', ?, ?, ?, UUID_TO_BIN(?), UUID_TO_BIN(?), "
                        + "DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 15 MINUTE), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                paymentId.value(), SCHOOL_A, requesterId, orderId.value(), TIANQUE_MERCHANT, paymentId.value(),
                "historical-tianque-errand-" + paymentId.value(), wallet.value(), escrowId);
        return new ErrandPaymentFixture(orderId, paymentId);
    }

    private String ensurePlatformEscrowAccount() {
        List<String> existing = jdbc.query("SELECT BIN_TO_UUID(id) FROM ledger_account "
                        + "WHERE tenant_id=? AND kind='PLATFORM_ESCROW' AND owner_id IS NULL "
                        + "AND currency='CNY' AND account_nature='LIABILITY' LIMIT 1",
                (rs, rowNum) -> rs.getString(1), SCHOOL_A);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }

        PublicId escrow = PublicId.random();
        jdbc.update("INSERT INTO ledger_account (id, tenant_id, kind, owner_id, currency, balance_minor, "
                        + "frozen_minor, version, frozen, account_nature, opened_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, 'PLATFORM_ESCROW', NULL, 'CNY', 0, 0, 1, 0, 'LIABILITY', "
                        + "UTC_TIMESTAMP(6))", escrow.value(), SCHOOL_A);
        return escrow.value();
    }

    private String errandOrderState(PublicId orderId) {
        return jdbc.queryForObject("SELECT CONCAT(order_state, '/', payment_state, '/', version) "
                + "FROM errand_order WHERE tenant_id=? AND id=UUID_TO_BIN(?)", String.class,
                SCHOOL_A, orderId.value());
    }

    private record ErrandPaymentFixture(PublicId orderId, PublicId paymentId) { }

    private String signedTianqueCallback(String paymentId) throws Exception {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("notifyId", "event-e2e-" + paymentId);
        fields.put("outTradeNo", paymentId);
        fields.put("totalFeeMinor", "1200");
        fields.put("currency", "CNY");
        fields.put("tradeStatus", "TRADE_SUCCESS");
        fields.put("merchantId", TIANQUE_MERCHANT);
        fields.put("sign", TianqueCodec.sign(fields, TIANQUE_MERCHANT_KEY));
        var payload = json.createObjectNode();
        fields.forEach(payload::put);
        return json.writeValueAsString(payload);
    }

    private String secondhandOrderState(PublicId orderId) {
        return jdbc.queryForObject("SELECT CONCAT(order_state, '/', payment_state, '/', version) "
                + "FROM secondhand_order WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                String.class, SCHOOL_A, orderId.value());
    }

    private DomainEventEnvelope<?> replayEnvelope(String eventId) {
        Map<String, Object> row = jdbc.queryForMap("SELECT event_type,event_version,aggregate_type,aggregate_id, "
                + "tenant_id,trace_id,producer,created_at,payload_ciphertext,payload_hash FROM outbox_event "
                + "WHERE event_id=?", eventId);
        var payload = eventCodec.openPayload((byte[]) row.get("payload_ciphertext"), eventId,
                String.valueOf(row.get("payload_hash")));
        Object createdAt = row.get("created_at");
        Instant occurredAt = createdAt instanceof java.time.LocalDateTime local
                ? local.toInstant(java.time.ZoneOffset.UTC)
                : ((java.sql.Timestamp) createdAt).toInstant();
        return new DomainEventEnvelope<>(eventId, String.valueOf(row.get("event_type")),
                ((Number) row.get("event_version")).intValue(), String.valueOf(row.get("aggregate_type")),
                String.valueOf(row.get("aggregate_id")), ((Number) row.get("tenant_id")).longValue(),
                occurredAt, String.valueOf(row.get("trace_id")),
                String.valueOf(row.get("producer")), payload, Map.of());
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private List<Map<String, Object>> awaitRows(String sql, Object... args) {
        AtomicBoolean empty = new AtomicBoolean(true);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int attempt = 0; attempt < 40 && empty.get(); attempt++) {
            rows = jdbc.queryForList(sql, args);
            empty.set(rows.isEmpty());
            if (empty.get()) {
                pause(500);
            }
        }
        return rows;
    }

    private void awaitUntil(String what, BooleanSupplier condition, String dumpSql) {
        for (int attempt = 0; attempt < 60 && !condition.getAsBoolean(); attempt++) {
            pause(500);
        }
        // 超时消息必须带现场：事件链路一半以上的失败形状是"投出去了但没人消费"，
        // 不带 dump 就得再跑一遍才能知道卡在哪一段。
        assertThat(condition.getAsBoolean())
                .as(what + "%n  dump=%s%n  wiring=%s", jdbc.queryForList(dumpSql), lastBrokerError())
                .isTrue();
    }

    /**
     * 卡住时的现场：登记表、监听容器 Bean 名与运行状态、每条队列的深度与消费者数。
     *
     * <p>三段证据分开取而不是靠一个读数下结论：登记表（{@code handledQueues}）说明"注册了哪些队列"，
     * BeanFactory 按类型取名字说明"容器 Bean 在不在上下文里"，broker 侧 list_queues 说明"消息有没有被取走"。
     * 只看其中任何一段都会把"没注册"与"注册了但没启动"混成一谈。
     */
    private String lastBrokerError() {
        var dispatcher = context.getBean(com.feige.v2.platform.event.InboxEventDispatcher.class);
        var names = java.util.Arrays.stream(context.getBeanNamesForType(
                        org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer.class))
                .toList();
        var running = context.getBeanProvider(org.springframework.amqp.rabbit.listener.
                SimpleMessageListenerContainer.class).stream().count();
        return String.format("%n  handledQueues=%s%n  listenerContainerBeans=%s (typedCount=%d)%n  queueState=%s",
                dispatcher.handledQueues(), names, running, queueDepths());
    }

    /** 直接问 broker：每条工作队列的深度与消费者数（本地 channel 的 queueDeclarePassive 看不到这些）。 */
    private String queueDepths() {
        try {
            var result = BROKER.execInContainer("sh", "-c",
                    "rabbitmqctl list_queues -p / name messages consumers --no-table-headers");
            return result.getStdout().replace("\r", " ").trim();
        } catch (Exception ex) {
            return "查询失败: " + ex;
        }
    }

    /**
     * broker 读数：队列 → 该队列上每个消费者的 prefetch。
     *
     * <p>用 {@code list_consumers} 而不是 {@code list_queues ... consumers}：前者一个读数同时给出
     * "有几颗消费者"（列表长度）与"每颗消费者的 QoS 是多少"，后者只给数量；而且 Spring AMQP 3.2
     * 的 {@code list_channels} 根本没有 {@code consumer_prefetch} 这一列（实测报
     * "Info key(s) consumer_prefetch are not supported"）。
     */
    private Map<String, List<Integer>> consumersByQueue() {
        Map<String, List<Integer>> rows = new java.util.LinkedHashMap<>();
        for (String line : rabbitCtl("list_consumers", "-p", "/", "queue_name", "prefetch_count")) {
            String[] columns = line.trim().split("\\s+");
            if (columns.length == 2 && columns[1].matches("\\d+")) {
                rows.computeIfAbsent(columns[0], key -> new ArrayList<>()).add(Integer.parseInt(columns[1]));
            }
        }
        return rows;
    }

    /** {@code rabbitmqctl <arguments> --no-table-headers} 的原始行。命令失败一律抛，绝不把"读不到"当空集。 */
    private List<String> rabbitCtl(String... arguments) {
        String command = "rabbitmqctl " + String.join(" ", arguments) + " --no-table-headers";
        try {
            var result = BROKER.execInContainer("sh", "-c", command);
            if (result.getExitCode() != 0) {
                throw new IllegalStateException("broker 读数失败: " + command + " -> " + result.getStderr());
            }
            return List.of(result.getStdout().replace("\r", "").split("\n"));
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("broker 读数异常: " + command, ex);
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
