package com.feige.v2.bootstrap.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.rabbit.RabbitEventConsumer;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.event.EventBusMetrics;
import com.feige.v2.platform.event.InboxConsumerTemplate;
import com.feige.v2.platform.event.InboxEventDispatcher;
import com.feige.v2.platform.port.DeadLetterRepository;
import com.feige.v2.platform.port.InboxRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;

/**
 * 消费容器装配口径的结构哨兵（台账 §58 的收口，prefetch/并发的**数值**是否真落到线上传输层由
 * 真 broker E2E 的 {@code listenerConsumersCarryConfiguredPrefetchAndConcurrency} 负责——
 * Spring AMQP 3.2 对这两项没有 public getter（{@code getPrefetchCount()} 是 protected，
 * {@code SimpleMessageListenerContainer} 只有并发数的 setter），在 Java 侧断言只能靠反射，等于自证）。
 *
 * <p>本类钉住两条只有装配代码本身能说明的事实：
 * <ol>
 *   <li><b>容器出自注入的工厂</b>：工厂配 {@code autoStartup=false} 后容器必须带上这个读数。
 *       此前容器是 {@code new SimpleMessageListenerContainer(cf)} 手搓的，那类构造器不读
 *       {@code spring.rabbitmq.listener.simple.*}，于是 yml 整块配置对 V2 是装饰；
 *       退回手搓写法时这一条立刻翻红（容器缺省 autoStartup=true）。</li>
 *   <li><b>ACK 模式不跟随运维配置</b>：工厂<b>刻意配成 AUTO</b>，容器仍必须是 MANUAL。
 *       监听器自己 ack/nack（{@link com.feige.v2.infrastructure.rabbit.RabbitAckProtocol}），
 *       AUTO 下容器会在 listener 返回后再 ack 一次，broker 以
 *       {@code PRECONDITION_FAILED - unknown delivery tag} 关通道（§50.3）。
 *       这一条不能靠"yml 恰好也写着 manual"蒙过去，所以工厂在这里偏不给 MANUAL。</li>
 * </ol>
 */
@DisplayName("事件消费容器：口径来自注入的工厂，ACK 模式由协议钉住")
class V2EventConsumerConfigurationTest {

    private static final String SEARCH_QUEUE = "feige.v2.search.queue";
    private static final byte[] CIPHER_KEY =
            "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);

    @Test
    @DisplayName("一颗登记队列一颗容器；工厂的 autoStartup 落地；AUTO 工厂也被改成 MANUAL")
    void containersComeFromTheFactoryAndPinManualAck() {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(new CachingConnectionFactory("localhost"));
        factory.setPrefetchCount(16);
        factory.setConcurrentConsumers(2);
        factory.setMaxConcurrentConsumers(8);
        factory.setAcknowledgeMode(AcknowledgeMode.AUTO);
        factory.setAutoStartup(false);

        V2EventConsumerConfiguration.EventConsumerContainers built = new V2EventConsumerConfiguration()
                .eventConsumerContainers(factory, dispatcher(),
                        new RabbitEventConsumer(new JacksonEventCodec(new AesGcmCipher(CIPHER_KEY))));

        assertThat(built.containers()).as("一颗已登记队列一颗容器").hasSize(1);
        SimpleMessageListenerContainer container = built.containers().get(0);
        assertThat(List.of(container.getQueueNames())).containsExactly(SEARCH_QUEUE);
        assertThat(container.isAutoStartup())
                .as("容器必须由注入的工厂造出来：工厂口径要能落进容器").isFalse();
        assertThat(container.getAcknowledgeMode())
                .as("工厂给 AUTO 也必须改回 MANUAL：监听器自己 ack/nack（台账 §50.3）")
                .isEqualTo(AcknowledgeMode.MANUAL);
    }

    @Test
    @DisplayName("容器清单不是裸 List Bean：启停壳必须按它 start/stop（W8-E2E-P0-2 的形态）")
    void lifecycleShellDrivesTheContainerList() {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(new CachingConnectionFactory("localhost"));
        // autoStartup=false 且不 start()：本用例只看壳的记账，不去连 broker（真启停由 E2E 覆盖）
        factory.setAutoStartup(false);
        V2EventConsumerConfiguration.EventConsumerContainers containers =
                new V2EventConsumerConfiguration().eventConsumerContainers(factory, dispatcher(),
                        new RabbitEventConsumer(new JacksonEventCodec(new AesGcmCipher(CIPHER_KEY))));

        org.springframework.context.SmartLifecycle shell =
                new V2EventConsumerConfiguration().eventConsumerLifecycle(containers);
        assertThat(shell.isRunning()).as("刚装配好不应已在跑").isFalse();
        assertThat(shell.isAutoStartup())
                .as("台架显式关闭 broker listener 时，启停壳也不能绕过 autoStartup=false").isFalse();
        assertThat(containers.containers()).allSatisfy(container ->
                assertThat(container.isRunning()).as("启停壳还没 start 时容器不该自己活着").isFalse());
    }

    @Test
    @DisplayName("工厂启用 autoStartup 时，启停壳仍随 Spring 上下文自动启动")
    void lifecycleShellAutoStartsWhenFactoryEnablesIt() {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(new CachingConnectionFactory("localhost"));
        factory.setAutoStartup(true);
        V2EventConsumerConfiguration.EventConsumerContainers containers =
                new V2EventConsumerConfiguration().eventConsumerContainers(factory, dispatcher(),
                        new RabbitEventConsumer(new JacksonEventCodec(new AesGcmCipher(CIPHER_KEY))));

        org.springframework.context.SmartLifecycle shell =
                new V2EventConsumerConfiguration().eventConsumerLifecycle(containers);

        assertThat(shell.isAutoStartup()).isTrue();
    }

    /** 只登记搜索队列：本用例测的是容器口径，不是路由表。 */
    private static InboxEventDispatcher dispatcher() {
        InboxConsumerTemplate template = new InboxConsumerTemplate(mock(InboxRepository.class),
                mock(DeadLetterRepository.class), TimeProvider.system(), 5, EventBusMetrics.noop());
        return new InboxEventDispatcher(template, Map.of(SEARCH_QUEUE,
                Map.of("search.indexUpsert", envelope -> "guarded")));
    }
}
