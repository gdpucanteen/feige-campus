package com.feige.v2.web.config;

import java.util.List;

import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.observability.V2MetricsFilter;
import com.feige.v2.web.rest.MigrationStatusSource;
import com.feige.v2.web.security.AdminIpWhitelistFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.feige.v2.web.security.V2GatewayGateFilter;
import com.feige.v2.web.security.WriteGate;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.flyway.actuate.endpoint.FlywayEndpoint;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.json.JsonMapper;

/**
 * V2 交付层的过滤器编排。
 *
 * <p>顺序是硬性的：traceId 最先（否则后面的拒绝响应带不走可查标识）→ 指标计数
 * （分母要含被拒请求）→ 发布闸门 → 认证。把版本/停写放在认证之前，是为了让旧客户端在验签开销之外不承担认证成本，
 * 也让"停写窗口"对未登录流量同样生效。
 *
 * <p>Spring Security 在这里只保留"无会话、无 CSRF 表单、全部 permitAll"的骨架，
 * 授权判定全部下沉到 application service（它们才拿得到租户与角色事实）。
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableConfigurationProperties({V2GatewayProperties.class, AdminIpWhitelistProperties.class})
public class V2WebConfiguration {

    /**
     * 交付层的 JSON 值类型映射（{@link PublicId} ↔ UUID 字符串）。Boot 4（Jackson 3）会把容器内全部
     * {@code JacksonModule} Bean 装进自动配置的 JsonMapper，Controller、过滤器与测试台架共用同一份。
     */
    @Bean
    JacksonModule v2ValueJsonModule() {
        return new V2ValueJsonModule();
    }

    /**
     * V2 契约语义：请求体里的未知字段必须 400（VALIDATION_FAILED），不静默忽略。
     * Jackson 3 把 FAIL_ON_UNKNOWN_PROPERTIES 的默认翻成了 false——不显式开回来，
     * 打错字段的客户端会拿到"静默成功"，契约回归无从谈起。
     */
    @Bean
    JsonMapperBuilderCustomizer v2StrictJson() {
        return builder -> builder.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    @Bean
    FilterRegistrationBean<TraceIdFilter> traceIdFilter() {
        FilterRegistrationBean<TraceIdFilter> registration = new FilterRegistrationBean<>(new TraceIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setUrlPatterns(List.of("/api/v2/*"));
        return registration;
    }

    /**
     * 请求分母计数，排在所有会拒请求的过滤器之前。
     *
     * <p>注册为 bean 而不是塞进 SecurityFilterChain：比率类告警的分母必须包含被闸门拒掉的那些
     * （用本指标做分母的是 {@code V2TenantMismatchRate}），而 Security 链（{@code -100}）与限流（{@code -90}）
     * 只看到穿过链的请求。
     *
     * <p>{@code +1} 而不是 {@code HIGHEST_PRECEDENCE}：Boot 的字符集过滤器默认就占
     * {@code HIGHEST_PRECEDENCE}，并列时相对顺序由 bean 名兜底决定，不是一个可以依赖的性质。
     * traceId 保持在最前（后面所有拒绝响应都带得走可查标识），这个次序是硬性的。
     */
    @Bean
    FilterRegistrationBean<V2MetricsFilter> v2MetricsFilter(MeterRegistry registry) {
        FilterRegistrationBean<V2MetricsFilter> registration =
                new FilterRegistrationBean<>(new V2MetricsFilter(registry));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        registration.setUrlPatterns(List.of("/api/v2/*"));
        return registration;
    }

    /**
     * 管理后台 IP 白名单：注册序在 springSecurityFilterChain（-100）之前——被拦的 IP 不消耗认证成本。
     * V88 起白名单读 {@code admin_ip_whitelist} 表（{@link CachingAdminIpWhitelistMatcher} 5s 短缓存），
     * 不再从 application.yml 读。
     *
     * <p>R-13 起 prod 由启动校验 {@code AdminIpWhitelistStartupCheck} 拒绝空表启动
     * （{@code feige.v2.admin.require-configured=true}）；SEC-P2-2 把同一开关延伸到运行期：
     * require=true 时空表/读库失败且无旧快照 → matcher 抛异常、过滤器 403 fail-closed，
     * 有旧快照则继续按旧快照执行（不回退成"全放行"）；false（dev/staging 缺省）保持旧 EMPTY 放行语义。
     */
    @Bean
    FilterRegistrationBean<AdminIpWhitelistFilter> adminIpWhitelistFilter(
            com.feige.v2.identity.port.AdminIpWhitelistPort ipWhitelist,
            JsonMapper mapper,
            @org.springframework.beans.factory.annotation.Value("${feige.v2.admin.require-configured:false}")
            boolean requireConfigured) {
        FilterRegistrationBean<AdminIpWhitelistFilter> registration =
                new FilterRegistrationBean<>(new AdminIpWhitelistFilter(
                        new com.feige.v2.web.security.CachingAdminIpWhitelistMatcher(
                                ipWhitelist, requireConfigured),
                        mapper, requireConfigured));
        registration.setOrder(org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties
                .DEFAULT_FILTER_ORDER - 10);
        registration.setUrlPatterns(List.of("/api/v2/*"));
        return registration;
    }

    /**
     * 支付/渠道回调的应用层来源 IP 白名单（R-13）：只作用于 {@code /api/v2/callbacks/**}。
     *
     * <p><b>fail-closed</b>：{@code feige.v2.payment.callback-ips} 未配置时回调一律 403——
     * 不配白名单等于没有回调入口。部署必须显式设置 {@code PAYMENT_CALLBACK_IPS} 并与
     * nginx {@code callback-ip.inc} 对齐；本机/测试回环也必须显式写 127.0.0.1，没有"默认信任本机"的暗门。
     * 注册序在认证过滤器之前（{@link CallbackIpAllowlistFilter#ORDER} 早于 Security 链 -100）。
     */
    @Bean
    FilterRegistrationBean<com.feige.v2.web.security.CallbackIpAllowlistFilter> callbackIpAllowlistFilter(
            JsonMapper mapper,
            @org.springframework.beans.factory.annotation.Value("${feige.v2.payment.callback-ips:}")
            String callbackIps) {
        FilterRegistrationBean<com.feige.v2.web.security.CallbackIpAllowlistFilter> registration =
                new FilterRegistrationBean<>(
                        new com.feige.v2.web.security.CallbackIpAllowlistFilter(callbackIps, mapper));
        registration.setOrder(com.feige.v2.web.security.CallbackIpAllowlistFilter.ORDER);
        registration.setUrlPatterns(List.of("/api/v2/*"));
        return registration;
    }

    /**
     * 停写状态指标（{@code feige_v2_write_frozen}）：切换窗口四块门禁看板之一，
     * 0=开写 / 1=停写。
     *
     * <p>用 lambda 绑定 {@link WriteGate#frozen()} 而不是在停写时 set 一个值：闸门文件是每请求重读的，
     * 指标如果靠"变更时打点"，就会与真实判据分叉（重启后从没打过点 → 看板永远显示 0，
     * 而实际正在停写）。让两者读同一个方法，就没有"第二个真相"可分叉。
     *
     * <p>刻意不加 label：{@code /actuator/} 在免鉴权公开集里，任何带路径或来源的 label
     * 都会把闸门文件位置暴露给匿名请求。
     */
    @Bean
    Gauge writeFrozenGauge(MeterRegistry registry, WriteGate writeGate) {
        return Gauge.builder("feige.v2.write.frozen", writeGate, gate -> gate.frozen() ? 1d : 0d)
                // strongReference：Gauge.builder 默认对被测对象持**弱引用**，referent 一旦被 GC
                // 回收读数即变 NaN（告警规则读到 NaN 等于失效）。生产里 writeGate 是单例 Bean 不会被回收，
                // 但把"指标可读"寄托在容器生命周期上是隐性耦合——显式持有强引用，任何装配下都不退化。
                .strongReference(true)
                .description("V2 写闸门状态：1=停写，0=开写")
                .register(registry);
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
     * 迁移事实的读法收敛成一个端口，控制器才能在没起进程的情况下被证明会 fail-closed。
     *
     * <p>刻意**自己构造** {@link FlywayEndpoint}，不注入自动配置的那一个：
     * {@code FlywayEndpointAutoConfiguration} 带 {@code @ConditionalOnAvailableEndpoint}，而交付清单
     * （application.yml 与 docker-v2/k8s-v2 三处）的 {@code management.endpoints.web.exposure.include}
     * 只有 {@code health,info,prometheus,metrics} ⇒ 那个 bean 在真进程里从来不存在，切换脚本第 4 步
     * 轮询的判据恒 {@code 503 NO_FLYWAY_ENDPOINT}（真进程实测：docs/evidence/VC-175/b3-real-process.md）。
     * 单测/夹具路径上端点是"可用"的，所以这条只在真起进程时才会暴露。
     *
     * <p>把 {@code flyway} 加进 web 暴露面也能让它存在，但 {@code /actuator/} 在
     * {@link V2GatewayProperties} 的免鉴权公开集里 —— 那等于把整张迁移历史（版本号、描述、校验和）
     * 挂到无凭据路径上，为了修一个内部判据而扩大公开面，不划算。
     *
     * <p>端点内部就是按类型取上下文里的 Flyway bean（与自动配置同一份取法）：没有 Flyway bean
     * （如 {@code spring.flyway.enabled=false}）时是空图，判据报 {@code NO_FLYWAY_BEAN} 并 503，
     * 依旧 fail-closed，不会退化成"available=true 但版本为空"。
     */
    @Bean
    MigrationStatusSource migrationStatusSource(ApplicationContext context) {
        return new FlywayEndpointMigrationStatusSource(new FlywayEndpoint(context));
    }

    /**
     * 管理端细粒度权限闸（V72）：只挂 /api/v2/admin/**。MVC 拦截器跑在过滤器链之后
     * （认证过滤器已把租户上下文放进请求属性），未命中注册表的管理端路径继续走
     * {@code V2AdminRequests} 粗闸——细闸不放大任何旧口径。
     */
    @Bean
    org.springframework.web.servlet.config.annotation.WebMvcConfigurer v2AdminPermissionInterceptorConfigurer(
            com.feige.v2.identity.application.AdminPermissionService adminPermissions,
            com.feige.v2.identity.port.AuditTrailPort audit,
            com.feige.v2.kernel.time.TimeProvider time) {
        return new org.springframework.web.servlet.config.annotation.WebMvcConfigurer() {
            @Override
            public void addInterceptors(
                    org.springframework.web.servlet.config.annotation.InterceptorRegistry registry) {
                registry.addInterceptor(new com.feige.v2.web.security.AdminPermissionInterceptor(
                                adminPermissions, audit, time))
                        .addPathPatterns("/api/v2/admin/**");
            }
        };
    }

    @Bean
    SecurityFilterChain v2FilterChain(HttpSecurity http,
                                      V2GatewayProperties gateway,
                                      WriteGate writeGate,
                                      TenantApplicationService tenants,
                                      JsonMapper mapper) throws Exception {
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
