package com.feige.v2.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import tools.jackson.databind.json.JsonMapper;
import com.feige.v2.web.security.WriteGate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.actuate.endpoint.HealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.actuate.endpoint.IndicatedHealthDescriptor;
import org.springframework.boot.health.contributor.Health;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * {@code /api/v2/health/ready} 的判定力（附录B Task 13 / Task 16 的开写判据）。
 *
 * <p>曾用真实 {@link HealthEndpoint} 自动装配（SB3 的 ApplicationContextRunner 配方）。
 * SB4 把"端点可用"的判定搬进了 {@code @ConditionalOnAvailableEndpoint}（exposure 属性 +
 * web 端点基础设施），裸 runner 里复刻这条装配链的自动配置闭包不再可控，因此改为
 * mock 端点 + 反射构造 {@link IndicatedHealthDescriptor}（spring-boot-health 以自动模块
 * 入包，对测试反射开放）；描述符↔状态的装配语义由集成测试与 staging 真探针覆盖。
 * mock 后本类仍证控制器的三段判定：UP/DOWN→200/503、分组缺失不降级、响应面不下发明细。
 */
class V2ReadinessControllerTest {

    private final JsonMapper mapper = new JsonMapper();

    @Test
    @DisplayName("依赖探针 UP 时 200，报 DOWN 时 503 —— 切换脚本据这两个码决定开不开写")
    void statusTracksTheReadinessGroup() {
        ResponseEntity<V2ReadinessController.ReadinessView> up =
                controller(healthReturning(descriptorOf(Health.up().build())), false).ready();
        assertThat(up.getStatusCode())
                .as("依赖全 UP 时切换脚本才允许开写")
                .isEqualTo(HttpStatus.OK);
        assertThat(up.getBody().status()).isEqualTo("UP");

        ResponseEntity<V2ReadinessController.ReadinessView> down =
                controller(healthReturning(descriptorOf(Health.down().build())), false).ready();
        assertThat(down.getStatusCode())
                .as("MySQL/Redis/Rabbit 挂了还回 200，切换脚本就会在坏库上开写")
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(down.getBody().status()).isEqualTo("DOWN");
    }

    @Test
    @DisplayName("readiness 分组不存在时不降级成\"总是 UP\"，按不可信判 503")
    void missingGroupIsNotGreen() {
        ResponseEntity<V2ReadinessController.ReadinessView> response =
                controller(healthReturning(null), false).ready();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().status()).isEqualTo("GROUP_MISSING");
    }

    @Test
    @DisplayName("免鉴权端点只下发两格：状态与是否停写，组件明细一律不外泄")
    void responseCarriesNoComponentDetails() throws Exception {
        String json = mapper.writeValueAsString(
                controller(healthReturning(descriptorOf(Health.down()
                        .withDetail("endpoint", "mysql:3306").build())), true).ready().getBody());
        assertThat(json)
                .as("指标/组件明细来自 show-details 管不到的自建路由")
                .doesNotContain("details").doesNotContain("mysql").doesNotContain("3306");
    }

    @Test
    @DisplayName("停写状态与闸门过滤器同源：同一个 WriteGate 实例说冻结就是冻结")
    void writeFrozenComesFromTheSameGate() {
        HealthEndpoint health = healthReturning(descriptorOf(Health.up().build()));
        WriteGate gate = WriteGate.fromStartupConfig(true);
        assertThat(new V2ReadinessController(health, gate, availableMigrations()).ready()
                .getBody().writeFrozen()).isTrue();
        WriteGate openGate = WriteGate.fromStartupConfig(false);
        assertThat(new V2ReadinessController(health, openGate, availableMigrations()).ready()
                .getBody().writeFrozen()).isFalse();
    }

    // ------------------------------------------------------------- 迁移判据（开写门禁第 4 步）

    @Test
    @DisplayName("迁移到位时 200，并下发脚本认得的 currentVersion / migrationsApplied")
    void migrationsReportsHead() {
        var response = controller(healthReturning(descriptorOf(Health.up().build())), false,
                () -> MigrationStatusSource.MigrationStatus.available("23", 23, false)).migrations();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().currentVersion()).isEqualTo("23");
        assertThat(response.getBody().migrationsApplied()).isEqualTo(23);
        assertThat(response.getBody().failed()).isFalse();
    }

    @Test
    @DisplayName("存在失败迁移记录 = 503，禁止跳版本继续")
    void migrationsRefuseWhenFailed() {
        var response = controller(healthReturning(descriptorOf(Health.up().build())), false,
                () -> MigrationStatusSource.MigrationStatus.available("22", 22, true)).migrations();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().failed()).isTrue();
    }

    @Test
    @DisplayName("拿不到可信迁移事实时不得回 200：NO_FLYWAY_BEAN 与\"版本为空\"必须能区分")
    void migrationsFailClosedWhenSourceUnusable() {
        var response = controller(healthReturning(descriptorOf(Health.up().build())), false,
                () -> MigrationStatusSource.MigrationStatus.unavailable("NO_FLYWAY_BEAN")).migrations();
        assertThat(response.getStatusCode())
                .as("空上下文若回 200 + null 版本，脚本会停在\"不是合法 JSON\"或误判成版本不一致")
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().currentVersion()).isNull();
        assertThat(response.getBody().reason()).isEqualTo("NO_FLYWAY_BEAN");
    }

    @Test
    @DisplayName("迁移判据也不下发库地址/连接串，只下发三个业务字段加原因")
    void migrationsResponseCarriesNoConnectionDetails() throws Exception {
        String json = mapper.writeValueAsString(controller(healthReturning(descriptorOf(Health.up().build())),
                false, availableMigrations()).migrations().getBody());
        assertThat(json).doesNotContain("mysql").doesNotContain("3306").doesNotContain("jdbc");
    }

    // ------------------------------------------------------------------ 夹具

    private MigrationStatusSource availableMigrations() {
        return () -> MigrationStatusSource.MigrationStatus.available("23", 23, false);
    }

    private V2ReadinessController controller(HealthEndpoint health, boolean frozen) {
        return new V2ReadinessController(health, WriteGate.fromStartupConfig(frozen), availableMigrations());
    }

    private V2ReadinessController controller(HealthEndpoint health, boolean frozen,
                                             MigrationStatusSource migrations) {
        return new V2ReadinessController(health, WriteGate.fromStartupConfig(frozen), migrations);
    }

    private HealthEndpoint healthReturning(HealthDescriptor descriptor) {
        HealthEndpoint health = mock(HealthEndpoint.class);
        when(health.healthForPath("readiness")).thenReturn(descriptor);
        return health;
    }

    /**
     * {@link IndicatedHealthDescriptor} 的构造器是包私有且类是密封的（mock/匿名子类都不可行）；
     * spring-boot-health 以自动模块入包（open packages），测试内反射构造是唯一不动生产代码的路。
     */
    private static HealthDescriptor descriptorOf(Health health) {
        try {
            var ctor = IndicatedHealthDescriptor.class.getDeclaredConstructor(Health.class);
            ctor.setAccessible(true);
            return ctor.newInstance(health);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("构造健康描述符失败", ex);
        }
    }
}
