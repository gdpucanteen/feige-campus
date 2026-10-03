package com.feige.v2.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.feige.v2.web.security.V2GatewayGateFilter;
import com.feige.v2.web.security.WriteGate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.actuate.endpoint.HealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.actuate.endpoint.IndicatedHealthDescriptor;
import org.springframework.boot.health.contributor.Health;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

/**
 * 两条切换判据到底"能不能被敲到"（附录B Task 13 / Task 16 开写门禁；台账 B-1 的收尾）。
 *
 * <p>把 {@code /api/v2/health/ready} 实现出来，和"发布脚本敲得动它"是两件事。这条链上有三处
 * 各自都可能是对的而合起来不可用：控制器的路径前缀、闸门的豁免名单、认证过滤器的公开集。
 * 任何一处漏了 {@code /api/v2/health/}，表现都是发布机拿到 401 / 426 / WRITE_FROZEN。
 * 本类用生产代码里那份默认名单，把三者拼成一条真请求打一遍。
 *
 * <p>{@link HealthEndpoint} 用 mock（SB4 的 {@code HealthDescriptor} 是密封抽象类，反射之外
 * 无法构造；本类只证"过滤器链与映射"，健康装配语义在集成面与 staging 真探针覆盖）。
 */
class V2HealthProbeReachabilityTest {

    private final JsonMapper mapper = new JsonMapper();

    /** 全走紧凑构造器补齐的生产默认名单：测试不另抄一份路径，抄了就会和线上分叉。 */
    private final V2GatewayProperties gateway = new V2GatewayProperties(null, false, null, null, null);

    @Test
    @DisplayName("停写窗口里两条判据仍可匿名读到：判据不能被自己拦住的闸门关掉")
    void probesStayReadableDuringWriteFreeze() throws Exception {
        // 不带 X-Client-Version，也不带 Authorization：发布脚本发的就是这样的匿名 GET。
        // k8s 的三个探针走 /actuator/**（见 k8s-v2/base/backend-deployment.yaml），所以这里保护的是
        // 切换窗口判据本身能不能被读到，不是副本 Ready —— 上一版注释把两者混了，已更正。
        mockMvc(true).perform(get("/api/v2/health/ready"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.writeFrozen").value(true));

        mockMvc(true).perform(get("/api/v2/health/migrations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentVersion").value("23"))
                .andExpect(jsonPath("$.migrationsApplied").value(23));
    }

    @Test
    @DisplayName("判据响应里没有 WRITE_FROZEN/CLIENT_UPGRADE_REQUIRED：否则脚本无法区分两种 503")
    void probesAreNotAnsweredByTheGates() throws Exception {
        String ready = mockMvc(true).perform(get("/api/v2/health/ready"))
                .andReturn().getResponse().getContentAsString();
        String migrations = mockMvc(true).perform(get("/api/v2/health/migrations"))
                .andReturn().getResponse().getContentAsString();

        assertThat(ready + migrations)
                .as("闸门自己的 503 也带 WRITE_FROZEN：切换脚本按错误码判定，不能混进来")
                .doesNotContain("WRITE_FROZEN").doesNotContain("CLIENT_UPGRADE_REQUIRED");
    }

    @Test
    @DisplayName("对照组：同一条链上未公开的路径确实 401，旧客户端确实 426，写请求确实被停写拦住")
    void controlsProveTheChainIsInstalled() throws Exception {
        // 没有这几条，上面的"没被拒"可能只是在测一条空链 —— addFilters 漏了也照样全绿。
        // 401 这条必须带上合法版本头：否则它先被版本闸门按 426 挡下，测的是上一层。
        mockMvc(true).perform(get("/api/v2/orders/0196f2a1111170008000000000000000")
                        .header(V2GatewayGateFilter.CLIENT_VERSION_HEADER, "2.0.0"))
                .andExpect(status().isUnauthorized());
        mockMvc(true).perform(get("/api/v2/content/feed").header(V2GatewayGateFilter.CLIENT_VERSION_HEADER, "1.9.9"))
                .andExpect(status().is(426));
        String frozenWrite = mockMvc(true).perform(post("/api/v2/orders")
                        .header(V2GatewayGateFilter.CLIENT_VERSION_HEADER, "2.0.0"))
                .andExpect(status().isServiceUnavailable())
                .andReturn().getResponse().getContentAsString();
        assertThat(frozenWrite)
                .as("对照组必须真的出自闸门：判据那两条用例正是靠「没有这个错误码」来证明放行")
                .contains("WRITE_FROZEN");
    }

    @Test
    @DisplayName("前缀对但路径写错时是 404：证明 200 来自真映射而不是兜底")
    void typoInProbePathIsVisible() throws Exception {
        mockMvc(false).perform(get("/api/v2/health/readnes"))
                .andExpect(status().isNotFound());
        mockMvc(false).perform(get("/api/v2/health/ready"))
                .andExpect(status().isOk());
    }

    // ------------------------------------------------------------------ 夹具

    private MockMvc mockMvc(boolean frozen) {
        HealthEndpoint health = mock(HealthEndpoint.class);
        when(health.healthForPath("readiness")).thenReturn(upDescriptor());
        MigrationStatusSource migrations = () -> MigrationStatusSource.MigrationStatus.available("23", 23, false);
        WriteGate writeGate = WriteGate.fromStartupConfig(frozen);
        V2ReadinessController controller = new V2ReadinessController(health, writeGate, migrations);

        return MockMvcBuilders.standaloneSetup(controller)
                .addFilters(
                        new V2GatewayGateFilter(mapper, gateway.minimumClientVersion(), writeGate,
                                gateway.gateExemptPaths()),
                        // tenants 传 null：公开路径不会走验签，一旦哪天 /api/v2/health/ 掉出公开集，
                        // 这里表现为 NPE 而不是悄悄放行，同样会红。
                        new V2AuthenticationFilter(null, mapper, gateway.publicPaths()))
                .build();
    }

    /** {@link IndicatedHealthDescriptor} 构造器包私有 + 类密封：反射是测试侧唯一构造路径。 */
    private static HealthDescriptor upDescriptor() {
        try {
            var ctor = IndicatedHealthDescriptor.class.getDeclaredConstructor(Health.class);
            ctor.setAccessible(true);
            return ctor.newInstance(Health.up().build());
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("构造健康描述符失败", ex);
        }
    }
}
