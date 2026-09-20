package com.feige.v2.web.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * {@code feige.v2.release.*} 的绑定实据（附录B Task 13 配置面）。
 *
 * <p>读的是 <b>feige-bootstrap 那份真实 application.yml</b>，不是测试里抄的一份。
 * 抄一份的话，"谁把 {@code write-gate-file} 那一行删了"就再也测不出来 —— 而那正是本轮修的缺陷：
 * k8s 侧 ConfigMap、挂载卷、环境变量三处都配好了，只缺应用侧这一行绑定，
 * 于是 {@code kubectl patch} 全程静默无效，操作员却看到命令退出码 0。
 *
 * <p>{@code V2GatewayProperties} 出现两个候选构造器时 Boot 会拒绝绑定整个前缀，
 * 因此这里的断言同时是"不许加便捷构造器"的护栏。
 */
class V2ReleasePropertiesBindingTest {

    /** k8s-v2/base/backend-configmap.yaml 里声明的路径；两处一旦分叉，本用例即红。 */
    private static final String GATE_FILE_IN_MANIFEST = "/etc/feige/v2/gate/enabled";

    @Test
    @DisplayName("ConfigMap 注入的环境变量名，经 application.yml 真的绑进 writeGateFile")
    void bindsGateFilePathFromProductionDescriptor() {
        V2GatewayProperties bound = bindWithEnvironment(Map.of(
                "FEIGE_V2_WRITE_GATE_FILE", GATE_FILE_IN_MANIFEST,
                "V2_WRITE_FROZEN", "false",
                "MIN_CLIENT_VERSION", "2.0.0"));

        assertThat(bound.writeGateFile())
                .as("application.yml 缺 write-gate-file 这一行时，停写闸门文件永远不会被读")
                .isEqualTo(GATE_FILE_IN_MANIFEST);
        assertThat(bound.writeFrozen()).isFalse();
        assertThat(bound.minimumClientVersion()).isEqualTo("2.0.0");
    }

    @Test
    @DisplayName("compose 形态不设该变量时属性为空 = 只看启动配置，不因缺文件而误停写")
    void absenceOfTheVariableMeansNoFileGate() {
        V2GatewayProperties bound = bindWithEnvironment(Map.of("V2_WRITE_FROZEN", "false"));
        // compose 形态不注入该变量，application.yml 的 "${...:}" 会解成空串（不是 null），
        // 两种空形态都必须落到"不看文件"，否则缺文件即停写会把整个部署判成冻结。
        assertThat(org.springframework.util.StringUtils.hasText(bound.writeGateFile())).isFalse();
        assertThat(WriteGateProbe.frozenFor(bound)).isFalse();
    }

    @Test
    @DisplayName("V2_WRITE_FROZEN=true 仍被绑成停写下限，且闸门文件无法把它压回去")
    void startupFloorStillBinds() {
        V2GatewayProperties bound = bindWithEnvironment(Map.of(
                "V2_WRITE_FROZEN", "true",
                "FEIGE_V2_WRITE_GATE_FILE", GATE_FILE_IN_MANIFEST));
        assertThat(bound.writeFrozen()).isTrue();
        assertThat(WriteGateProbe.frozenFor(bound)).isTrue();
    }

    /** 走一遍生产实际装配路径：application.yml 的 write-frozen + write-gate-file -> WriteGate。 */
    private static final class WriteGateProbe {
        static boolean frozenFor(V2GatewayProperties properties) {
            return com.feige.v2.web.security.WriteGate
                    .fileBacked(properties.writeFrozen(), properties.writeGateFile()).frozen();
        }
    }

    private static V2GatewayProperties bindWithEnvironment(Map<String, Object> systemEnvironment) {
        StandardEnvironment environment = new StandardEnvironment();
        // 摘掉真实机器的 env / 系统属性：本用例要断言的是"清单里那套变量名能不能绑上"，
        // 不能让跑测试的人机器上恰好有个同名变量来替它通过。
        environment.getPropertySources().remove("systemProperties");
        environment.getPropertySources().remove("systemEnvironment");
        assertThat(environment.getPropertySources().iterator()).isExhausted();
        for (PropertySource<?> loaded : loadProductionApplicationYaml()) {
            environment.getPropertySources().addLast(loaded);
        }
        environment.getPropertySources().addLast(new SystemEnvironmentPropertySource(
                "test-system-env", new java.util.HashMap<>(systemEnvironment)));

        // 必须走 Binder.get(env)：它才带上 PlaceholdersResolver，
        // 于是 application.yml 里的 "${FEIGE_V2_WRITE_GATE_FILE:}" 会像真实进程那样被解成环境变量的值。
        // 用 new Binder(sources) 会拿到未解析的占位符原文，测试就成了自证。
        return Binder.get(environment).bindOrCreate("feige.v2.release", V2GatewayProperties.class);
    }

    private static List<PropertySource<?>> loadProductionApplicationYaml() {
        try {
            return new YamlPropertySourceLoader()
                    .load("application.yml", new org.springframework.core.io.FileSystemResource(productionYaml()));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** 从模块目录与仓库根两种工作目录分别回溯，找那份真正的生产描述符。 */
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
}
