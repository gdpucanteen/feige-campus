package com.feige.v2.bootstrap.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.amqp.autoconfigure.RabbitProperties;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.UnboundConfigurationPropertiesException;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/**
 * {@code docker-v2/docker-compose.yml} 里每一行 {@code SPRING_RABBITMQ_*} 都必须真能进
 * {@link RabbitProperties}（台账 §58.8）。
 *
 * <p>为什么现在补这条：§58 之前 V2 的事件容器是手搓的，那一整块 {@code listener.simple.*} 配了也不生效；
 * 从 §58 起容器由 Boot 自动装配的工厂造，"写了就生效"第一次成为事实。也正是从这一刻起，同一块里
 * <b>写得像开关、但 Boot 根本没有这个键</b>的行会变成新的坑——它不改任何行为，却会让人以为某个行为
 * 被配置过。现扫抓到的第一条就是 {@code SPRING_RABBITMQ_LISTENER_SIMPLE_RETRY_STATEFUL_ENABLED}：
 * {@code listener.simple.retry} 下面只有 {@code stateless / enabled / maxAttempts / initialInterval /
 * multiplier / maxInterval}，<b>没有 stateful 这一层</b> ⇒ 那行从写下那天起就没进过任何 Bean。
 *
 * <p>判据用 Spring 自己的 {@link NoUnboundElementsBindHandler}（只有真绑定器知道哪些键被消费掉了），
 * 不自己反射一遍属性名；并配一条反面用例证明它点得出幽灵键——否则"没有落空"可能只是因为全都没绑上。
 */
@DisplayName("compose 的 SPRING_RABBITMQ_* 必须都能绑进 RabbitProperties")
class V2ComposeRabbitPropertyBindingTest {

    /** compose 里的环境变量行：{@code SPRING_RABBITMQ_HOST: rabbitmq}（兼容 {@code - KEY: "v"} 写法）。 */
    private static final Pattern ENV_LINE = Pattern.compile(
            "^\\s*-?\\s*(SPRING_RABBITMQ_[A-Z0-9_]+)\\s*:\\s*\"?([^\"\\n#]*?)\"?\\s*(#.*)?$");

    @Test
    @DisplayName("现扫 compose 的每个 rabbit 键：一个都不许落空（落空即幽灵配置）")
    void everyComposeRabbitKeyBinds() throws IOException {
        Map<String, String> keys = composeRabbitProperties();
        assertThat(keys).as("读不到 compose 里的 rabbit 键，这条哨兵会在空集上空转").isNotEmpty();
        assertThat(unboundOf(keys))
                .as("这些行绑不到任何字段=假开关；compose 的全部读数=%s", keys.keySet())
                .isEmpty();
    }

    @Test
    @DisplayName("对照面与反面自证：真键绑得进，幽灵键必须被点名")
    void realKeysBindAndGhostKeyGetsNamed() {
        RabbitProperties real = strictly(Map.of(
                "spring.rabbitmq.listener.simple.prefetch", "16",
                "spring.rabbitmq.listener.simple.concurrency", "2",
                "spring.rabbitmq.listener.simple.acknowledge-mode", "manual"));
        assertThat(real.getListener().getSimple().getPrefetch()).as("prefetch 是真键").isEqualTo(16);
        assertThat(real.getListener().getSimple().getConcurrency()).as("concurrency 是真键").isEqualTo(2);
        assertThat(real.getListener().getSimple().getAcknowledgeMode().name()).isEqualTo("MANUAL");

        List<String> unbound = unboundOf(Map.of(
                "spring.rabbitmq.listener.simple.prefetch", "16",
                "spring.rabbitmq.listener.simple.retry.stateful.enabled", "true"));
        assertThat(unbound).as("点不出幽灵键，上面那条「没有落空」就没有判别力").hasSize(1);
        assertThat(unbound.get(0))
                .as("落空的必须是 retry.stateful 那一支，而不是别的键").contains("stateful");
    }

    /** 绑一遍并返回落空的键名（空集 = 每一条都真被消费）。 */
    private static List<String> unboundOf(Map<String, String> properties) {
        try {
            strictly(properties);
            return List.of();
        } catch (org.springframework.boot.context.properties.bind.BindException wrapped) {
            // Binder 会把落空异常包一层：只认这一种包装形态，其它绑定错误原样上抛
            // （否则"值绑不进类型"也会被当成"键不存在"，两件事就混成一谈）
            if (wrapped.getCause() instanceof UnboundConfigurationPropertiesException unbound) {
                return unbound.getUnboundProperties().stream()
                        .map(property -> property.getName().toString()).sorted().toList();
            }
            throw wrapped;
        }
    }

    private static RabbitProperties strictly(Map<String, String> properties) {
        RabbitProperties target = new RabbitProperties();
        new Binder(new MapConfigurationPropertySource(new LinkedHashMap<>(properties)))
                .bind(ConfigurationPropertyName.of("spring.rabbitmq"), Bindable.ofInstance(target),
                        new NoUnboundElementsBindHandler(BindHandler.DEFAULT));
        return target;
    }

    /** compose 全文里的 {@code SPRING_RABBITMQ_*} → relaxed 属性名（小写、下划线换成点）。 */
    private Map<String, String> composeRabbitProperties() throws IOException {
        Map<String, String> properties = new LinkedHashMap<>();
        for (String line : Files.readAllLines(repoFile("docker-v2/docker-compose.yml"),
                StandardCharsets.UTF_8)) {
            Matcher matcher = ENV_LINE.matcher(line);
            if (matcher.matches()) {
                properties.put(matcher.group(1).toLowerCase().replace('_', '.'), matcher.group(2));
            }
        }
        return properties;
    }

    /** 从模块目录往上找到仓库根（与 E2E 台架的 repoFile 同一口径，但这里不依赖容器）。 */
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
