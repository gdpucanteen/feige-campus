package com.feige.v2.infrastructure.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.EventTransport.TransportException;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.security.AesGcmCipher;

/**
 * 生产侧与消费侧的<b>报文配对</b>契约（台账 §44）：
 * {@link RabbitEventPublisher} 写出的头，必须是 {@link RabbitEventConsumer#decode} 认为齐全的头。
 *
 * <p>这条配对此前只在"IT 自己手搓报文"的形状下被验证过：{@code EventDeliveryIT.encode} 自己
 * {@code setHeader("occurredAt", …)}，于是生产侧漏发这个头时，IT 依旧全绿，而真进程里每一条事件
 * 都会在 {@code decode} 第一步被判畸形、直接进 DLX——**rabbit 传输下事件链路一条都投递不到**。
 * 本用例不发 broker、不连库，唯一职责就是把"两侧对不对得上"钉死。
 *
 * <p>另两条判的是 {@link RabbitEventPublisher#HEADER_OCCURRED_AT} 这个头名不能只存在于字面量：
 * 一侧改名一侧没改，编译期不会有任何声响。
 */
class RabbitEventPublisherConsumerRoundTripTest {

    private static final byte[] KEY = new byte[32];
    private static final Instant OCCURRED_AT = Instant.parse("2026-09-21T01:02:03Z");
    private static final long TENANT = 9901L;

    static {
        for (int i = 0; i < KEY.length; i++) {
            KEY[i] = (byte) (i + 1);
        }
    }

    private static DomainEventEnvelope<Map<String, Object>> envelope(String eventId) {
        return new DomainEventEnvelope<>(eventId, EventKind.NOTIFICATION_ISSUED.eventType(),
                EventKind.NOTIFICATION_ISSUED.eventVersion(), "notification", PublicId.random().value(),
                TENANT, OCCURRED_AT, "trace-rabbit-roundtrip", EventKind.NOTIFICATION_ISSUED.producer(),
                Map.of("recipient", "u-1"), Map.of());
    }

    private static Message publishAndCapture(DomainEventEnvelope<Map<String, Object>> envelope)
            throws TransportException {
        JacksonEventCodec codec = new JacksonEventCodec(new AesGcmCipher(KEY));
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        // send 是 void：不打桩会让 Mockito 走真实方法，进而去初始化缺失的 amqp-client 类。
        doReturn(null).when(rabbit).execute(any());
        ArgumentCaptor<Message> captured = ArgumentCaptor.forClass(Message.class);
        new RabbitEventPublisher(rabbit, codec).send("feige.v2.notify.queue", envelope);
        try {
            org.mockito.Mockito.verify(rabbit).send(eq("feige.v2.notify.queue"), captured.capture());
        } catch (AssertionError missingSend) {
            throw new AssertionError("生产侧没有把消息交给 RabbitTemplate，配对无从谈起", missingSend);
        }
        return captured.getValue();
    }

    private static RabbitEventConsumer consumer() {
        return new RabbitEventConsumer(new JacksonEventCodec(new AesGcmCipher(KEY)));
    }

    @Test
    @DisplayName("生产侧发出的报文，消费侧必须解得回来（含 occurredAt/tenantId/traceId 等全部必填头）")
    void publishedMessageDecodesOnTheConsumingSide() throws TransportException {
        String eventId = PublicId.random().value();
        Message published = publishAndCapture(envelope(eventId));

        RabbitEventConsumer.Decoded decoded = consumer().decode(published, "feige.v2.notify.queue");

        assertThat(decoded.envelope().eventId()).isEqualTo(eventId);
        assertThat(decoded.envelope().occurredAt()).as("occurredAt 头必须真的跟着报文上线")
                .isEqualTo(OCCURRED_AT);
        assertThat(decoded.envelope().tenantId()).as("租户按十六进制窄化回来").isEqualTo(TENANT);
        assertThat(decoded.envelope().traceId()).isEqualTo("trace-rabbit-roundtrip");
        assertThat(decoded.envelope().payload().path("recipient").asText()).isEqualTo("u-1");
    }

    @Test
    @DisplayName("缺 occurredAt 头 → MalformedEventException：判据只认生产侧实际写出的那个头名")
    void missingOccurredAtHeaderIsMalformed() throws TransportException {
        Message published = publishAndCapture(envelope(PublicId.random().value()));
        published.getMessageProperties().getHeaders().remove(RabbitEventPublisher.HEADER_OCCURRED_AT);

        assertThatThrownBy(() -> consumer().decode(published, "feige.v2.notify.queue"))
                .isInstanceOf(RabbitEventConsumer.MalformedEventException.class)
                .hasMessageContaining("occurredAt");
    }

    @Test
    @DisplayName("事件 ID 用业务键拼 → MalformedEventException（走 DLX），不能落回裸 IAE 被无限重投")
    void businessKeyEventIdIsMalformedNotRuntimeBlurb() throws TransportException {
        // 生产侧构造期就挡业务键，所以这里手工把假 ID 塞进真实报文的头里，模拟外来/旧版本生产者。
        Message published = publishAndCapture(envelope(PublicId.random().value()));
        published.getMessageProperties().setHeader(RabbitEventPublisher.HEADER_EVENT_ID, "dm:not-a-uuid");

        assertThatThrownBy(() -> consumer().decode(published, "feige.v2.notify.queue"))
                .isInstanceOf(RabbitEventConsumer.MalformedEventException.class)
                .hasMessageContaining("不是规范 UUID");
    }

    @Test
    @DisplayName("租户头损坏（非十六进制）→ MalformedEventException（走 DLX），不能落回裸 NFE 被无限重投")
    void corruptedTenantHeaderIsMalformedNotRuntimeBlurb() throws TransportException {
        // 外来/被篡改的报文可能带任意头值：租户头解析是 decode 链上最后一个未类型化的入口，
        // 裸 NFE 会在容器侧走"不 ack 不 nack"分支，每条坏报文永久占一个 prefetch 槽位。
        Message published = publishAndCapture(envelope(PublicId.random().value()));
        published.getMessageProperties().setHeader(RabbitEventPublisher.HEADER_TENANT_ID, "not-hex-tenant");

        assertThatThrownBy(() -> consumer().decode(published, "feige.v2.notify.queue"))
                .isInstanceOf(RabbitEventConsumer.MalformedEventException.class)
                .hasMessageContaining("租户头");
    }

    @Test
    @DisplayName("负载被动过 → 不是畸形报文（幂等键仍可用，要走 Inbox 判重而不是被 broker 直接丢掉）")
    void tamperedPayloadIsNotClassifiedAsMalformed() throws TransportException {
        Message published = publishAndCapture(envelope(PublicId.random().value()));
        Message swapped = new Message("not-a-sealed-payload".getBytes(StandardCharsets.UTF_8),
                published.getMessageProperties());

        assertThatThrownBy(() -> consumer().decode(swapped, "feige.v2.notify.queue"))
                .isInstanceOf(IllegalStateException.class)
                .isNotInstanceOf(RabbitEventConsumer.MalformedEventException.class);
    }
}
