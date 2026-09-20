package com.feige.v2.web.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.feige.v2.web.rest.MigrationStatusSource;
import com.feige.v2.web.security.WriteGate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.actuate.flyway.FlywayEndpoint;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/**
 * 迁移判据的装配形状（台账 B-1 的另一半）。
 *
 * <p>判据本身 fail-closed 还不够：如果它要求容器里必须先有 {@code FlywayEndpoint} bean，
 * 那么"把 flyway 端点从 exposure 里去掉"这一行配置改动就会让整个后端起不来 —— 而
 * {@code FlywayEndpointAutoConfiguration} 上的条件恰恰使这种缺席是合法的。
 *
 * <p>这里直接向真 bean 工厂要 {@link ObjectProvider}（Spring 注入时拿到的就是它），
 * 所以"缺席时 getIfAvailable() 返回 null"不是测试自造的假设。
 */
class V2WebConfigurationWiringTest {

    @Test
    @DisplayName("flyway 端点缺席时装配仍然成立，并给出可判定的 fail-closed 迁移源")
    void beanSurvivesMissingFlywayEndpoint() {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();

        MigrationStatusSource source = new V2WebConfiguration()
                .migrationStatusSource(beans.getBeanProvider(FlywayEndpoint.class));
        MigrationStatusSource.MigrationStatus status = source.snapshot();

        assertThat(status.available())
                .as("容器里没有 flyway 端点 ≠ 迁移已到 head")
                .isFalse();
        assertThat(status.reason()).isEqualTo("NO_FLYWAY_ENDPOINT");
    }

    @Test
    @DisplayName("端点在但端点里没有 Flyway bean：换一个原因码，两条故障不长得一样")
    void endpointPresentWithoutFlywayBeanIsADifferentFailure() {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.refresh();
            beans.registerSingleton("flywayEndpoint", new FlywayEndpoint(context));

            MigrationStatusSource.MigrationStatus status =
                    new V2WebConfiguration().migrationStatusSource(beans.getBeanProvider(FlywayEndpoint.class))
                            .snapshot();

            assertThat(status.available()).isFalse();
            assertThat(status.reason()).isEqualTo("NO_FLYWAY_BEAN");
        }
    }

    @Test
    @DisplayName("闸门 bean 把配置里的闸门文件路径带进去：漏这一步时 kubectl patch 全程静默")
    void writeGateBeanCarriesTheGateFile(@TempDir Path workspace) throws IOException {
        Path gate = workspace.resolve("enabled");
        Files.writeString(gate, "false");

        WriteGate wired = new V2WebConfiguration()
                .writeGate(new V2GatewayProperties(null, false, null, null, gate.toString()));
        assertThat(wired.frozen())
                .as("装配若把 writeGateFile 丢了，闸门就退回只看启动参数：patch ConfigMap 不再生效")
                .isTrue();

        Files.writeString(gate, "true");
        assertThat(wired.frozen())
                .as("同一个实例必须每次重读：热开写不重启 Pod")
                .isFalse();
    }
}
