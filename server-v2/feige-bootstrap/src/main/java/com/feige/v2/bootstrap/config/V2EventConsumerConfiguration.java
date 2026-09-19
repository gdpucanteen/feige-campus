package com.feige.v2.bootstrap.config;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.rabbit.RabbitAckProtocol;
import com.feige.v2.infrastructure.rabbit.RabbitEventConsumer;
import com.feige.v2.platform.event.InboxConsumerTemplate;
import com.feige.v2.platform.event.InboxEventDispatcher;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 事件消费侧装配（HANDOFF §15.7.7 的"listener 容器 + InboxConsumerTemplate 调用 + 手动 ACK"）。
 *
 * <p><b>订阅制 = 登记制</b>：容器只为 {@link InboxEventDispatcher#handledQueues()} 里的队列启动。
 * 当前 V2 还没有任何事件类型的<b>业务处理器</b>迁入（{@code NotificationApplicationService#notifyRecipient}
 * 等入口的领域调用方属于 Task 9/10），所以本装配启动时注册表为空、容器数为 0，并打一条 WARN
 * 点名全部 8 条工作队列"有拓扑无处理器"——这与资金 worker"没有出口不领取"同一条纪律：
 * 收下却没人处理的事件，要么被静默 ACK（丢事实），要么在队列里空转。
 * 业务处理器落地时，向 {@link #eventConsumerRegistry} 登记一行即可上线对应队列的消费。
 *
 * <p>ACK 协议见 {@link RabbitAckProtocol}：PROCESSED/DUPLICATE/DEAD → ack，
 * RETRY → nack(requeue=true)（quorum 队列的 x-delivery-limit 兜底，超限进 DLX）。
 */
@Configuration(proxyBeanMethods = false)
public class V2EventConsumerConfiguration {

    private static final Logger log = LoggerFactory.getLogger(V2EventConsumerConfiguration.class);

    /** definitions.json 声明的 8 条工作队列（与 EventKind.queueName() 同源），用于点名未处理的队列。 */
    private static final List<String> KNOWN_WORK_QUEUES = List.of(
            "feige.v2.money.queue", "feige.v2.trade.queue", "feige.v2.notify.queue", "feige.v2.search.queue",
            "feige.v2.cache.queue", "feige.v2.stats.queue", "feige.v2.ai.queue", "feige.v2.job.queue");

    /** 解码器与发布侧同一实例口径（同一把游标签名密钥域，见 V2InfrastructureConfiguration）。 */
    @Bean
    RabbitEventConsumer rabbitEventConsumer(JacksonEventCodec codec) {
        return new RabbitEventConsumer(codec);
    }

    /**
     * 事件处理器登记表。当前为空是<b>如实陈述</b>：还没有任何事件类型的消费者迁入 V2。
     * 登记形如 {@code registry.register("feige.v2.notify.queue", "CommentCreated", envelope -> ...)}。
     */
    @Bean
    InboxEventDispatcher.Registry eventConsumerRegistry() {
        return new InboxEventDispatcher.Registry();
    }

    @Bean
    InboxEventDispatcher inboxEventDispatcher(InboxConsumerTemplate template,
                                               InboxEventDispatcher.Registry registry) {
        InboxEventDispatcher dispatcher = registry.build(template);
        List<String> handled = dispatcher.handledQueues();
        List<String> unhandled = new ArrayList<>(KNOWN_WORK_QUEUES);
        unhandled.removeAll(handled);
        if (!unhandled.isEmpty()) {
            log.warn("事件队列 {} 有拓扑但没有业务处理器，消费容器不订阅（事件留在 broker 里可见）："
                    + "补齐消费者后向 eventConsumerRegistry 登记", unhandled);
        }
        return dispatcher;
    }

    /**
     * 手动 ACK 的消费容器：只为已登记队列各起一个容器；拓扑里 {@code x-single-active-consumer}
     * 的约定由 definitions.json 承担，容器侧用单消费者与它对齐。容器实现 SmartLifecycle，
     * 由 Spring 决定启停，这里绝不手动 start。
     */
    @Bean
    List<SimpleMessageListenerContainer> eventListenerContainers(ConnectionFactory connectionFactory,
                                                                 RabbitAdmin rabbitAdmin,
                                                                 InboxEventDispatcher dispatcher,
                                                                 RabbitEventConsumer consumer) {
        List<SimpleMessageListenerContainer> containers = new ArrayList<>();
        for (String queueName : dispatcher.handledQueues()) {
            rabbitAdmin.declareQueue(new Queue(queueName, true));
            SimpleMessageListenerContainer container = new SimpleMessageListenerContainer(connectionFactory);
            container.setQueueNames(queueName);
            container.setConcurrentConsumers(1);
            container.setMessageListener(
                    (org.springframework.amqp.rabbit.listener.api.ChannelAwareMessageListener) (message, channel) -> {
                long tag = message.getMessageProperties().getDeliveryTag();
                try {
                    var decoded = consumer.decode(message, queueName);
                    InboxConsumerTemplate.Result result = dispatcher.consume(
                            new InboxEventDispatcher.DecodedEvent(queueName, decoded.envelope(),
                                    decoded.payloadHash()));
                    RabbitAckProtocol.apply(channel, tag, result);
                } catch (RabbitEventConsumer.MalformedEventException malformed) {
                    // 无法建立 Inbox 幂等事实的报文（缺头/未登记事件）：直接交 DLX，绝不回环重投。
                    log.error("事件报文畸形，转 DLX queue={} : {}", queueName, malformed.getMessage());
                    basicNackQuietly(channel, tag);
                } catch (IOException io) {
                    log.error("事件 ACK/NACK 失败 queue={}：连接层问题由 broker 重投兜底", queueName, io);
                } catch (RuntimeException broken) {
                    // 解密/路由等非畸形失败：不 ack 也不 nack，消息留在 broker 侧（连接恢复后重投），
                    // 而不是伪装成已处理。
                    log.error("事件处理管线异常 queue={}", queueName, broken);
                }
            });
            containers.add(container);
        }
        return containers;
    }

    private static void basicNackQuietly(Channel channel, long tag) {
        try {
            channel.basicNack(tag, false, false);
        } catch (IOException ignored) {
            // 连接已断：broker 会按未确认重投，这里无事可做
        }
    }
}
