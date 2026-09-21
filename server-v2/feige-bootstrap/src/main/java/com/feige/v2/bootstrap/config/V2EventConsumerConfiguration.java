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
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 事件消费侧装配（HANDOFF §15.7.7 的"listener 容器 + InboxConsumerTemplate 调用 + 手动 ACK"）。
 *
 * <p><b>订阅制 = 登记制</b>：容器只为 {@link InboxEventDispatcher#handledQueues()} 里的队列启动。
 * 登记处只有一个：{@link V2EventBusinessHandlerConfiguration}（往本文件加登记是无效的，那边才是
 * 注入 dispatcher 的那一份）。没被任何处理器覆盖的工作队列会在启动时打一条 WARN 点名——
 * 这与资金 worker"没有出口不领取"同一条纪律：收下却没人处理的事件，
 * 要么被静默 ACK（丢事实），要么在队列里空转。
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
     * 事件分发器。登记表的<b>唯一</b>来源是
     * {@link V2EventBusinessHandlerConfiguration#businessEventConsumerRegistry}。
     *
     * <p>本文件过去还自带一份"空登记表"Bean，而那边用 {@code @Primary} 覆盖它——于是照着旧注释
     * 往这份里加一行的人会被静默吞掉（注入 dispatcher 的从来不是它）。整份删掉：
     * 登记处只有一份这件事，现在由编译期而不是注释保证。
     */
    @Bean
    InboxEventDispatcher inboxEventDispatcher(InboxConsumerTemplate template,
                                               InboxEventDispatcher.Registry registry) {
        InboxEventDispatcher dispatcher = registry.build(template);
        List<String> handled = dispatcher.handledQueues();
        List<String> unhandled = new ArrayList<>(KNOWN_WORK_QUEUES);
        unhandled.removeAll(handled);
        if (!unhandled.isEmpty()) {
            log.warn("事件队列 {} 有拓扑但没有业务处理器，消费容器不订阅（事件留在 broker 里可见）："
                    + "补齐消费者后在 V2EventBusinessHandlerConfiguration 登记一行", unhandled);
        }
        return dispatcher;
    }

    /**
     * 手动 ACK 的消费容器：只为已登记队列各起一个容器；拓扑里 {@code x-single-active-consumer}
     * 的约定由 definitions.json 承担，容器侧用单消费者与它对齐。队列拓扑的唯一事实源是
     * definitions.json，这里不重复声明（也就不依赖 RabbitAdmin Bean）。
     *
     * <p><b>为什么是一颗 SmartLifecycle 壳而不是把容器列表暴露成 Bean</b>（W8-E2E-P0-2）：
     * {@code @Bean List<SimpleMessageListenerContainer>} 在 Spring 眼里是"一个 List 类型的 Bean"，
     * LifecycleBeanPostProcessor 只认 {@code instanceof Lifecycle} 的 Bean——List 里的容器
     * 永远不会被 start()，事件留在 broker 里无人消费。壳统一 start/stop，容器不进容器表。
     */
    @Bean
    org.springframework.context.SmartLifecycle eventConsumerLifecycle(ConnectionFactory connectionFactory,
                                                                      InboxEventDispatcher dispatcher,
                                                                      RabbitEventConsumer consumer) {
        List<SimpleMessageListenerContainer> containers = new ArrayList<>();
        for (String queueName : dispatcher.handledQueues()) {
            SimpleMessageListenerContainer container = new SimpleMessageListenerContainer(connectionFactory);
            container.setQueueNames(queueName);
            // 监听器自己 ack/nack（见 RabbitAckProtocol），容器就必须是 MANUAL。
            // 缺省 AUTO 时容器会在 listener 返回后再 ack 一次，broker 以
            // PRECONDITION_FAILED - unknown delivery tag 直接关通道：真进程里没有任何事件
            // 能消费成（V2EventBackedE2EIT 在真上下文实测，两条 IT 用 basicGet 手驱动所以看不见）。
            container.setAcknowledgeMode(org.springframework.amqp.core.AcknowledgeMode.MANUAL);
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
        return new org.springframework.context.SmartLifecycle() {
            private volatile boolean running;

            @Override
            public void start() {
                containers.forEach(SimpleMessageListenerContainer::start);
                running = true;
            }

            @Override
            public void stop() {
                containers.forEach(SimpleMessageListenerContainer::stop);
                running = false;
            }

            @Override
            public boolean isRunning() {
                return running;
            }
        };
    }

    private static void basicNackQuietly(Channel channel, long tag) {
        try {
            channel.basicNack(tag, false, false);
        } catch (IOException ignored) {
            // 连接已断：broker 会按未确认重投，这里无事可做
        }
    }
}
