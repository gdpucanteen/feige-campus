package com.feige.v2.web.config;

import java.util.List;

import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.MigrationStatusSource;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.feige.v2.web.security.V2GatewayGateFilter;
import com.feige.v2.web.security.WriteGate;
import com.fasterxml.jackson.databind.Module;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.flyway.FlywayEndpoint;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * V2 交付层的过滤器编排。
 *
 * <p>顺序是硬性的：traceId 最先（否则后面的拒绝响应带不走可查标识）→ 发布闸门 → 认证。
 * 把版本/停写放在认证之前，是为了让旧客户端在验签开销之外不承担认证成本，
 * 也让"停写窗口"对未登录流量同样生效。
 *
 * <p>Spring Security 在这里只保留"无会话、无 CSRF 表单、全部 permitAll"的骨架，
 * 授权判定全部下沉到 application service（它们才拿得到租户与角色事实）。
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableConfigurationProperties(V2GatewayProperties.class)
public class V2WebConfiguration {

    /**
     * 交付层的 JSON 值类型映射（{@link PublicId} ↔ UUID 字符串）。Boot 会把容器内全部
     * {@code Module} Bean 装进自动配置的 ObjectMapper，Controller、过滤器与测试台架共用同一份。
     */
    @Bean
    Module v2ValueJsonModule() {
        return new V2ValueJsonModule();
    }

    @Bean
    FilterRegistrationBean<TraceIdFilter> traceIdFilter() {
        FilterRegistrationBean<TraceIdFilter> registration = new FilterRegistrationBean<>(new TraceIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setUrlPatterns(List.of("/api/v2/*"));
        return registration;
    }

    /**
     * 停写判据单点导出：闸门过滤器与 {@code /api/v2/health/ready} 必须读同一个来源，
     * 否则会出现"健康检查说没停写、请求却被 503"或反之——切换窗口里这两者就是开写/关写口的依据。
     */
    @Bean
    WriteGate writeGate(V2GatewayProperties gateway) {
        return WriteGate.fileBacked(gateway.writeFrozen(), gateway.writeGateFile());
    }

    /**
     * 迁移事实的读法收敛成一个端口，控制器才能在无进程的情况下被证明会 fail-closed。
     *
     * <p>用 {@link ObjectProvider} 而不是直接注入：{@code FlywayEndpointAutoConfiguration} 带
     * {@code @ConditionalOnAvailableEndpoint}，只改一行配置把 flyway 端点收起来就会让这个 bean
     * 无从注入 —— 直接依赖它等于"关掉一个 actuator 端点，整个后端起不来"。缺席改为在判据侧
     * 上报 {@code NO_FLYWAY_ENDPOINT} 并返回 503，切换脚本照样不开写。
     */
    @Bean
    MigrationStatusSource migrationStatusSource(ObjectProvider<FlywayEndpoint> flyway) {
        return new FlywayEndpointMigrationStatusSource(flyway.getIfAvailable());
    }

    @Bean
    SecurityFilterChain v2FilterChain(HttpSecurity http,
                                      V2GatewayProperties gateway,
                                      WriteGate writeGate,
                                      TenantApplicationService tenants,
                                      ObjectMapper mapper) throws Exception {
        V2GatewayGateFilter gate = new V2GatewayGateFilter(mapper, gateway.minimumClientVersion(),
                writeGate, gateway.gateExemptPaths());
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, mapper, gateway.publicPaths());
        return http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .anonymous(anonymous -> anonymous.disable())
                .logout(logout -> logout.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(registry -> registry
                        // 细粒度授权在 application service 内完成：那里才有租户与认证状态。
                        .anyRequest().permitAll())
                .addFilterBefore(gate, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(authentication, UsernamePasswordAuthenticationFilter.class)
                .build();
    }
}
