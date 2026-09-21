package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.StreamSupport;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.annotation.Autowired;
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

    /** 静态初始化即启动：@DynamicPropertySource 的取值要等映射端口就绪。 */
    private static final RabbitMQContainer BROKER = new RabbitMQContainer(
            DockerImageName.parse(V2E2EContainers.RABBIT_IMAGE))
            // 与 docker-v2/docker-compose.yml 挂同样三个文件，跑部署期那条代码路径。
            .withCopyToContainer(MountableFile.forHostPath(repoFile("docker-v2/rabbitmq/rabbitmq.conf")),
                    "/etc/rabbitmq/rabbitmq.conf")
            .withCopyToContainer(MountableFile.forHostPath(DEFINITIONS), "/etc/rabbitmq/definitions.json")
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
        registerMiddleware(props, Map.of(
                "feige.v2.events.transport", "rabbit",
                "feige.v2.events.outbox.poll-interval", "1s",
                "spring.rabbitmq.host", BROKER.getHost(),
                "spring.rabbitmq.port", BROKER.getFirstMappedPort(),
                "spring.rabbitmq.username", BROKER_USER,
                "spring.rabbitmq.password", BROKER_PASSWORD));
    }

    @Autowired
    private ConnectionFactory rabbitConnectionFactory;

    @Autowired
    private org.springframework.context.ApplicationContext context;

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
        // 而且它判的还不是自己那条。改成按我们显式写上的 event-id 头认领，别人的原件 ack 掉继续找。
        byte[] retrieved = null;
        java.util.List<String> foreignIds = new java.util.ArrayList<>();
        for (int attempt = 0; attempt < 120 && retrieved == null; attempt++) {
            try (Connection connection = rabbitConnectionFactory.createConnection();
                 com.rabbitmq.client.Channel channel = connection.createChannel(false)) {
                for (int pick = 0; pick < 10 && retrieved == null; pick++) {
                    com.rabbitmq.client.GetResponse got = channel.basicGet("feige.v2.search.dlq", false);
                    if (got == null) {
                        break;
                    }
                    Object header = got.getProps() == null || got.getProps().getHeaders() == null ? null
                            : got.getProps().getHeaders().get(
                                    com.feige.v2.infrastructure.rabbit.RabbitEventPublisher.HEADER_EVENT_ID);
                    String seenId = header instanceof byte[] raw
                            ? new String(raw, java.nio.charset.StandardCharsets.UTF_8)
                            : String.valueOf(header);
                    if (eventId.equals(seenId)) {
                        retrieved = got.getBody();
                    } else {
                        foreignIds.add(seenId);
                    }
                    channel.basicAck(got.getEnvelope().getDeliveryTag(), false);
                }
                if (retrieved == null) {
                    pause(500);
                }
            }
        }
        if (!foreignIds.isEmpty()) {
            // 不拿它当判据（这条用例证的是"畸形必进 DLX"），但必须留痕：真事件被死信是另一码事。
            System.out.println("[dlx-audit] DLQ 里另有 " + foreignIds.size() + " 条非本用例的死信原件，"
                    + "event_id 前 8 位=" + foreignIds.stream().map(id -> id.length() > 8 ? id.substring(0, 8) : id).toList());
        }
        assertThat(new String(retrieved == null ? new byte[0] : retrieved, java.nio.charset.StandardCharsets.UTF_8))
                .as("原件必须由真容器 nack 进 DLX。EventDeliveryIT 用 basicGet 手工驱动，量不到真容器这一格；"
                        + "而容器缺省 AUTO ack 时每条消息处理完都会被容器再 ack 一次，"
                        + "broker 以 406 unknown delivery tag 关通道——台账 §50 实测。")
                .isEqualTo("not-a-sealed-payload");
        assertThat(count("SELECT COUNT(*) FROM inbox_event WHERE event_id = ?", eventId))
                .as("畸形报文不可能建立 Inbox 事实").isZero();
    }


    // ------------------------------------------------------------------ 辅助

    private JsonNode readDefinitions() {
        try {
            return json.readTree(DEFINITIONS.toFile());
        } catch (IOException ex) {
            throw new IllegalStateException("读不到 definitions.json: " + DEFINITIONS, ex);
        }
    }

    private static List<String> queueNames(JsonNode definitions) {
        return StreamSupport.stream(definitions.path("queues").spliterator(), false)
                .map(node -> node.path("name").asText()).toList();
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

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
