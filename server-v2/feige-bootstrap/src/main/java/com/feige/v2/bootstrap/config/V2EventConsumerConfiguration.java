package com.feige.v2.bootstrap.config;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.rabbit.RabbitAckProtocol;
import com.feige.v2.infrastructure.rabbit.RabbitEventConsumer;
import com.feige.v2.platform.event.InboxConsumerTemplate;
import com.feige.v2.platform.event.InboxEventDispatcher;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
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

    /**
     * definitions.json 声明的 8 条工作队列，用于点名"有拓扑但没有业务处理器"的那几类。
     *
     * <p>由 {@link EventKind.Category#queueName()} 现推而不是抄一份字面清单：抄的那份会与命名
     * 规则分家（新增分类时队列默默不在警告里，正好是最难发现的那类漏法）。
     */
    private static final List<String> KNOWN_WORK_QUEUES = Arrays.stream(EventKind.Category.values())
            .map(EventKind.Category::queueName).toList();

    /**
     * 延迟重投启用面（fullaudit-20261006 D-FA-030 后半）：非 SAC 五队列 RETRY 经
     * {@code <queue>.wait} TTL 等待队列退避重投；money/trade/job 三条 single-active-consumer
     * 队列保持 nack(requeue=true) 现语义（幂等重放，重投罕见且重投无害）。
     */
    private static final Set<String> DELAYED_RETRY_QUEUES = Set.of(
            EventKind.Category.NOTIFY.queueName(), EventKind.Category.SEARCH.queueName(),
            EventKind.Category.CACHE.queueName(), EventKind.Category.STATS.queueName(),
            EventKind.Category.AI.queueName());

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
     * 手动 ACK 的消费容器：只为已登记队列各起一颗。队列拓扑的唯一事实源是 definitions.json，
     * 这里不重复声明（也就不依赖 RabbitAdmin Bean）。
     *
     * <p><b>容器由 Spring Boot 自动装配的 {@code rabbitListenerContainerFactory} 造，而不是
     * {@code new SimpleMessageListenerContainer(cf)}</b>：手搓那颗容器不读
     * {@code spring.rabbitmq.listener.simple.*}——application.yml 写着 {@code prefetch: 16} 与
     * {@code concurrency/max-concurrency = 2/8}，容器实际停在 250 与 1（台账 §50.5 登记的
     * "整块配置对 V2 是装饰"）。走工厂之后这些口径只剩一处定义（yml），代码不再抄一份，
     * 也就不会再出现"改了 yml 而容器口径没跟着改"。
     *
     * <p>被代码钉住而不是交给运维的只有一项：{@code AcknowledgeMode.MANUAL}。监听器自己
     * ack/nack（见 {@link RabbitAckProtocol}），AUTO 下容器会在 listener 返回后再 ack 一次，
     * broker 以 {@code PRECONDITION_FAILED - unknown delivery tag} 关通道：真进程里没有任何事件
     * 能消费成（V2EventBackedE2EIT 在真上下文实测；两条 IT 用 basicGet 手驱动所以看不见）。
     *
     * <p>并发按 yml 生效（默认 2）不是放宽约束：Inbox 的 {@code insertIfAbsent} + attempts CAS
     * 本来就按"同一事件被两个消费者抢到，只有一个 PROCESSED、另一个记 DUPLICATE"写的。
     * 拓扑里 {@code x-single-active-consumer=true} 的只有三条（money / trade / job，
     * definitions.json 现扫；notify·search·cache·stats·ai 五条没有）——那三条的"一次只有一颗在消费"
     * 由 broker 负责，多出来那颗是热备；不再靠容器写死 1 去"对齐"一条本来不归它管的约束。
     *
     * <p>容器本身不进容器表，由 {@link #eventConsumerLifecycle} 那颗 SmartLifecycle 壳统一启停
     * （理由见 {@link EventConsumerContainers}）。
     */
    @Bean
    EventConsumerContainers eventConsumerContainers(SimpleRabbitListenerContainerFactory listenerContainers,
                                                    InboxEventDispatcher dispatcher,
                                                    RabbitEventConsumer consumer) {
        List<SimpleMessageListenerContainer> containers = new ArrayList<>();
        for (String queueName : dispatcher.handledQueues()) {
            SimpleMessageListenerContainer container = listenerContainers.createListenerContainer();
            container.setQueueNames(queueName);
            // 延迟重投只对非 SAC 五队列启用（fullaudit-20261006 D-FA-030 后半）：
            // money/trade/job 保持 nack(requeue=true) 现语义（single-active + 幂等重放，重投罕见）。
            boolean delayedRetry = DELAYED_RETRY_QUEUES.contains(queueName);
            // ACK 协议由监听器执行 ⇒ 容器必须 MANUAL，这一项不交给 yml 决定（理由见方法注释）。
            container.setAcknowledgeMode(org.springframework.amqp.core.AcknowledgeMode.MANUAL);
            container.setMessageListener(
                    (org.springframework.amqp.rabbit.listener.api.ChannelAwareMessageListener) (message, channel) -> {
                long tag = message.getMessageProperties().getDeliveryTag();
                RabbitEventConsumer.Decoded decoded = null;
                try {
                    decoded = consumer.decode(message, queueName);
                    InboxConsumerTemplate.Result result = dispatcher.consume(
                            new InboxEventDispatcher.DecodedEvent(queueName, decoded.envelope(),
                                    decoded.payloadHash()));
                    if (delayedRetry && result == InboxConsumerTemplate.Result.RETRY) {
                        // 延迟重投（fullaudit-20261006 D-FA-030 后半）：原件重发到 TTL 等待队列，
                        // 不再 nack(requeue=true) 毫秒级烧穿 delivery-limit。wait 队列缺失等
                        // 拓扑异常回退既有 requeue 语义（重投进度有兜底，绝不卡死）。
                        try {
                            RabbitAckProtocol.retryViaWaitQueue(channel, tag, queueName,
                                    message.getBody(), message.getMessageProperties().getHeaders());
                        } catch (IOException waitUnavailable) {
                            log.warn("延迟重投失败，回退立即重投 queue={} : {}",
                                    queueName, waitUnavailable.getMessage());
                            RabbitAckProtocol.apply(channel, tag, result);
                        }
                    } else {
                        RabbitAckProtocol.apply(channel, tag, result);
                    }
                } catch (RabbitEventConsumer.MalformedEventException malformed) {
                    // 无法建立 Inbox 幂等事实的报文（缺头/未登记事件）：直接交 DLX，绝不回环重投。
                    log.error("事件报文畸形，转 DLX queue={} : {}", queueName, malformed.getMessage());
                    basicNackQuietly(channel, tag);
                } catch (RabbitEventConsumer.PayloadUnsealFailure unseal) {
                    // 负载解封失败（换钥/AAD/哈希被改）：eventId 可用 ⇒ 建 Inbox 死信事实并按 DEAD
                    // 确认——留在 broker 无限重投会占死 prefetch 槽位且永不收敛（D-B26-001）。
                    log.error("事件负载解封失败，落 Inbox 死信 queue={} eventId={} : {}",
                            queueName, unseal.eventId(), unseal.getMessage());
                    RabbitAckProtocol.apply(channel, tag, dispatcher.deadLetterUnprocessed(queueName,
                            unseal.eventId(), unseal.eventType(), unseal.eventVersion(), unseal.payloadHash(),
                            String.valueOf(unseal.getMessage())));
                } catch (IllegalArgumentException drift) {
                    if (decoded == null) {
                        // decode 自身的未归类异常退回原兜底语义（畸形分支已覆盖其类型化路径）。
                        log.error("事件处理管线异常 queue={}", queueName, drift);
                        return;
                    }
                    // 已解码但队列没有该类型的处理器 = 登记表与拓扑漂移：确定性失败，落 Inbox 死信
                    // 表后 DEAD 确认。信封完整，可精确复核与授权重放。
                    log.error("事件登记表漂移，落 Inbox 死信 queue={} eventId={} : {}",
                            queueName, decoded.envelope().eventId(), drift.getMessage());
                    RabbitAckProtocol.apply(channel, tag, dispatcher.deadLetterUnprocessed(queueName,
                            decoded.envelope().eventId(), decoded.envelope().eventType(),
                            decoded.envelope().eventVersion(), decoded.payloadHash(),
                            "登记表漂移: " + drift.getMessage()));
                } catch (IOException io) {
                    log.error("事件 ACK/NACK 失败 queue={}：连接层问题由 broker 重投兜底", queueName, io);
                } catch (RuntimeException broken) {
                    // 其余未知运行时失败（多为基础设施抖动）：不 ack 也不 nack，消息留在 broker 侧
                    // （连接恢复后重投），而不是伪装成已处理。
                    log.error("事件处理管线异常 queue={}", queueName, broken);
                }
            });
            containers.add(container);
        }
        return new EventConsumerContainers(List.copyOf(containers));
    }

    /**
     * 消费容器的启停壳。
     *
     * <p><b>为什么是一颗 SmartLifecycle 壳而不是把容器列表暴露成 Bean</b>（W8-E2E-P0-2）：
     * {@code @Bean List<SimpleMessageListenerContainer>} 在 Spring 眼里是"一个 List 类型的 Bean"，
     * LifecycleBeanPostProcessor 只认 {@code instanceof Lifecycle} 的 Bean——List 里的容器
     * 永远不会被 start()，事件留在 broker 里无人消费。壳统一 start/stop，容器不进容器表。
     */
    @Bean
    org.springframework.context.SmartLifecycle eventConsumerLifecycle(EventConsumerContainers containers) {
        List<SimpleMessageListenerContainer> listenerContainers = containers.containers();
        return new org.springframework.context.SmartLifecycle() {
            private volatile boolean running;

            @Override
            public void start() {
                listenerContainers.forEach(SimpleMessageListenerContainer::start);
                running = true;
            }

            @Override
            public void stop() {
                listenerContainers.forEach(SimpleMessageListenerContainer::stop);
                running = false;
            }

            @Override
            public boolean isRunning() {
                return running;
            }

            @Override
            public boolean isAutoStartup() {
                return !listenerContainers.isEmpty()
                        && listenerContainers.stream().allMatch(SimpleMessageListenerContainer::isAutoStartup);
            }
        };
    }

    /**
     * 已建成的消费容器清单：容器本身按上面的说明不是 Bean，因此"这一轮到底订阅了哪些队列、
     * 每颗容器的 prefetch/并发/ACK 模式是多少"必须经这个读数才看得见——
     * 没有它，装配口径只能靠启动日志人眼复核（真进程 E2E 里那条 basicGet 手驱动的 IT
     * 就是因为看不见容器才漏掉了 §50.3 的 AUTO ack 缺口）。
     */
    public record EventConsumerContainers(List<SimpleMessageListenerContainer> containers) {

        public EventConsumerContainers {
            containers = List.copyOf(Objects.requireNonNull(containers, "containers"));
        }
    }

    private static void basicNackQuietly(Channel channel, long tag) {
        try {
            channel.basicNack(tag, false, false);
        } catch (IOException ignored) {
            // 连接已断：broker 会按未确认重投，这里无事可做
        }
    }
}
