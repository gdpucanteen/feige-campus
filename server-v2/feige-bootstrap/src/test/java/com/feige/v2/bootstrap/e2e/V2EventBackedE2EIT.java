package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.StreamSupport;

import com.fasterxml.jackson.databind.JsonNode;
import com.feige.v2.contracts.event.EventKind;
import org.junit.jupiter.api.Disabled;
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
        try (Connection connection = rabbitConnectionFactory.createConnection();
             com.rabbitmq.client.Channel channel = connection.createChannel(false)) {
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
        awaitUntil("8 条死信原件都要能在某条 DLQ 里被认领到（不能有一条永远不出现）",
                () -> {
                    scanAllDeadLetterQueues(queuesHolding);
                    return queuesHolding.values().stream().noneMatch(java.util.Set::isEmpty);
                },
                "SELECT event_id, state, consumer_group FROM inbox_event ORDER BY first_seen_at DESC LIMIT 5");
        // 全部命中之后再扫一轮：fanout 的副本是同一次路由动作产生的，理论上不会迟到，
        // 但"只在自己那条"这条判据不能建立在"我扫的那一刻恰好没有"上。
        scanAllDeadLetterQueues(queuesHolding);

        queuesHolding.forEach((eventId, queues) -> assertThat(queues)
                .as("原件 %s（分类 %s）出现在这些 DLQ 里；期望且只期望它自己那一条 %s",
                        eventId, ownerOfEventId.get(eventId), ownerOfEventId.get(eventId).deadLetterQueueName())
                .containsExactly(ownerOfEventId.get(eventId).deadLetterQueueName()));
    }

    /** 逐条 DLQ 非破坏性扫描：认领目标 event-id，看过的每条都 nack(requeue=true) 放回原队列。 */
    private void scanAllDeadLetterQueues(Map<String, java.util.Set<String>> queuesHolding) {
        try (Connection connection = rabbitConnectionFactory.createConnection()) {
            com.rabbitmq.client.Channel channel = connection.createChannel(false);
            for (EventKind.Category category : EventKind.Category.values()) {
                String queue = category.deadLetterQueueName();
                for (int pick = 0; pick < 40; pick++) {
                    com.rabbitmq.client.GetResponse got = channel.basicGet(queue, false);
                    if (got == null) {
                        break;
                    }
                    String seenId = headerOf(got,
                            com.feige.v2.infrastructure.rabbit.RabbitEventPublisher.HEADER_EVENT_ID);
                    java.util.Set<String> buckets = queuesHolding.get(seenId);
                    if (buckets != null) {
                        buckets.add(queue);
                    }
                    channel.basicNack(got.getEnvelope().getDeliveryTag(), false, true);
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
        var simple = context.getBean(org.springframework.boot.autoconfigure.amqp.RabbitProperties.class)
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
                            -> byQueue.getOrDefault(queue, List.of()).size() == expectedConsumers);
                },
                "SELECT event_id, state, consumer_group FROM inbox_event ORDER BY first_seen_at DESC LIMIT 5");
        Map<String, List<Integer>> byQueue = consumersByQueue();
        for (String queue : queues) {
            assertThat(byQueue.getOrDefault(queue, List.of()))
                    .as("队列 %s：消费者数=spring.rabbitmq.listener.simple.concurrency(%d)，"
                                    + "每个消费者的 prefetch=spring.rabbitmq.listener.simple.prefetch(%d)。"
                                    + "读到 250 就说明容器又是手搓的（不读配置），读到 1 个消费者同理——台账 §50.5",
                            queue, expectedConsumers, expectedPrefetch)
                    .hasSize(expectedConsumers)
                    .containsOnly(expectedPrefetch);
        }
    }


    @Test
    @DisplayName("ES 缺席时 search.indexUpsert 要记账跳过，不能把每次发布都推进死信队列")
    @Disabled("W8-E2E-P0-8（真库 + 真容器实测，HEAD=21884e6b 复跑仍红）：出厂默认形态（无 ES，"
            + "feige.v2.search.enabled=false，application.yml:172）下每一次可索引内容的发布都会把它的"
            + "search.indexUpsert 原件丢在死信路上。链路：ContentApplicationService:449/:535"
            + "emitSearchUpsert（只要 content.status().indexable() 就发，不看 ES 在不在） →"
            + "SearchIndexMirrorHandler#onIndexUpsert（该文件四个入口里唯一没有 portReachable() 守卫的那一个，"
            + ":48-58；兄弟三处在 :62/:101/:114 都有） → port.indexBatch 抛"
            + "SearchPort.SearchUnavailableException（SearchPort:48，普通 checked 异常） →"
            + "InboxConsumerTemplate#retryable:124-132 既不是 V2Exception 也不是 TransportException，落到兜底"
            + "return !(IllegalArgumentException||UnsupportedOperationException)=true → Result.RETRY →"
            + "RabbitAckProtocol:35 nack(requeue=true)。"
            + "实测两格读数，第二格推翻了我上一版卡片写的成因（那时我按代码推成『attempts 耗尽→DEAD→落台账』）："
            + "①Inbox 行停在 state=FAILED、result_summary=SearchUnavailableException、attempts=4，再等 90 秒也不前进；"
            + "②dead_letter_event 里一行都没有。真因在拓扑：docker-v2/rabbitmq/definitions.json 给"
            + "feige.v2.search.queue 配了 x-delivery-limit=3，broker 到数后直接把原件投进 feige.v2.search.dlq，"
            + "于是模板自己的预算 feige.v2.events.inbox.max-attempts（V2PlatformConfiguration:438，缺省 5）"
            + "永远走不到，RabbitAckProtocol 类注释里『DEAD 才会两处都落』的约定在这条队列上不成立。"
            + "代价比『多一条死信』更硬：DeadLetterReplayService#replay 是按 deadLetterId 从表里进的"
            + "（:68 find 不到就 RESOURCE_NOT_FOUND），表里没有行就等于这类原件今天重放不回来；"
            + "而库里那两条死信告警（V2DeadLetterOpen / feige_v2_dlq_open_count，读的都是 dead_letter_event）"
            + "全程静默，只有 broker 侧的 V2DlqNotEmpty（v2-alerts.yml:132，critical、for 1m）会叫醒。"
            + "两刀，第一刀就止血：①给 onIndexUpsert 补上与 :114 同款的 portReachable() 短路——口径该类注释早写完了"
            + "（无 ES 部署里那个可重试永远等不来 ES，只会刷屏），缺的只是第四个入口没照着做；"
            + "②broker 限额与 Inbox 预算不同源、DLQ 有原件而授权台账无行，这件事归 W3/W5 定口径"
            + "（要么两处同源，要么让非 DEAD 路径的原件也能进台账）。主代码 W8 一行未改；"
            + "修好后删掉本 @Disabled，这条即成为常驻回归。")
    void indexUpsertDegradesInsteadOfDeadLettering() {
        Session author = registerAndLogin(SCHOOL_A);
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        String contentId = publishApprovedText(author, admin, "会触发索引镜像的内容 " + randomHex(6));

        java.util.Map<String, Object> inbox = java.util.Map.of();
        for (int second = 0; second < 60 && inbox.isEmpty(); second++) {
            // 只能经 outbox 认领：inbox_event 的 event_type / aggregate_id 由 JooqInboxRepository
            // .insertIfAbsent 一律写成占位 '-'（该适配器 :72-75 自陈 InboxEvent 端口不带这三列），
            // 按事件类型直接查 Inbox 永远 0 行——这本身是一条可复核的表结构事实。
            var rows = jdbc.queryForList("SELECT i.event_id, i.consumer_group, i.state, i.result_summary, i.attempts "
                    + "FROM inbox_event i JOIN outbox_event o ON o.event_id = i.event_id "
                    + "WHERE o.event_type = 'search.indexUpsert' AND o.aggregate_id = ? ORDER BY i.first_seen_at",
                    contentId);
            if (!rows.isEmpty()) {
                inbox = rows.get(0);
            } else {
                pause(1_000);
            }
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
