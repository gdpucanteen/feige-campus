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
    private static DeadLetterReplayService replayService;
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
        codec = new JacksonEventCodec(new AesGcmCipher(CIPHER_KEY));
        consumer = new RabbitEventConsumer(codec);
        poisonEventIds = ConcurrentHashMap.newKeySet();

        // maxAttempts=2：第一次失败 RETRY，第二次重投进来即判死信，IT 不必真等 5 次投递
        var template = new InboxConsumerTemplate(inbox, deadLetters, TimeProvider.system(), 2);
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
        admin.declareQueue(new org.springframework.amqp.core.Queue(WORK_QUEUE, true, false, false,
                Map.of("x-queue-type", "quorum", "x-delivery-limit", 5,
                        "x-dead-letter-exchange", DLX)));
        admin.declareExchange(new org.springframework.amqp.core.FanoutExchange(DLX, true, false));
        admin.declareQueue(new org.springframework.amqp.core.Queue(DLQ, true));
        admin.declareBinding(new org.springframework.amqp.core.Binding(DLQ,
                org.springframework.amqp.core.Binding.DestinationType.QUEUE, DLX, "", null));

        rabbitTemplate = new RabbitTemplate(connectionFactory);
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
        rabbitTemplate.send(WORK_QUEUE, sealForPublish(eventId));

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
        rabbitTemplate.send(WORK_QUEUE, sealForPublish(eventId));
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

    private Message sealForPublish(String eventId) {
        var payload = new MoneyEventPayloads.PaymentSucceeded(PublicId.random(), PublicId.random(),
                PaymentChannel.WECHAT, Money.ofCnyMinor(2_500L), PublicId.random(), "CH-TX-" + eventId,
                "payment:" + eventId + ":capture", Instant.now());
        var envelope = DomainEventEnvelope.of(EventKind.PAYMENT_SUCCEEDED, eventId,
                "replay-" + eventId, 9801L, Instant.now(), "trace-replay", payload);
        var sealed = codec.seal(envelope);
        MessageProperties properties = new MessageProperties();
        properties.setMessageId(eventId);
        properties.setHeader("x-feige-event-id", eventId);
        properties.setHeader("x-feige-event-type", envelope.eventType());
        properties.setHeader("x-feige-event-version", String.valueOf(envelope.eventVersion()));
        properties.setHeader("x-feige-aggregate-type", envelope.aggregateType());
        properties.setHeader("x-feige-aggregate-id", envelope.aggregateId());
        properties.setHeader("x-feige-producer", envelope.producer());
        properties.setHeader("x-feige-payload-hash", sealed.payloadHash());
        properties.setHeader("occurredAt", envelope.occurredAt().toString());
        return new Message(sealed.sealedPayload(), properties);
    }

    private int inboxRowsProcessed(String eventId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM inbox_event WHERE event_id = ? AND state = 'PROCESSED'",
                Integer.class, eventId);
        return count == null ? 0 : count;
    }
}
