package com.feige.v2.bootstrap.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import tools.jackson.core.JacksonException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.infrastructure.rabbit.RabbitAckProtocol;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 死信拓扑的结构门禁：一条死信只能进它自己那一条 DLQ（台账 §66）。
 *
 * <p>为什么要有这条：{@code feige.v2.dlx} 曾经是 {@code fanout} 且 8 条绑定的路由键全为空串——
 * fanout 交换机<b>无条件忽略路由键</b>并把消息投给每一条绑定，于是每条死信被复制进全部 8 条 DLQ。
 * 这条事实只有在 broker 上量得出来（本轮在隔离节点实测：1 条死信 → 8 份副本），而 broker 不会
 * 自己抗议，所以这里按 definitions.json 的结构判：交换机类型必须认路由键、每条 DLQ 必须有唯一
 * 的键、每个工作队列必须显式声明那个键。
 *
 * <p>判据的分母取 {@link EventKind.Category#values()} 全部 8 个，而不是"有事件的分类"——
 * {@code AI} 今天没有任何 EventKind 指向它（卡片 #25），若按事件反推就会永远跳过它那条拓扑。
 */
@DisplayName("死信拓扑：DLX 必须按分类路由，不得广播给全部 DLQ")
class V2DeadLetterTopologyTest {

    private static final String DLX = "feige.v2.dlx";
    /** 延迟重投启用面（fullaudit-20261006 D-FA-030 后半）：与 V2EventConsumerConfiguration 同口径。 */
    private static final java.util.Set<String> DELAYED_RETRY_QUEUES = java.util.Set.of(
            EventKind.Category.NOTIFY.queueName(), EventKind.Category.SEARCH.queueName(),
            EventKind.Category.CACHE.queueName(), EventKind.Category.STATS.queueName(),
            EventKind.Category.AI.queueName());
    private static final JsonMapper JSON = new JsonMapper();

    @Test
    @DisplayName("definitions.json：8 个分类各自一条死信路，且 DLX 认路由键")
    void shippedTopologyRoutesEachDeadLetterToOneQueue() {
        assertOneToOne(readShippedDefinitions());
    }

    @Test
    @DisplayName("反面自证：把 DLX 改回 fanout 时，判据必须点名它（否则这条门禁没有判别力）")
    void theGuardRejectsAFanoutDeadLetterExchange() {
        ObjectNode mutated = readShippedDefinitions().deepCopy();
        ((ObjectNode) exchangeNode(mutated, DLX)).put("type", "fanout");
        assertThatThrownBy(() -> assertOneToOne(mutated))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(DLX)
                .hasMessageContaining("fanout");
    }

    @Test
    @DisplayName("反面自证：只要有一条工作队列漏了 x-dead-letter-routing-key，判据就要点名它")
    void theGuardNamesAWorkQueueMissingItsDeadLetterRoutingKey() {
        ObjectNode mutated = readShippedDefinitions().deepCopy();
        for (JsonNode queue : mutated.withArray("queues")) {
            if (queue.path("name").asText().endsWith(".queue")) {
                ((ObjectNode) queue.path("arguments")).remove("x-dead-letter-routing-key");
                break;
            }
        }
        assertThatThrownBy(() -> assertOneToOne(mutated))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("x-dead-letter-routing-key");
    }

    @Test
    @DisplayName("反面自证：把某条 DLQ 退成 classic 时，判据必须点名它（重驱扫描依赖这件事）")
    void theGuardRejectsAClassicDeadLetterQueue() {
        ObjectNode mutated = readShippedDefinitions().deepCopy();
        int removed = 0;
        for (JsonNode queue : mutated.withArray("queues")) {
            if (queue.path("name").asText().endsWith(".dlq")
                    && ((ObjectNode) queue.path("arguments")).remove("x-queue-type") != null) {
                removed++;
                break;
            }
        }
        assertThat(removed).as("变异没打到任何 DLQ，这条自证就是空转").isEqualTo(1);
        assertThatThrownBy(() -> assertOneToOne(mutated))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(".dlq")
                .hasMessageContaining("quorum");
    }

    /** 结构判据：每一项失败都要点出是哪个分类、读到的是什么值。 */
    private static void assertOneToOne(JsonNode definitions) {
        JsonNode exchange = exchangeNode(definitions, DLX);
        String type = exchange.path("type").asText();
        // fanout 与 headers 之外的键语义不同：只有 direct 保证"一个键一条队列"，topic 需要通配匹配。
        assertThat(type)
                .as("%s 的类型必须按路由键判别去向；fanout 会把每条死信投给全部绑定队列（实测 1→8）", DLX)
                .isEqualTo("direct");

        Map<String, JsonNode> queues = indexByName(definitions.withArray("queues"));
        assertThat(queues).as("队列总数 = 8 工作 + 8 死信 + 5 退避等待（D-FA-030）")
                .hasSize(2 * EventKind.Category.values().length + DELAYED_RETRY_QUEUES.size());

        List<String> deadLetterBindingKeys = new ArrayList<>();
        for (JsonNode binding : definitions.withArray("bindings")) {
            if (binding.path("source").asText().equals(DLX)) {
                String key = binding.path("routing_key").asText();
                assertThat(key)
                        .as("%s 的每条绑定都必须带路由键；空串在 direct 交换机上永不匹配，原件会被静默丢弃",
                                DLX)
                        .isNotBlank();
                deadLetterBindingKeys.add(key);
            }
        }
        assertThat(deadLetterBindingKeys)
                .as("DLX 绑定数必须与分类数相等，一个键只指一条队列")
                .hasSize(EventKind.Category.values().length)
                .doesNotHaveDuplicates();

        for (EventKind.Category category : EventKind.Category.values()) {
            String workQueue = category.queueName();
            String deadLetterQueue = category.deadLetterQueueName();
            JsonNode arguments = required(queues.get(workQueue), workQueue).path("arguments");
            assertThat(arguments.path("x-dead-letter-exchange").asText())
                    .as("%s 必须挂到 %s", workQueue, DLX)
                    .isEqualTo(DLX);
            assertThat(arguments.path("x-dead-letter-routing-key").asText())
                    .as("%s 的 x-dead-letter-routing-key 必须显式声明死信去处；这个键与 DLX 上唯一的"
                                    + "绑定键同源（都由 Category 命名）",
                            workQueue)
                    .isEqualTo(deadLetterQueue);
            assertThat(queues).as("分类 %s 的死信队列必须存在", category).containsKey(deadLetterQueue);
            // 这条不是格式洁癖：classic 队列上 nack(requeue=true) 回到队头，
            // RabbitDeadLetterRedrive 的扫描会在第一条无关原件上原地打转，把"明明有原件"的死信
            // 判成不可重放（本轮两侧都实测过：quorum 返回 1、classic 返回 0）。
            assertThat(queues.get(deadLetterQueue).path("arguments").path("x-queue-type").asText())
                    .as("%s 必须是 quorum，否则重驱扫描走不过队头的无关原件", deadLetterQueue)
                    .isEqualTo("quorum");
            assertThat(deadLetterBindingKeys)
                    .as("分类 %s 的死信键要有对应绑定，否则原件无处可去", category)
                    .contains(deadLetterQueue);
        }
    }

    @Test
    @DisplayName("退避等待队列（D-FA-030 后半）：五条非 SAC 分类各一条 .wait，TTL+DLX 必须回指自己的工作队列")
    void waitQueuesParkRetriesAndReturnToTheirWorkQueue() {
        assertWaitQueueTopology(readShippedDefinitions());
    }

    @Test
    @DisplayName("反面自证：把某条 wait 队列的回指键改投他类时，判据必须点名它")
    void theGuardRejectsAMisroutedWaitQueue() {
        ObjectNode mutated = readShippedDefinitions().deepCopy();
        for (JsonNode queue : mutated.withArray("queues")) {
            if (queue.path("name").asText().equals("feige.v2.notify.wait")) {
                ((ObjectNode) queue.path("arguments")).put("x-dead-letter-routing-key", "feige.v2.money.queue");
                break;
            }
        }
        assertThatThrownBy(() -> assertWaitQueueTopology(mutated))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("feige.v2.notify.wait")
                .hasMessageContaining("feige.v2.money.queue");
    }

    /** wait 队列的结构判据：存在性/quorum/正 TTL/DLX 回指自己的工作队列，非启用分类不得声明。 */
    private static void assertWaitQueueTopology(JsonNode definitions) {
        Map<String, JsonNode> queues = indexByName(definitions.withArray("queues"));
        for (EventKind.Category category : EventKind.Category.values()) {
            String workQueue = category.queueName();
            String waitQueue = RabbitAckProtocol.toWaitQueueName(workQueue);
            if (!DELAYED_RETRY_QUEUES.contains(workQueue)) {
                assertThat(queues).as("分类 %s 不启用延迟重投，不得声明等待队列", category)
                        .doesNotContainKey(waitQueue);
                continue;
            }
            JsonNode arguments = required(queues.get(waitQueue), waitQueue).path("arguments");
            assertThat(arguments.path("x-queue-type").asText())
                    .as("%s 必须是 quorum（与全部拓扑同纪律）", waitQueue).isEqualTo("quorum");
            assertThat(arguments.path("x-message-ttl").asInt())
                    .as("%s 的退避 TTL 必须为正（毫秒）", waitQueue).isPositive();
            assertThat(arguments.path("x-dead-letter-exchange").asText())
                    .as("%s 经默认交换器按 routing key 回工作队列", waitQueue).isEmpty();
            assertThat(arguments.path("x-dead-letter-routing-key").asText())
                    .as("%s 必须回指自己的工作队列，不得错投他类", waitQueue).isEqualTo(workQueue);
        }
    }

    private static JsonNode required(JsonNode queue, String name) {
        assertThat(queue).as("definitions.json 里没有声明 %s", name).isNotNull();
        return queue;
    }

    private static JsonNode exchangeNode(JsonNode definitions, String name) {
        for (JsonNode exchange : definitions.withArray("exchanges")) {
            if (exchange.path("name").asText().equals(name)) {
                return exchange;
            }
        }
        throw new AssertionError("definitions.json 里没有交换机 " + name);
    }

    private static Map<String, JsonNode> indexByName(JsonNode array) {
        Map<String, JsonNode> byName = new LinkedHashMap<>();
        array.forEach(node -> byName.put(node.path("name").asText(), node));
        return byName;
    }

    private static ObjectNode readShippedDefinitions() {
        Path file = repoFile("docker-v2/rabbitmq/definitions.json");
        try {
            return (ObjectNode) JSON.readTree(file.toFile());
        } catch (JacksonException ex) {
            throw new IllegalStateException("读不到 definitions.json: " + file, ex);
        }
    }

    /** 从模块目录往上找到仓库根（与 {@code V2ComposeRabbitPropertyBindingTest} 同一口径）。 */
    private static Path repoFile(String relative) {
        Path start = Path.of("").toAbsolutePath();
        for (Path cursor = start; cursor != null; cursor = cursor.getParent()) {
            Path candidate = cursor.resolve(relative);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("找不到 " + relative + "（从 " + start + " 逐级往上找）");
    }
}
