package com.feige.v2.bootstrap.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.rabbit.RabbitEventConsumer;
import com.feige.v2.infrastructure.rabbit.RabbitEventPublisher;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.EventTransport;

/**
 * publisher confirm + mandatory 退回在<b>真 broker</b> 上的行为（P0-4 整改第 3 条）：
 * <ol>
 *   <li><b>confirm 路径</b>：correlated confirm 开启时，send 阻塞等待 broker 确认后返回；
 *       消费侧按既有契约解回信封（生产/消费报文配对不受 confirm 改造影响）；</li>
 *   <li><b>退回路径</b>：mandatory 下投到不存在的队列，消息被退回 → 不可重试 TransportException
 *       （路由错误重投无意义，落 outbox 死信人工处理）；</li>
 *   <li><b>confirm 超时路径</b>：路由存在但 broker 不回 confirm 的情形在容器里难以稳定构造，
 *       超时语义（可重试）由 OutboxPublisher 的既有退避测试形态覆盖，此处不造虚假超时。</li>
 * </ol>
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("真 broker：publisher confirm 与 mandatory 退回")
class RabbitPublisherConfirmIT {

    private static final byte[] KEY = new byte[32];

    static {
        for (int i = 0; i < KEY.length; i++) {
            KEY[i] = (byte) (i + 1);
        }
    }

    @Container
    private static final RabbitMQContainer rabbit = new RabbitMQContainer(
            DockerImageName.parse(System.getProperty(
                    "v2.e2e.rabbit.image", "rabbitmq:4.4-management-alpine")));

    private CachingConnectionFactory connectionFactory;
    private RabbitTemplate template;
    private RabbitEventPublisher publisher;
    private RabbitEventConsumer consumer;

    @BeforeAll
    void start() {
        connectionFactory = new CachingConnectionFactory();
        connectionFactory.setHost(rabbit.getHost());
        connectionFactory.setPort(rabbit.getMappedPort(5672));
        connectionFactory.setUsername("guest");
        connectionFactory.setPassword("guest");
        // 生产装配同款：application.yml 的 publisher-confirm-type=correlated + publisher-returns=true
        connectionFactory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        connectionFactory.setPublisherReturns(true);

        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMandatory(true);
        JacksonEventCodec codec = new JacksonEventCodec(new AesGcmCipher(KEY));
        publisher = new RabbitEventPublisher(template, codec, Duration.ofSeconds(5));
        consumer = new RabbitEventConsumer(codec);

        RabbitAdmin admin = new RabbitAdmin(connectionFactory);
        admin.declareQueue(new org.springframework.amqp.core.Queue("feige.v2.notify.queue", true, false, false,
                Map.of("x-queue-type", "quorum")));
    }

    @AfterAll
    void stop() {
        connectionFactory.destroy();
    }

    private static DomainEventEnvelope<Map<String, Object>> envelope() {
        return new DomainEventEnvelope<>(java.util.UUID.randomUUID().toString(),
                EventKind.NOTIFICATION_ISSUED.eventType(), EventKind.NOTIFICATION_ISSUED.eventVersion(),
                "notification", PublicId.random().value(), 9901L, Instant.now(), "trace-confirm-it",
                EventKind.NOTIFICATION_ISSUED.producer(), Map.of("recipient", "u-1"), Map.of());
    }

    private EventTransport.TransportException sendToMissingQueue() {
        try {
            publisher.send("feige.v2.not-declared.queue", envelope());
        } catch (EventTransport.TransportException expected) {
            return expected;
        }
        return null;
    }

    @Test
    @DisplayName("confirm 路径：send 等到 broker 确认后返回，消息可被消费侧解回")
    void sendWaitsForBrokerConfirmAndRoundTrips() throws Exception {
        DomainEventEnvelope<Map<String, Object>> sent = envelope();
        publisher.send("feige.v2.notify.queue", sent);

        assertThat(publisher.confirmedCount()).isEqualTo(1);
        assertThat(publisher.nackedCount()).isZero();

        RabbitTemplate probe = new RabbitTemplate(connectionFactory);
        org.springframework.amqp.core.Message message = probe.receive("feige.v2.notify.queue", 5_000);
        assertThat(message).isNotNull();
        var decoded = consumer.decode(message, "feige.v2.notify.queue");
        assertThat(decoded.envelope().eventType()).isEqualTo(EventKind.NOTIFICATION_ISSUED.eventType());
        assertThat(decoded.envelope().eventId()).isEqualTo(sent.eventId());
        // 必填头（含 payloadHash/occurredAt）已在 decode 内逐项校验；这里再确认哈希随行
        assertThat(decoded.payloadHash()).isNotBlank();
    }

    @Test
    @DisplayName("退回路径：mandatory + 不存在的队列 → 不可重试 TransportException + returned 计数")
    void unroutableMessageFailsNonRetryable() {
        EventTransport.TransportException failure = sendToMissingQueue();
        assertThat(failure).isNotNull();
        assertThat(failure.retryable()).isFalse();
        assertThat(failure.getMessage()).contains("退回");
        assertThat(publisher.returnedCount()).isEqualTo(1);
    }

    @Test
    @org.junit.jupiter.api.Timeout(value = 90, unit = java.util.concurrent.TimeUnit.SECONDS)
    @DisplayName("broker 短暂停止：发送失败可重试，恢复后同一事件可确认且仅入队一次")
    void brokerRecoveryAllowsRetryOfSameEvent() throws Exception {
        String queue = "feige.v2.notify.recovery." + java.util.UUID.randomUUID();
        new RabbitAdmin(connectionFactory).declareQueue(new org.springframework.amqp.core.Queue(
                queue, true, false, false, Map.of("x-queue-type", "quorum")));
        DomainEventEnvelope<Map<String, Object>> sent = envelope();

        try {
            execBroker("rabbitmqctl", "stop_app");
            EventTransport.TransportException outage = null;
            try {
                publisher.send(queue, sent);
            } catch (EventTransport.TransportException expected) {
                outage = expected;
            }
            assertThat(outage).as("broker 不可用不得伪报投递成功").isNotNull();
            assertThat(outage.retryable()).as("broker 连接故障应交给 Outbox 退避重试").isTrue();
        } finally {
            execBroker("rabbitmqctl", "start_app");
        }

        EventTransport.TransportException retryFailure = null;
        long recoveryDeadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < recoveryDeadline) {
            try {
                publisher.send(queue, sent);
                retryFailure = null;
                break;
            } catch (EventTransport.TransportException retryable) {
                retryFailure = retryable;
                assertThat(retryable.retryable()).as("恢复等待期间失败仍应可重试").isTrue();
                Thread.sleep(250);
            }
        }
        assertThat(retryFailure).as("broker 恢复后同一事件最终必须收到 confirm").isNull();

        RabbitTemplate probe = new RabbitTemplate(connectionFactory);
        org.springframework.amqp.core.Message message = probe.receive(queue, 5_000);
        assertThat(message).isNotNull();
        assertThat(consumer.decode(message, queue).envelope().eventId()).isEqualTo(sent.eventId());
        assertThat(probe.receive(queue, 500)).as("故障发送未投递，恢复后的重试只应产生一条 broker 消息")
                .isNull();
        new RabbitAdmin(connectionFactory).deleteQueue(queue);
    }

    private static void execBroker(String... command) throws Exception {
        var result = rabbit.execInContainer(command);
        assertThat(result.getExitCode())
                .as("RabbitMQ 故障注入/恢复命令必须成功: " + String.join(" ", command)
                        + " stderr=" + result.getStderr())
                .isZero();
    }

    @Test
    @DisplayName("confirm 关闭的工厂：退化为发后即忘（本地/单测形态），不阻塞投递")
    void withoutConfirmsSendStillDelivers() throws Exception {
        CachingConnectionFactory plain = new CachingConnectionFactory();
        try {
            plain.setHost(rabbit.getHost());
            plain.setPort(rabbit.getMappedPort(5672));
            plain.setUsername("guest");
            plain.setPassword("guest");
            RabbitTemplate plainTemplate = new RabbitTemplate(plain);
            plainTemplate.setMandatory(true);
            RabbitEventPublisher plainPublisher = new RabbitEventPublisher(plainTemplate,
                    new JacksonEventCodec(new AesGcmCipher(KEY)));
            DomainEventEnvelope<Map<String, Object>> sent = envelope();
            plainPublisher.send("feige.v2.notify.queue", sent);
            // 发后即忘形态不产生 confirm 计数，但消息必须真实到达队列
            RabbitTemplate probe = new RabbitTemplate(plain);
            assertThat(probe.receive("feige.v2.notify.queue", 5_000)).isNotNull();
        } finally {
            plain.destroy();
        }
    }
}
