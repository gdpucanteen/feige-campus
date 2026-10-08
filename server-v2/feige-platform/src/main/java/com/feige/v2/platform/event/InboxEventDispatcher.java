package com.feige.v2.platform.event;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.platform.port.InboxRepository;

import java.util.Collections;

/**
 * 事件路由器：把一个队列里到达的事件按 {@code eventType} 分派给已登记的业务处理器，
 * 幂等、重试预算与死信全部委托给 {@link InboxConsumerTemplate}（consumerGroup = 队列名）。
 *
 * <p><b>登记制，不是发现制</b>：没有登记处理器的队列，监听容器就不应该订阅它
 * （与资金 worker "没有出口不领取"同一条纪律）——收下却没人处理的事件要么被静默 ACK 掉
 * （丢事实），要么在队列里空转。{@link #handledQueues()} 是监听容器订阅清单的唯一来源。
 */
public final class InboxEventDispatcher {

    /** queueName → (eventType → handler)。 */
    private final Map<String, Map<String, InboxConsumerTemplate.BusinessHandler>> handlers;
    private final InboxConsumerTemplate template;

    public InboxEventDispatcher(InboxConsumerTemplate template,
                                Map<String, Map<String, InboxConsumerTemplate.BusinessHandler>> handlers) {
        this.template = Objects.requireNonNull(template, "template");
        Map<String, Map<String, InboxConsumerTemplate.BusinessHandler>> copied = new LinkedHashMap<>();
        handlers.forEach((queue, byType) -> {
            Objects.requireNonNull(queue, "queue");
            if (byType != null && !byType.isEmpty()) {
                copied.put(queue, Map.copyOf(byType));
            }
        });
        this.handlers = Map.copyOf(copied);
    }

    /** 有处理器的队列：监听容器只允许订阅这里的队列。 */
    public List<String> handledQueues() {
        return List.copyOf(handlers.keySet());
    }

    /**
     * 处理一条已解码的事件。
     *
     * @throws IllegalArgumentException 该队列没有登记这个事件类型的处理器——
     *                                  调用方把它按"不可重试"进死信（说明登记表与拓扑漂移了）
     */
    public InboxConsumerTemplate.Result consume(DecodedEvent decoded) {
        Objects.requireNonNull(decoded, "decoded");
        String queue = decoded.queueName();
        DomainEventEnvelope<?> envelope = decoded.envelope();
        Map<String, InboxConsumerTemplate.BusinessHandler> byType = handlers.get(queue);
        if (byType == null) {
            throw new IllegalArgumentException("队列 " + queue + " 没有登记任何事件处理器");
        }
        InboxConsumerTemplate.BusinessHandler handler = byType.get(envelope.eventType());
        if (handler == null) {
            throw new IllegalArgumentException("事件 " + envelope.eventType() + "@" + envelope.eventVersion()
                    + " 在队列 " + queue + " 上没有登记处理器");
        }
        return template.consume(queue, envelope, decoded.payloadHash(), handler);
    }

    /**
     * 解码/路由阶段确定性失败的死信入口（D-B26-001）：处理器从未到达、无法走
     * {@link #consume(DecodedEvent)}，由监听层以事件头/信封里的身份事实直接落
     * Inbox→死信表并按 DEAD 确认。语义见 {@link InboxConsumerTemplate#deadLetterUnprocessed}。
     */
    public InboxConsumerTemplate.Result deadLetterUnprocessed(String queueName, String eventId, String eventType,
                                                              int eventVersion, String payloadHash, String reason) {
        return template.deadLetterUnprocessed(queueName, eventId, eventType, eventVersion, payloadHash, reason);
    }

    /** 与传输层解耦的解码产物，便于在无 AMQP 的单测里驱动。 */
    public record DecodedEvent(String queueName, DomainEventEnvelope<?> envelope, String payloadHash) {

        public DecodedEvent {
            Objects.requireNonNull(queueName, "queueName");
            Objects.requireNonNull(envelope, "envelope");
            Objects.requireNonNull(payloadHash, "payloadHash");
        }
    }

    /** 构建期的登记器：装配处按"队列 → 事件类型 → 处理器"逐条登记后 build。 */
    public static final class Registry {

        private final Map<String, Map<String, InboxConsumerTemplate.BusinessHandler>> handlers =
                new LinkedHashMap<>();

        public Registry register(String queueName, String eventType, InboxConsumerTemplate.BusinessHandler handler) {
            Objects.requireNonNull(queueName, "queueName");
            Objects.requireNonNull(eventType, "eventType");
            Objects.requireNonNull(handler, "handler");
            handlers.computeIfAbsent(queueName, key -> new LinkedHashMap<>());
            if (handlers.get(queueName).putIfAbsent(eventType, handler) != null) {
                throw new IllegalArgumentException("事件 " + eventType + " 在队列 " + queueName
                        + " 上重复登记处理器");
            }
            return this;
        }

        public InboxEventDispatcher build(InboxConsumerTemplate template) {
            return new InboxEventDispatcher(template, handlers);
        }

        public List<String> registeredEventTypes(String queueName) {
            return Collections.unmodifiableList(new ArrayList<>(handlers.getOrDefault(queueName, Map.of()).keySet()));
        }
    }
}
