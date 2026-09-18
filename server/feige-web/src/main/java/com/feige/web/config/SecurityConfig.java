package com.feige.web.config;

import com.feige.web.security.JwtAuthenticationFilter;
import com.feige.web.security.JwtAuthenticationEntryPoint;
import com.feige.web.security.PublicApiAuthorizationManager;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * Spring Security 配置 — JWT无状态认证
 * 替代旧系统的 LoginInterceptor + JWTInterceptor 手动拦截器
 *
 * INFRA-049修复: 使用@PublicApi注解驱动公开接口配置，替代30+硬编码URL。
 * PublicApiAuthorizationManager在运行时检查请求对应的Controller方法是否标记了@PublicApi，
 * 标记的接口自动放行，未标记的默认要求认证。
 *
 * 安全原则: 默认拒绝，仅显式标记的接口公开
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final JwtAuthenticationEntryPoint jwtAuthenticationEntryPoint;
    private final PublicApiAuthorizationManager publicApiAuthorizationManager;

    // R10-BUG-7修复: 改用 Environment.matchesProfiles("prod") 判断 —
    // 原 "prod".equals(spring.profiles.active) 在生产推荐的多 profile 模式
    // SPRING_PROFILES_ACTIVE=prod,sharding 下判为 false，导致 CORS 静默放开 localhost
    private final Environment environment;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // 安全修复: 添加安全响应头
            .headers(headers -> headers
                .frameOptions(frame -> frame.deny())
                .contentTypeOptions(content -> {})
                .httpStrictTransportSecurity(hsts -> hsts
                    .includeSubDomains(true)
                    .maxAgeInSeconds(31536000)
                )
        // SEC-CFG-02修复: 移除已废弃的 X-XSS-Protection 头，现代浏览器已不支持此头，
        // 反而可能引入安全风险。XSS 防护依赖 CSP (Content-Security-Policy) 头。
        )
            .authorizeHttpRequests(auth -> auth
                // ============ 非Controller公开路径（无法用@PublicApi标记） ============
                // API文档
                // R10-BUG-11修复: 放行 /actuator/prometheus 供 Prometheus 抓取 —
                // 抓取器无法携带业务 JWT，原先除 health 外的端点恒 401，监控静默缺失。
                // 仅放行 prometheus 一项；metrics/info/scheduledtasks 仍需认证。
                // 注意: docker/nginx.conf 目前未隔离 /actuator 路径，
                // 生产建议在网络层(Nginx/安全组)限制 /actuator/** 仅内网可达。
                .requestMatchers(
                    "/doc.html",
                    "/swagger-ui/**",
                    "/v3/api-docs/**",
                    "/webjars/**",
                    "/favicon.ico",
                    "/actuator/health",
                    "/actuator/prometheus"
                ).permitAll()
                // INFRA-020修复: WebSocket从permitAll()改为authenticated()
                // 认证由JwtHandshakeInterceptor在握手阶段完成，Token通过Authorization头或Sec-WebSocket-Protocol传递
                .requestMatchers("/ws/**").authenticated()
                // 管理后台登录接口（无需认证即可登录）
                // BUG-J修复: 已在 AuthController.adminLogin() 标注 @PublicApi
                .requestMatchers("/v1/auth/admin/login").permitAll()
                // Public read/login endpoints must be decided before the dynamic
                // authorization manager runs in the servlet filter chain.
                .requestMatchers(
                    "/v1/auth/public-key",
                    "/v1/auth/wx-login",
                    "/v1/auth/sms/send",
                    "/v1/auth/phone-login",
                    "/v1/auth/refresh",
                    "/v1/auth/admin/2fa/verify",
                    // V58/V61: 管理员图形验证码 + 忘记密码密保流（未登录可访问，@PublicApi + 独立限流兜底）
                    "/v1/auth/admin/captcha",
                    "/v1/auth/admin/forgot-password/verify",
                    "/v1/auth/admin/forgot-password/reset"
                ).permitAll()
                .requestMatchers(HttpMethod.GET,
                    "/v1/content/home",
                    "/v1/content/schools",
                    "/v1/content/plates",
                    "/v1/announcement/list",
                    "/v1/sensitive-words/list"
                ).permitAll()
                // 管理后台接口需要ADMIN角色
                .requestMatchers("/v1/admin/**").hasRole("ADMIN")
                // 支付回调（微信回调不带Token，但需其他验签方式）
                // Bug #195修复: 合并4个支付回调路径为1个通配符模式，减少白名单条数
                // BUG-J修复: 已在 PaymentController 的4个回调方法标注 @PublicApi
                .requestMatchers(
                    "/v1/payment/paySuccess",
                    "/v1/payment/refundSuccess",
                    "/v1/payment/transferSuccess",
                    "/v1/payment/virtual/callback"
                ).permitAll()
                // 内部API（仅限集群内Feign调用，外部不可达）
                .requestMatchers("/api/internal/**").denyAll()
                // ============ 其余所有请求通过@PublicApi注解判断 ============
                // INFRA-049修复: 标记了@PublicApi的Controller方法自动放行，其余要求认证
                .anyRequest().access(publicApiAuthorizationManager)
            )
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(jwtAuthenticationEntryPoint)
            )
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);  // cost=12
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        // 安全修复: 生产环境不允许 localhost，仅允许已配置域名
        // R10-BUG-7修复: 使用 matchesProfiles 支持 prod,sharding 等多 profile 生产部署
        // （与 ProductionSecurityValidator / PaymentCallbackIpFilter 的判定方式一致）
        boolean isProd = environment.matchesProfiles("prod");
        if (isProd) {
            config.setAllowedOriginPatterns(List.of(
                "https://*.feige-campus.com",
                "https://feige-campus.com"
            ));
        } else {
            config.setAllowedOriginPatterns(List.of(
                "https://*.feige-campus.com",
                "https://feige-campus.com",
                "http://localhost:*",
                "http://127.0.0.1:*"
            ));
        }
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH"));
        // SEC-CFG-01修复: 限制允许的请求头为业务需要的头，而非通配符 "*"
        config.setAllowedHeaders(List.of(
            "Authorization", "Content-Type", "Accept", "X-Requested-With",
            "X-CSRF-TOKEN", "Sec-WebSocket-Protocol"
        ));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
