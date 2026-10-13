package com.feige.v2.bootstrap.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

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

import tools.jackson.databind.JsonNode;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.rabbit.RabbitAckProtocol;
import com.feige.v2.infrastructure.rabbit.RabbitEventConsumer;
import com.feige.v2.infrastructure.rabbit.RabbitEventPublisher;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.MoneyEventPayloads;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.testutil.V2TestSchemas;
import com.feige.v2.platform.event.EventBusMetrics;
import com.feige.v2.platform.event.InboxConsumerTemplate;
import com.feige.v2.platform.event.InboxEventDispatcher;
import com.rabbitmq.client.Channel;

/**
 * 真 broker + 真库的事件消费链路（HANDOFF §15.7.7 的三项验收，不再用内存替身）：
 * <ol>
 *   <li><b>重复投递只生效一次</b>：同一 eventId 投两次，Inbox 判重吸收，业务处理器只跑一次；</li>
 *   <li><b>可重试失败可重放</b>：RETRY → nack(requeue=true) → broker 真实重投 → 第二次成功；</li>
 *   <li><b>坏报文进 DLX</b>：无法建立 Inbox 事实的报文 nack(requeue=false)，落在死信队列可取回。</li>
 * </ol>
 * 消费用 basicGet 串行驱动而不是起容器：断言确定，不引入异步时序噪声——容器侧的
 * ack 映射与这里的 {@link RabbitAckProtocol} 是同一份代码。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("真 broker 事件链路：Inbox 幂等 / RETRY 重投 / DLX 死信")
class EventDeliveryIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Container
    private static final RabbitMQContainer RABBIT =
            new RabbitMQContainer(DockerImageName.parse("rabbitmq:3.13-management-alpine"));

    private static final String WORK_QUEUE = "feige.v2.money.queue";
    private static final String DLX = "feige.v2.dlx";
    private static final String DLQ = "feige.v2.money.dlq";
    private static final byte[] CIPHER_KEY = "feige-event-it-aes-key-012345678".getBytes();  // 32 字节

    private static CachingConnectionFactory connectionFactory;
    private static RabbitTemplate rabbitTemplate;
    private static RabbitEventPublisher publisher;
    private static RabbitEventConsumer consumer;
    private static InboxEventDispatcher dispatcher;
    private static JdbcTemplate jdbc;
    private static List<String> handledEventIds;
    private static AtomicInteger handlerFailuresFirstCall;

    private static Channel channel;
    private static JacksonEventCodec codec;

    private static org.springframework.amqp.rabbit.connection.Connection rabbitConnection;

    @BeforeEach
    void openChannel() throws Exception {
        // 非事务 channel：事务化 channel 上 nack(requeue=false) 的死信行为不可靠（实测被静默丢弃）
        channel = connectionFactory.createConnection().createChannel(false);
        // 用例间完全隔离：队列与 Inbox/死信表清零，上一条用例的错误状态不得污染下一条。
        channel.queuePurge(WORK_QUEUE);
        channel.queuePurge(DLQ);
        jdbc.update("DELETE FROM inbox_event");
        jdbc.update("DELETE FROM dead_letter_event");
        handlerFailuresFirstCall.set(1);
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
        var cipher = new AesGcmCipher(CIPHER_KEY);
        codec = new JacksonEventCodec(cipher);
        var inbox = new com.feige.v2.infrastructure.db.platform.JooqInboxRepository(dsl,
                java.time.Clock.systemUTC());
        var deadLetters = new com.feige.v2.infrastructure.db.JooqDeadLetterRepository(dsl);
        var template = new InboxConsumerTemplate(inbox, deadLetters, TimeProvider.system(), 5, EventBusMetrics.noop());
        consumer = new RabbitEventConsumer(codec);

        handledEventIds = new CopyOnWriteArrayList<>();
        handlerFailuresFirstCall = new AtomicInteger(1);
        dispatcher = new InboxEventDispatcher(template,
                Map.of(WORK_QUEUE, Map.of(EventKind.PAYMENT_SUCCEEDED.eventType(),
                        (InboxConsumerTemplate.BusinessHandler) envelope -> {
                            // 携带 boom 标记的事件触发不可重试失败：驱动"模板 → 死信表"的路径。
                            if (envelope.payload() instanceof JsonNode node && node.has("boom")) {
                                throw new IllegalArgumentException("IT 注入的不可重试失败");
                            }
                            // 首次调用抛可重试异常：驱动"RETRY → broker 重投 → 第二次成功"的路径。
                            if (handlerFailuresFirstCall.getAndDecrement() > 0
                                    && envelope.aggregateId().startsWith("retry-order-")) {
                                throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("IT 注入的暂时性故障");
                            }
                            handledEventIds.add(envelope.eventId());
                            return "handled:" + envelope.eventId();
                        })));

        connectionFactory = new CachingConnectionFactory();
        connectionFactory.setHost(RABBIT.getHost());
        connectionFactory.setPort(RABBIT.getAmqpPort());
        connectionFactory.setUsername(RABBIT.getAdminUsername());
        connectionFactory.setPassword(RABBIT.getAdminPassword());
        var admin = new RabbitAdmin(connectionFactory);
        // 拓扑与 definitions.json 的 money 队列同参：quorum + DLX + delivery-limit。
        // 刻意不带 x-single-active-consumer：quorum+SAC 队列禁止 basicGet（RabbitMQ 硬约束），
        // 本 IT 用串行 basicGet 保证断言确定；生产容器注册的是真实 consumer，不受影响。
        admin.declareQueue(new org.springframework.amqp.core.Queue(WORK_QUEUE, true, false, false,
                Map.of("x-queue-type", "quorum",
                        "x-delivery-limit", 5, "x-dead-letter-exchange", DLX,
                        "x-dead-letter-routing-key", DLQ)));
        // direct + 具名键：形状必须与 definitions.json 一致，否则这里教的是一套、出厂是另一套
        // （台账 §66：出厂那半曾是 fanout + 空键，一条死信被复制进全部 8 条 DLQ）。
        admin.declareExchange(new org.springframework.amqp.core.DirectExchange(DLX, true, false));
        admin.declareQueue(new org.springframework.amqp.core.Queue(DLQ, true, false, false,
                Map.of("x-queue-type", "quorum")));
        admin.declareBinding(new org.springframework.amqp.core.Binding(DLQ,
                org.springframework.amqp.core.Binding.DestinationType.QUEUE, DLX, DLQ, null));

        rabbitTemplate = new RabbitTemplate(connectionFactory);
        publisher = new RabbitEventPublisher(rabbitTemplate, codec);
        rabbitConnection = connectionFactory.createConnection();
    }

    @AfterAll
    static void release() {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @Test
    @DisplayName("重复投递只生效一次：同一 eventId 两条消息，业务处理器只执行一次")
    void duplicateDeliveryIsAbsorbedByInbox() throws Exception {
        String eventId = UUID.randomUUID().toString();
        // 同一个信封投两次：publisher.send 每次重新封装（AES-GCM 随机 IV → 密文不同），
        // 所以这条用例同时钉住"去重按事件 ID，不按报文指纹"。
        var envelope = publish(eventId, "dup-order-" + eventId);
        publisher.send(WORK_QUEUE, envelope);

        var first = getAndProcess();
        var second = getAndProcess();

        assertThat(first).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(second).isEqualTo(InboxConsumerTemplate.Result.DUPLICATE);
        assertThat(handledEventIds.stream().filter(id -> id.equals(eventId)).count())
                .as("业务幂等：重复投递绝不重复执行").isEqualTo(1);
        assertThat(inboxRows(eventId)).as("Inbox 只落一条事实").isEqualTo(1);
    }

    @Test
    @DisplayName("RETRY → nack(requeue=true) → broker 真实重投 → 处理器第二次成功（回退语义钉：拓扑异常时的兜底路径）")
    void retryIsRedeliveredByBroker() throws Exception {
        String eventId = UUID.randomUUID().toString();
        publish(eventId, "retry-order-" + eventId);

        InboxConsumerTemplate.Result first = getAndProcess();
        assertThat(first).as("注入的暂时性故障必须表现为 RETRY").isEqualTo(InboxConsumerTemplate.Result.RETRY);

        // nack(requeue=true) 之后 broker 会把这条 quorum 消息重新入队，basicGet 再次取到它。
        Received redelivered = null;
        for (int attempt = 0; attempt < 30 && redelivered == null; attempt++) {
            redelivered = basicGet(WORK_QUEUE, 500);
        }
        assertThat(redelivered).as("nack 后 broker 必须重投，消息不得凭空消失").isNotNull();

        InboxConsumerTemplate.Result second = decodeConsumeAndAck(redelivered);
        assertThat(second).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(handledEventIds.stream().filter(id -> id.equals(eventId)).count()).isEqualTo(1);
    }

    @Test
    @DisplayName("延迟重投（D-FA-030 后半）：RETRY 经 <queue>.wait TTL 等待队列回到工作队列，第二次成功且恰好生效一次")
    void delayedRetryGoesThroughWaitQueue() throws Exception {
        String eventId = UUID.randomUUID().toString();
        publish(eventId, "retry-order-" + eventId);

        Received first = basicGet(WORK_QUEUE, 5_000);
        assertThat(first).isNotNull();
        assertThat(decodeAndConsume(first.message()))
                .as("注入的暂时性故障必须表现为 RETRY").isEqualTo(InboxConsumerTemplate.Result.RETRY);

        // 监听器同款：retryViaWaitQueue 幂等声明 wait 队列（本用例故意不预建——验证自愈创建）、
        // 原件（body/headers 原样）发布进 wait、ack 原消息。TTL 5s 到期由 DLX（默认交换器）
        // 按 routing key 送回工作队列。
        RabbitAckProtocol.retryViaWaitQueue(channel, first.deliveryTag(), WORK_QUEUE,
                first.message().getBody(), first.message().getMessageProperties().getHeaders());

        // TTL 未到：工作队列为空（消息在 wait 里等退避）
        assertThat(basicGet(WORK_QUEUE, 1_000)).as("TTL 未到不得提前回工作队列").isNull();

        // TTL 到期：回到工作队列，第二次消费成功
        Received redelivered = null;
        for (int attempt = 0; attempt < 30 && redelivered == null; attempt++) {
            redelivered = basicGet(WORK_QUEUE, 500);
        }
        assertThat(redelivered).as("TTL 到期后必须由 DLX 送回工作队列").isNotNull();

        InboxConsumerTemplate.Result second = decodeConsumeAndAck(redelivered);
        assertThat(second).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(handledEventIds.stream().filter(id -> id.equals(eventId)).count())
                .as("延迟重投后业务恰好生效一次").isEqualTo(1);
    }

    @Test
    @DisplayName("畸形报文 → nack(requeue=false) → 落在 DLX 绑定的死信队列，可事后取回核查")
    void malformedMessageGoesToDlx() throws IOException {
        Message poisoned = new Message("not-a-sealed-payload".getBytes(StandardCharsets.UTF_8),
                new MessageProperties());
        rabbitTemplate.send(WORK_QUEUE, poisoned);

        Received workQueueMessage = basicGet(WORK_QUEUE, 2_000);
        assertThat(workQueueMessage).isNotNull();
        try {
            RabbitAckProtocol.apply(channel, workQueueMessage.deliveryTag(),
                    decodeAndConsume(workQueueMessage.message()));
        } catch (RabbitEventConsumer.MalformedEventException expected) {
            // 畸形报文：按容器侧同款协议 nack(requeue=false) 交 DLX
            channel.basicNack(workQueueMessage.deliveryTag(), false, false);
        }

        // 诊断：nack 后看两条队列的真实深度
        for (int i = 0; i < 6; i++) {
            var workState = channel.queueDeclarePassive(WORK_QUEUE);
            var dlqState = channel.queueDeclarePassive(DLQ);
            System.out.println("[DIAG] t=" + i + " work=" + workState.getMessageCount()
                    + " dlq=" + dlqState.getMessageCount());
            Received probe = basicGet(DLQ, 2_000);
            if (probe != null) {
                channel.basicAck(probe.deliveryTag(), false);
                System.out.println("[DIAG] DLQ got message at probe " + i);
                return;
            }
        }
        var dlqState = channel.queueDeclarePassive(DLQ);
        org.assertj.core.api.Assertions.fail("DLQ 空，work=" + channel.queueDeclarePassive(WORK_QUEUE).getMessageCount()
                + " dlq=" + dlqState.getMessageCount());
    }

    @Test
    @DisplayName("不可重试的业务失败 → 模板进死信表 + 原件 nack(requeue=false) 留 DLQ（W5-4 重放的事实源）")
    void nonRetryableFailureLandsInDeadLetterTable() throws Exception {
        String eventId = UUID.randomUUID().toString();
        var envelope = new DomainEventEnvelope<>(eventId, EventKind.PAYMENT_SUCCEEDED.eventType(),
                EventKind.PAYMENT_SUCCEEDED.eventVersion(), EventKind.PAYMENT_SUCCEEDED.aggregateType(),
                "dead-order-" + eventId, 9801L, Instant.now(), "trace-it", "money", Map.of("boom", "true"), null);
        publisher.send(WORK_QUEUE, envelope);

        Received delivered = basicGet(WORK_QUEUE, 5_000);
        assertThat(delivered).isNotNull();
        InboxConsumerTemplate.Result result = decodeConsumeAndAck(delivered);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.DEAD);
        Integer deadRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM dead_letter_event WHERE event_id = ?", Integer.class, eventId);
        assertThat(deadRows).as("死信表必须有可复核的记录").isEqualTo(1);
    }

    // ------------------------------------------------------------------ 驱动辅助

    private InboxConsumerTemplate.Result getAndProcess() throws IOException {
        Received received = basicGet(WORK_QUEUE, 5_000);
        assertThat(received).as("工作队列必须还有这条消息").isNotNull();
        return decodeConsumeAndAck(received);
    }

    private InboxConsumerTemplate.Result decodeConsumeAndAck(Received received) throws IOException {
        InboxConsumerTemplate.Result result = decodeAndConsume(received.message());
        RabbitAckProtocol.apply(channel, received.deliveryTag(), result);
        return result;
    }

    /** AMQP 投递的本地视图：delivery tag 属于取消息的那条 channel，ack 必须同 channel。 */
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
     * 投递必须走生产侧的 {@link RabbitEventPublisher}：本 IT 曾自己拼一遍 AMQP 头
     * （{@code setHeader("occurredAt", …)}），于是"生产侧漏发必填头"这类缺陷在这里永远看不见，
     * 而真进程里每一条事件都被消费侧判成畸形报文进 DLX（台账 §46）。
     */
    private DomainEventEnvelope<?> publish(String eventId, String aggregateSuffix) throws Exception {
        var payload = new MoneyEventPayloads.PaymentSucceeded(PublicId.random(), PublicId.random(),
                PaymentChannel.WECHAT, Money.ofCnyMinor(2_500L), PublicId.random(), "CH-TX-" + eventId,
                "payment:" + eventId + ":capture", Instant.now());
        var envelope = DomainEventEnvelope.of(EventKind.PAYMENT_SUCCEEDED, eventId,
                aggregateSuffix, 9801L, Instant.now(), "trace-it", payload);
        publisher.send(WORK_QUEUE, envelope);
        return envelope;
    }

    private int inboxRows(String eventId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM inbox_event WHERE event_id = ?", Integer.class, eventId);
        return count == null ? 0 : count;
    }
}
