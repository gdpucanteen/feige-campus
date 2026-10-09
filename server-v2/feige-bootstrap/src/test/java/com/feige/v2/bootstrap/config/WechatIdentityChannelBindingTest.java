package com.feige.v2.bootstrap.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * 微信登陆渠道（{@code feige.v2.identity.wechat.*}）的配置面实据。
 *
 * <p>缺陷形状：装配根 {@code V2IdentityConfiguration} 一直按 {@code @Value} 读这三个键，
 * 但 {@code application.yml} 里从来没有这一段——于是部署侧无论怎么填 appid/secret，
 * {@code wechatSession} 都恒定 503 CAPABILITY_NOT_CONFIGURED，而小程序端把这个 503
 * 静默吞掉（回落到账密表单），没有任何一层的退出码会红。与
 * {@code V2ReleasePropertiesBindingTest} 同一类"清单配好、应用少一行绑定"。
 *
 * <p>因此这里同时钉三个方向，缺一即红：
 * <ol>
 *   <li>装配根实际读取的键名（反射现读 {@code @Value}，不抄字符串）；</li>
 *   <li>真实 {@code application.yml} 为每个键提供了绑定；</li>
 *   <li>yml 里的占位符吃的是 compose/k8s 注入的那个环境变量名。</li>
 * </ol>
 */
class WechatIdentityChannelBindingTest {

    private static final String CHANNEL_PREFIX = "feige.v2.identity.wechat.";

    @Test
    @DisplayName("装配根读的每个 wechat 键，都能在 application.yml 里被同名环境变量绑上")
    void everyChannelKeyTheRootReadsBindsFromItsEnvironmentVariable() {
        Set<String> keys = channelKeysReadByConfigurationRoot();
        // 分母守卫：键名被改名会让下面的循环"少测一个"却依然全绿，所以先把应存在的三个键钉住
        assertThat(keys).contains(CHANNEL_PREFIX + "app-id", CHANNEL_PREFIX + "app-secret",
                CHANNEL_PREFIX + "default-school-id");

        Map<String, Object> systemEnvironment = new LinkedHashMap<>();
        for (String key : keys) {
            systemEnvironment.put(toEnvironmentVariableName(key), "sentinel-" + key);
        }

        StandardEnvironment environment = environmentWithRealYaml(systemEnvironment);
        for (String key : keys) {
            assertThat(environment.getProperty(key))
                    .as("%s 未被 application.yml 绑定成 ${%s:} 时，微信登陆渠道永远拿到空值",
                            key, toEnvironmentVariableName(key))
                    .isEqualTo("sentinel-" + key);
        }
    }

    @Test
    @DisplayName("部署侧不注入这些变量时：yml 解成空串，渠道保持 fail-closed（不是 null、不炸启动）")
    void absenceOfVariablesLeavesTheChannelBlankNotCrashed() {
        StandardEnvironment environment = environmentWithRealYaml(Map.of());

        String appId = environment.getProperty(CHANNEL_PREFIX + "app-id");
        String appSecret = environment.getProperty(CHANNEL_PREFIX + "app-secret");
        // 空串而不是 null：WxOfficialWechatGateway 把 null/空白一并视为未配置，
        // 但若 yml 写成无默认值的占位符，这里会变成 null，装配期 @Value 解析直接炸启动
        assertThat(appId).isEmpty();
        assertThat(appSecret).isEmpty();
        assertThat(new com.feige.v2.infrastructure.identity.WxOfficialWechatGateway(
                request -> {
                    throw new IllegalStateException("fail-closed 时不该发出任何请求: " + request.url());
                }, appId, appSecret).configured()).isFalse();
    }

    @Test
    @DisplayName("默认学校可用环境变量抬走，未设置时仍落在 1（无感建号不能没有归属学校）")
    void defaultSchoolIdIsOverridableWithAFloorOfOne() {
        String key = CHANNEL_PREFIX + "default-school-id";
        assertThat(environmentWithRealYaml(Map.of()).getProperty(key, Long.class, 0L)).isEqualTo(1L);
        assertThat(environmentWithRealYaml(Map.of(toEnvironmentVariableName(key), "7"))
                .getProperty(key, Long.class, 0L)).isEqualTo(7L);
    }

    @Test
    @DisplayName("部署面描述符真的把这组变量传进后端：yml 的占位符不是空头支票")
    void deploymentDescriptorsPassTheChannelVariablesToTheBackend() {
        // 本轮缺陷真正的位置在部署侧，不在 yml：装配根一直按 @Value 读这三个键，但
        // docker-compose 与 k8s 从来没把 FEIGE_V2_IDENTITY_WECHAT_* 注进容器，于是值恒空、
        // 渠道恒 503，而小程序端把这个 503 静默吞掉——没有任何一层的退出码会红。
        // （另注：Spring 的 SystemEnvironmentPropertySource 本身会把变量名映射成属性名，
        // 所以"删掉 yml 那一行"并不会让绑定失效——真正缺的一直是"传进来"。）
        String compose = repositoryFile("docker-v2/docker-compose.yml");
        String envTemplate = repositoryFile("docker-v2/.env.example");
        String configMap = repositoryFile("k8s-v2/base/backend-configmap.yaml");
        String secretTemplate = repositoryFile("k8s-v2/base/backend-secret.example.yaml");

        for (String variable : List.of("FEIGE_V2_IDENTITY_WECHAT_APP_ID",
                "FEIGE_V2_IDENTITY_WECHAT_APP_SECRET", "FEIGE_V2_IDENTITY_WECHAT_DEFAULT_SCHOOL_ID")) {
            assertThat(compose).as("compose 后端不注入 %s，staging 的微信登陆永远是 503", variable)
                    .contains(variable + ":");
            assertThat(envTemplate).as("%s 未写进 env 模板，操作员无从填起", variable)
                    .contains(variable + "=");
        }
        // appid 与默认学校非敏感，走 ConfigMap；只有 AppSecret 进 Secret
        assertThat(configMap).contains("FEIGE_V2_IDENTITY_WECHAT_APP_ID:");
        assertThat(configMap).contains("FEIGE_V2_IDENTITY_WECHAT_DEFAULT_SCHOOL_ID:");
        assertThat(secretTemplate).contains("FEIGE_V2_IDENTITY_WECHAT_APP_SECRET:");
    }

    /** 现读装配根每个方法参数上的 {@code @Value}，收集微信渠道相关的占位符键名。 */
    private static Set<String> channelKeysReadByConfigurationRoot() {
        Set<String> keys = new LinkedHashSet<>();
        for (Method method : V2IdentityConfiguration.class.getDeclaredMethods()) {
            for (Parameter parameter : method.getParameters()) {
                Value value = parameter.getAnnotation(Value.class);
                if (value == null) {
                    continue;
                }
                String expression = value.value();
                if (!expression.startsWith("${" + CHANNEL_PREFIX)) {
                    continue;
                }
                int boundary = expression.indexOf(':');
                assertThat(boundary)
                        .as("%s 必须有默认值，否则未配置的环境会让整个装配根起不来", expression)
                        .isGreaterThan(2);
                keys.add(expression.substring(2, boundary));
            }
        }
        return keys;
    }

    /** {@code feige.v2.identity.wechat.app-id} → {@code FEIGE_V2_IDENTITY_WECHAT_APP_ID}。 */
    private static String toEnvironmentVariableName(String key) {
        return key.replace('.', '_').replace('-', '_').toUpperCase(java.util.Locale.ROOT);
    }

    private static StandardEnvironment environmentWithRealYaml(Map<String, Object> systemEnvironment) {
        return environmentFrom(new org.springframework.core.io.FileSystemResource(productionYaml()),
                systemEnvironment);
    }

    /** 真实描述符（或其变异副本）+ 一份可控的"部署侧环境变量"，其余来源全部摘掉。 */
    private static StandardEnvironment environmentFrom(org.springframework.core.io.Resource yaml,
                                                       Map<String, Object> systemEnvironment) {
        StandardEnvironment environment = new StandardEnvironment();
        // 摘掉真实机器的 env / 系统属性：断言的是"仓库里那份描述符能不能绑上"，
        // 不能让跑测试的人机器上恰好有个同名变量替它通过。
        environment.getPropertySources().remove("systemProperties");
        environment.getPropertySources().remove("systemEnvironment");
        assertThat(environment.getPropertySources().iterator()).isExhausted();
        final List<PropertySource<?>> loaded;
        try {
            loaded = new YamlPropertySourceLoader().load("application.yml", yaml);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        for (PropertySource<?> source : loaded) {
            environment.getPropertySources().addLast(source);
        }
        environment.getPropertySources().addLast(new SystemEnvironmentPropertySource(
                "test-system-env", new java.util.HashMap<>(systemEnvironment)));
        return environment;
    }

    /** 从模块目录与仓库根两种工作目录分别回溯，找那份真正的生产描述符（不是测试抄本）。 */
    private static Path productionYaml() {
        Path cursor = Path.of("").toAbsolutePath();
        while (cursor != null) {
            for (String candidate : List.of("feige-bootstrap/src/main/resources/application.yml",
                    "server-v2/feige-bootstrap/src/main/resources/application.yml")) {
                Path path = cursor.resolve(candidate);
                if (Files.isRegularFile(path)) {
                    return path;
                }
            }
            cursor = cursor.getParent();
        }
        throw new IllegalStateException("未找到 feige-bootstrap 的 application.yml，绑定测试失去意义");
    }

    /** 从模块目录与仓库根两种工作目录分别回溯，读仓库里那份真实部署描述符（不是测试抄本）。 */
    private static String repositoryFile(String relativePath) {
        Path cursor = Path.of("").toAbsolutePath();
        while (cursor != null) {
            Path path = cursor.resolve(relativePath);
            if (Files.isRegularFile(path)) {
                try {
                    return Files.readString(path, java.nio.charset.StandardCharsets.UTF_8);
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }
            cursor = cursor.getParent();
        }
        throw new IllegalStateException("未找到 " + relativePath + "，配置面测试失去意义");
    }
}
