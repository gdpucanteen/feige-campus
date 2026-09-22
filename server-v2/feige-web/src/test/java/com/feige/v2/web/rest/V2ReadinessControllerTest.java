package com.feige.v2.web.rest;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.v2.web.security.WriteGate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.autoconfigure.health.HealthContributorAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.health.HealthEndpointAutoConfiguration;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthComponent;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * {@code /api/v2/health/ready} 的判定力（附录B Task 13 / Task 16 的开写判据）。
 *
 * <p>用真实的 {@link HealthEndpoint} 装配，而不是把它 mock 掉：这条路由的全部价值就在于
 * "依赖挂了我要跟着变 503"。mock 掉它就只能证明自己会转达 mock 的话 ——
 * 而清单门禁原先正是这种形状（只断言"k8s 引用了这个路径"，从不问谁在服务它）。
 */
class V2ReadinessControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("依赖探针 UP 时 200，报 DOWN 时 503 —— 切换脚本据这两个码决定开不开写")
    void statusTracksTheReadinessGroup() {
        runner(AcceptingIndicator.class).run(context -> {
            ResponseEntity<V2ReadinessController.ReadinessView> up = controller(context, false).ready();
            assertThat(up.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(up.getBody().status()).isEqualTo("UP");
        });

        runner(RejectingIndicator.class).run(context -> {
            ResponseEntity<V2ReadinessController.ReadinessView> down = controller(context, false).ready();
            assertThat(down.getStatusCode())
                    .as("MySQL/Redis/Rabbit 挂了还回 200，切换脚本就会在坏库上开写")
                    .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(down.getBody().status()).isEqualTo("DOWN");
        });
    }

    @Test
    @DisplayName("readiness 分组不存在时不降级成\"总是 UP\"，按不可信判 503")
    void missingGroupIsNotGreen() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        HealthContributorAutoConfiguration.class, HealthEndpointAutoConfiguration.class))
                .withUserConfiguration(AcceptingIndicator.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ResponseEntity<V2ReadinessController.ReadinessView> response = controller(context, false).ready();
                    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(response.getBody().status()).isEqualTo("GROUP_MISSING");
                });
    }

    @Test
    @DisplayName("免鉴权端点只下发两格：状态与是否停写，组件明细一律不外泄")
    void responseCarriesNoComponentDetails() throws Exception {
        runner(RejectingIndicator.class).run(context -> {
            V2ReadinessController controller = controller(context, true);
            ResponseEntity<V2ReadinessController.ReadinessView> response = controller.ready();
            String json = mapper.writeValueAsString(response.getBody());
            assertThat(json)
                    .as("指标/组件明细来自 show-details 管不到的自建路由")
                    .doesNotContain("details").doesNotContain("mysql").doesNotContain("3306");
            assertThat(response.getBody().writeFrozen()).isTrue();
            assertThat(response.getBody().status()).isEqualTo("DOWN");
        });
    }

    @Test
    @DisplayName("停写状态与闸门过滤器同源：同一个 WriteGate 实例说冻结就是冻结")
    void writeFrozenComesFromTheSameGate() {
        runner(AcceptingIndicator.class).run(context -> {
            HealthComponent probe = context.getBean(HealthEndpoint.class).healthForPath("readiness");
            assertThat(probe).as("前置：分组必须存在，否则下面的断言在测另一条分支").isNotNull();
            assertThat(controller(context, true).ready().getBody().writeFrozen()).isTrue();
            assertThat(controller(context, false).ready().getBody().writeFrozen()).isFalse();
        });
    }

    private V2ReadinessController controller(ApplicationContext context, boolean frozen) {
        return new V2ReadinessController(context.getBean(HealthEndpoint.class), WriteGate.fromStartupConfig(frozen),
                () -> MigrationStatusSource.MigrationStatus.available("23", 23, false));
    }

    private V2ReadinessController controller(ApplicationContext context, boolean frozen,
                                             MigrationStatusSource migrations) {
        return new V2ReadinessController(context.getBean(HealthEndpoint.class),
                WriteGate.fromStartupConfig(frozen), migrations);
    }

    // ------------------------------------------------------------- 迁移判据（开写门禁第 4 步）

    @Test
    @DisplayName("迁移到位时 200，并下发脚本认得的 currentVersion / migrationsApplied")
    void migrationsReportsHead() {
        runner(AcceptingIndicator.class).run(context -> {
            var response = controller(context, false,
                    () -> MigrationStatusSource.MigrationStatus.available("23", 23, false)).migrations();
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody().currentVersion()).isEqualTo("23");
            assertThat(response.getBody().migrationsApplied()).isEqualTo(23);
            assertThat(response.getBody().failed()).isFalse();
        });
    }

    @Test
    @DisplayName("存在失败迁移记录 = 503，禁止跳版本继续")
    void migrationsRefuseWhenFailed() {
        runner(AcceptingIndicator.class).run(context -> {
            var response = controller(context, false,
                    () -> MigrationStatusSource.MigrationStatus.available("22", 22, true)).migrations();
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(response.getBody().failed()).isTrue();
        });
    }

    @Test
    @DisplayName("拿不到可信迁移事实时不得回 200：NO_FLYWAY_BEAN 与\"版本为空\"必须能区分")
    void migrationsFailClosedWhenSourceUnusable() {
        runner(AcceptingIndicator.class).run(context -> {
            var response = controller(context, false,
                    () -> MigrationStatusSource.MigrationStatus.unavailable("NO_FLYWAY_BEAN")).migrations();
            assertThat(response.getStatusCode())
                    .as("空上下文若回 200 + null 版本，脚本会停在\"不是合法 JSON\"或误判成版本不一致")
                    .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(response.getBody().currentVersion()).isNull();
            assertThat(response.getBody().reason()).isEqualTo("NO_FLYWAY_BEAN");
        });
    }

    @Test
    @DisplayName("迁移判据也不下发库地址/连接串，只下发三个业务字段加原因")
    void migrationsResponseCarriesNoConnectionDetails() throws Exception {
        runner(RejectingIndicator.class).run(context -> {
            String json = mapper.writeValueAsString(controller(context, false,
                    () -> MigrationStatusSource.MigrationStatus.available("23", 23, false))
                    .migrations().getBody());
            assertThat(json).doesNotContain("mysql").doesNotContain("3306").doesNotContain("jdbc");
        });
    }

    private ApplicationContextRunner runner(Class<?> indicator) {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        HealthContributorAutoConfiguration.class, HealthEndpointAutoConfiguration.class))
                .withPropertyValues(
                        "management.endpoint.health.probes.enabled=true",
                        "management.endpoint.health.group.readiness.include=db")
                .withUserConfiguration(indicator);
    }

    @Configuration(proxyBeanMethods = false)
    static class AcceptingIndicator {
        @Bean
        HealthIndicator db() {
            return () -> Health.up().build();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class RejectingIndicator {
        @Bean
        HealthIndicator db() {
            // 带 details：用来证明这些明细不会从响应里漏出去。
            return () -> Health.down().withDetail("endpoint", "mysql:3306").build();
        }
    }
}
