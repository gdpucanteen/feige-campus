package com.feige.v2.bootstrap.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.infrastructure.db.JooqDeadLetterRepository;
import com.feige.v2.infrastructure.db.platform.JooqInboxRepository;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.rabbit.RabbitAckProtocol;
import com.feige.v2.infrastructure.rabbit.RabbitDeadLetterRedrive;
import com.feige.v2.infrastructure.rabbit.RabbitEventConsumer;
import com.feige.v2.infrastructure.rabbit.RabbitEventPublisher;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.MoneyEventPayloads;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.platform.event.DeadLetterEntry;
import com.feige.v2.platform.event.DeadLetterReplayService;
import com.feige.v2.platform.event.EventBusMetrics;
import com.feige.v2.platform.event.InboxConsumerTemplate;
import com.feige.v2.platform.event.InboxEventDispatcher;
import com.feige.v2.testutil.V2TestSchemas;
import com.rabbitmq.client.Channel;

/**
 * 死信重放全流程（HANDOFF §24 W5-4，真 broker + 真库）：
 * 消费失败 → 模板判死（死信表 OPEN + 原件经 nack(requeue=false) 留 DLQ）
 * → 人工授权重放（durable 必须带 approver）→ DLQ 重驱回工作队列 → Inbox 重置后消费成功
 * → confirmResolved 收敛终态。
 *
 * <p>授权与原件缺一不可：死信表只有载荷哈希（重放不出内容），DLQ 没有原件（不可重试失败
 * 被 ack 时 broker 侧已无）——本 IT 把两条腿都钉住。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("真 broker 死信重放：授权 → 重驱 → 重放 → 收敛")
class DeadLetterReplayIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Container
    private static final RabbitMQContainer RABBIT =
            new RabbitMQContainer(DockerImageName.parse("rabbitmq:3.13-management-alpine"));

    private static final String WORK_QUEUE = "feige.v2.money.queue";
    private static final String DLX = "feige.v2.dlx";
    private static final String DLQ = "feige.v2.money.dlq";
    private static final byte[] CIPHER_KEY = "feige-event-it-aes-key-012345678".getBytes();
    private static final String APPROVER = "019517ef-aaaa-7abc-8def-0123456789ab";

    private static CachingConnectionFactory connectionFactory;
    private static RabbitTemplate rabbitTemplate;
    private static RabbitEventConsumer consumer;
    private static InboxEventDispatcher dispatcher;
    private static JacksonEventCodec codec;
    private static RabbitEventPublisher publisher;
    private static DeadLetterReplayService replayService;
    private static JooqDeadLetterRepository deadLetterRepository;
    private static JdbcTemplate jdbc;
    private static Set<String> poisonEventIds;

    private static Channel channel;

    @BeforeEach
    void openChannel() throws Exception {
        channel = connectionFactory.createConnection().createChannel(false);
        channel.queuePurge(WORK_QUEUE);
        channel.queuePurge(DLQ);
        jdbc.update("DELETE FROM inbox_event");
        jdbc.update("DELETE FROM dead_letter_event");
        poisonEventIds.clear();
    }

    @AfterEach
    void closeChannel() throws Exception {
        if (channel != null && channel.isOpen()) {
            channel.close();
        }
    }

    @BeforeAll
    static void wireRealStack() throws Exception {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, SQLDialect.MYSQL);
        var inbox = new JooqInboxRepository(dsl, java.time.Clock.systemUTC());
        var deadLetters = new JooqDeadLetterRepository(dsl);
        deadLetterRepository = deadLetters;
        codec = new JacksonEventCodec(new AesGcmCipher(CIPHER_KEY));
        consumer = new RabbitEventConsumer(codec);
        poisonEventIds = ConcurrentHashMap.newKeySet();

        // maxAttempts=2：第一次失败 RETRY，第二次重投进来即判死信，IT 不必真等 5 次投递
        var template = new InboxConsumerTemplate(inbox, deadLetters, TimeProvider.system(), 2, EventBusMetrics.noop());
        dispatcher = new InboxEventDispatcher(template,
                Map.of(WORK_QUEUE, Map.of(EventKind.PAYMENT_SUCCEEDED.eventType(),
                        (InboxConsumerTemplate.BusinessHandler) envelope -> {
                            if (poisonEventIds.contains(envelope.eventId())) {
                                throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("IT 注入的暂时性故障");
                            }
                            return "handled:" + envelope.eventId();
                        })));

        connectionFactory = new CachingConnectionFactory();
        connectionFactory.setHost(RABBIT.getHost());
        connectionFactory.setPort(RABBIT.getAmqpPort());
        connectionFactory.setUsername(RABBIT.getAdminUsername());
        connectionFactory.setPassword(RABBIT.getAdminPassword());
        var admin = new RabbitAdmin(connectionFactory);
        // 拓扑形状与 docker-v2/rabbitmq/definitions.json 保持一致：DLX 是 direct，死信靠
        // x-dead-letter-routing-key 命中唯一一条绑定（台账 §66：曾经这里是 fanout + 空键，
        // 与出厂拓扑一起构成了"一条死信复制进全部 DLQ"的那半条链路）。
        // 键写错的话这里不会静默通过：fullReplayFlow 里"DEAD 必须把原件留在 DLQ"那条断言会直接红。
        admin.declareQueue(new org.springframework.amqp.core.Queue(WORK_QUEUE, true, false, false,
                Map.of("x-queue-type", "quorum", "x-delivery-limit", 5,
                        "x-dead-letter-exchange", DLX, "x-dead-letter-routing-key", DLQ)));
        admin.declareExchange(new org.springframework.amqp.core.DirectExchange(DLX, true, false));
        // DLQ 必须与出厂拓扑一样是 quorum：RabbitDeadLetterRedrive 的扫描依赖"requeue 排回队尾"，
        // 这一点在 classic 队列上不成立（本轮实测：同一份用例把 DLQ 声明成 classic 时重驱返回 0，
        // 队头那条无关原件被反复取回，扫描在原地耗尽 scanLimit）。见 redriveAdvancesPast... 那条用例。
        admin.declareQueue(new org.springframework.amqp.core.Queue(DLQ, true, false, false,
                Map.of("x-queue-type", "quorum")));
        admin.declareBinding(new org.springframework.amqp.core.Binding(DLQ,
                org.springframework.amqp.core.Binding.DestinationType.QUEUE, DLX, DLQ, null));

        rabbitTemplate = new RabbitTemplate(connectionFactory);
        publisher = new RabbitEventPublisher(rabbitTemplate, codec);
        replayService = new DeadLetterReplayService(deadLetters, inbox,
                new RabbitDeadLetterRedrive(connectionFactory), TimeProvider.system());
    }

    @AfterAll
    static void release() {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @Test
    @DisplayName("全流程：判死(表+DLQ双留痕) → 授权重放 → DLQ重驱 → Inbox重置 → 消费成功 → RESOLVED")
    void fullReplayFlow() throws Exception {
        String eventId = UUID.randomUUID().toString();
        String deadLetterId = eventId + "@" + WORK_QUEUE; // 模板的死信行 id 约定
        poisonEventIds.add(eventId);
        publish(eventId);

        // 1-2) 前两轮消费：RETRY（maxAttempts=2，attempts 逐轮累加，nack 重投）
        assertThat(getAndProcess()).isEqualTo(InboxConsumerTemplate.Result.RETRY);
        assertThat(getAndProcess()).isEqualTo(InboxConsumerTemplate.Result.RETRY);
        // 3) 第三轮：attempts>=上限 → DEAD（死信表 OPEN 台账 + 原件 nack(requeue=false) 进 DLQ）
        var second = getAndProcess();
        assertThat(second).isEqualTo(InboxConsumerTemplate.Result.DEAD);
        Integer deadRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM dead_letter_event WHERE event_id = ? AND state = 'OPEN'",
                Integer.class, eventId);
        assertThat(deadRows).as("死信表必须有 OPEN 台账行").isEqualTo(1);
        // 读路径必须把 BINARY(16) 主键还原为可再次喂给 replay/update 的原始业务键，
        // 不能把 nameUUIDFromBytes 映射后的 UUID 当 id 返回（否则调用方 replay 报死信不存在）。
        assertThat(deadLetterRepository.findOpen(50))
                .anySatisfy(entry -> assertThat(entry.id()).isEqualTo(deadLetterId));
        // 原件必须在 DLQ（W5-4 之前 DEAD 走 ack，重放无米下锅）
        var dlqProbe = basicGet(DLQ, 2_000);
        assertThat(dlqProbe).as("DEAD 必须把原件留在 DLQ").isNotNull();
        Object headerEventId = dlqProbe.message().getMessageProperties().getHeaders().get("x-feige-event-id");
        assertThat(String.valueOf(headerEventId)).as("DLQ 原件即刚判死的这条").isEqualTo(eventId);
        channel.basicNack(dlqProbe.deliveryTag(), false, true); // 放回，交给重驱服务处理

        // 3) 人工授权重放：撤销毒标记 → 重驱 → Inbox 重置
        poisonEventIds.remove(eventId);
        System.out.println("[DIAG] row=" + jdbc.queryForMap(
                "SELECT id_hex, state, attempts FROM (SELECT LOWER(HEX(id)) AS id_hex, state, attempts FROM dead_letter_event WHERE event_id = ?) t",
                eventId));
        System.out.println("[DIAG] deadLetterId=" + deadLetterId);
        var receipt = replayService.replay(deadLetterId, APPROVER);
        assertThat(receipt.status()).isEqualTo(DeadLetterReplayService.Status.REQUEUED);
        Integer attempts = jdbc.queryForObject(
                "SELECT attempts FROM inbox_event WHERE event_id = ?", Integer.class, eventId);
        assertThat(attempts).as("重放前必须重置重试预算，否则重投即刻再判死信").isZero();

        // 4) 重驱回工作队列的消息被成功消费
        var redelivered = getAndProcess();
        assertThat(redelivered).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(inboxRowsProcessed(eventId)).isEqualTo(1);

        // 5) 确认收敛：死信行 REPLAYING → RESOLVED；DLQ 不留残余
        DeadLetterEntry resolved = replayService.confirmResolved(deadLetterId);
        assertThat(resolved.state()).isEqualTo(DeadLetterEntry.State.RESOLVED);
        assertThat(resolved.replayedBy()).isEqualTo(APPROVER);
        Integer openRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM dead_letter_event WHERE event_id = ? AND state = 'OPEN'",
                Integer.class, eventId);
        assertThat(openRows).isZero();
        assertThat(basicGet(DLQ, 1_000)).as("重放完成后 DLQ 不应残留").isNull();
    }

    @Test
    @DisplayName("资金事件死信重放缺授权人：领域门禁拒绝，行保持 OPEN，不触碰 DLQ")
    void durableReplayWithoutApproverRejectedByGate() throws Exception {
        String eventId = UUID.randomUUID().toString();
        String deadLetterId = eventId + "@" + WORK_QUEUE;
        poisonEventIds.add(eventId);
        publish(eventId);
        assertThat(getAndProcess()).isEqualTo(InboxConsumerTemplate.Result.RETRY);
        assertThat(getAndProcess()).isEqualTo(InboxConsumerTemplate.Result.RETRY);
        assertThat(getAndProcess()).isEqualTo(InboxConsumerTemplate.Result.DEAD); // 死信表 OPEN + 原件在 DLQ

        assertThatThrownBy(() -> replayService.replay(deadLetterId, null))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("人工授权");

        // 授权门拦下后: 行保持 OPEN 可继续人工处置, DLQ 原件未被消费
        String state = jdbc.queryForObject(
                "SELECT state FROM dead_letter_event WHERE event_id = ?", String.class, eventId);
        assertThat(state).isEqualTo("OPEN");
        var dlqStillThere = basicGet(DLQ, 1_000);
        assertThat(dlqStillThere).as("授权失败不得触碰 DLQ 原件").isNotNull();
        channel.basicNack(dlqStillThere.deliveryTag(), false, true);
    }

    // ------------------------------------------------------------------ 驱动辅助

    /**
     * 队头有无关原件时，重驱仍必须把目标捞回来（台账 §66）。
     *
     * <p>{@link RabbitDeadLetterRedrive} 的类注释把正确性压在一句断言上："DLQ 是 quorum 队列，
     * requeue 会重新排队到队尾"——若 requeue 回到队头，扫描会在第一条无关原件上原地打转，
     * 扫满 scanLimit 后返回"DLQ 无原件"，于是一条明明有原件的死信被判定为不可重放。
     * 这句断言此前<b>只有 mock 覆盖</b>：{@code RabbitDeadLetterRedriveTest} 用 Mockito 桩住
     * {@code basicGet}，按调用顺序喂消息，永远喂不出真 broker 的 requeue 位次。
     *
     * <p>本用例因此在真 quorum DLQ 上先把两条无关原件排在目标前面，再走一次真实重驱。
     * 同时盯住另一件事：扫描过程中被看过的无关原件必须还在 DLQ 里——重驱不能顺手吃掉别人的证据。
     */
    @Test
    @DisplayName("DLQ 队头排着两条无关原件时仍重驱成功，且不吃掉别人的原件")
    void redriveAdvancesPastForeignOriginalsAheadOfTarget() throws Exception {
        String foreignOne = "00000000-0000-0000-0000-00000000fa01";
        String foreignTwo = "00000000-0000-0000-0000-00000000fa02";
        parkForeignOriginalInDlq(foreignOne);
        parkForeignOriginalInDlq(foreignTwo);

        // 走完真实的判死链路，让目标原件排在两条无关原件之后（顺序由 broker 决定，不由测试拼）
        String eventId = UUID.randomUUID().toString();
        poisonEventIds.add(eventId);
        publish(eventId);
        assertThat(getAndProcess()).isEqualTo(InboxConsumerTemplate.Result.RETRY);
        assertThat(getAndProcess()).isEqualTo(InboxConsumerTemplate.Result.RETRY);
        assertThat(getAndProcess()).isEqualTo(InboxConsumerTemplate.Result.DEAD);

        int redriven = new RabbitDeadLetterRedrive(connectionFactory).requeue(DLQ, WORK_QUEUE, eventId, 50);

        assertThat(redriven)
                .as("队头有 %d 条无关原件时，扫描必须走过去（requeue 回队尾这条断言的全部风险都在这里）", 2)
                .isEqualTo(1);
        assertThat(dlqEventIds()).as("无关原件要原样留在 DLQ，目标则已被重驱取走")
                .containsExactlyInAnyOrder(foreignOne, foreignTwo);
        assertThat(basicGet(WORK_QUEUE, 3_000))
                .as("重驱的落点是工作队列，不是把它 ack 掉").isNotNull();
    }

    /** 往 DLQ 里放一条"别人的"死信原件：只有事件头形状是真的，载荷不参与扫描匹配。 */
    private void parkForeignOriginalInDlq(String eventId) throws IOException {
        com.rabbitmq.client.AMQP.BasicProperties props = new com.rabbitmq.client.AMQP.BasicProperties.Builder()
                .deliveryMode(2)
                .headers(Map.of("x-feige-event-id", eventId,
                        "x-feige-event-type", EventKind.PAYMENT_SUCCEEDED.eventType()))
                .build();
        channel.basicPublish("", DLQ, props, "别的死信".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** 非破坏性读出 DLQ 里现有原件的 event-id（看过的每条都 nack(requeue=true) 放回）。 */
    private Set<String> dlqEventIds() throws IOException {
        Set<String> ids = new java.util.LinkedHashSet<>();
        for (int pick = 0; pick < 20; pick++) {
            com.rabbitmq.client.GetResponse got = channel.basicGet(DLQ, false);
            if (got == null) {
                break;
            }
            Object id = got.getProps().getHeaders().get("x-feige-event-id");
            ids.add(id == null ? "<无头>" : id.toString());
            channel.basicNack(got.getEnvelope().getDeliveryTag(), false, true);
        }
        return ids;
    }

    private InboxConsumerTemplate.Result getAndProcess() throws IOException {
        var received = basicGet(WORK_QUEUE, 5_000);
        assertThat(received).as("工作队列必须还有这条消息").isNotNull();
        var result = decodeAndConsume(received.message());
        RabbitAckProtocol.apply(channel, received.deliveryTag(), result);
        return result;
    }

    private record Received(Message message, long deliveryTag) {
    }

    private Received basicGet(String queue, long timeoutMillis) throws IOException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        do {
            com.rabbitmq.client.GetResponse response = channel.basicGet(queue, false);
            if (response != null) {
                com.rabbitmq.client.AMQP.BasicProperties props = response.getProps();
                MessageProperties properties = new MessageProperties();
                if (props.getHeaders() != null) {
                    props.getHeaders().forEach(properties::setHeader);
                }
                properties.setMessageId(props.getMessageId());
                return new Received(new Message(response.getBody(), properties),
                        response.getEnvelope().getDeliveryTag());
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return null;
            }
        } while (System.currentTimeMillis() < deadline);
        return null;
    }

    private InboxConsumerTemplate.Result decodeAndConsume(Message message) {
        var decoded = consumer.decode(message, WORK_QUEUE);
        return dispatcher.consume(new InboxEventDispatcher.DecodedEvent(WORK_QUEUE, decoded.envelope(),
                decoded.payloadHash()));
    }

    /**
     * 投递必须走生产侧的 {@link RabbitEventPublisher}：本 IT 曾自己拼一遍 AMQP 头，
     * 于是"生产侧漏发某个必填头"这种缺陷在这里永远看不见（台账 §46 的 occurredAt）。
     */
    private void publish(String eventId) throws Exception {
        var payload = new MoneyEventPayloads.PaymentSucceeded(PublicId.random(), PublicId.random(),
                PaymentChannel.WECHAT, Money.ofCnyMinor(2_500L), PublicId.random(), "CH-TX-" + eventId,
                "payment:" + eventId + ":capture", Instant.now());
        publisher.send(WORK_QUEUE, DomainEventEnvelope.of(EventKind.PAYMENT_SUCCEEDED, eventId,
                "replay-" + eventId, 9801L, Instant.now(), "trace-replay", payload));
    }

    private int inboxRowsProcessed(String eventId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM inbox_event WHERE event_id = ? AND state = 'PROCESSED'",
                Integer.class, eventId);
        return count == null ? 0 : count;
    }
}
