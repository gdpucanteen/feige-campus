package com.feige.web.config;

import com.feige.web.security.JwtAuthenticationFilter;
import com.feige.web.security.JwtAuthenticationEntryPoint;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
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
 * 安全原则: GET浏览接口公开，POST/PUT/DELETE写操作全部需要认证
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final JwtAuthenticationEntryPoint jwtAuthenticationEntryPoint;

    @Value("${spring.profiles.active:dev}")
    private String activeProfile;

    @Bean
    @SuppressWarnings("java:S4502") // JWT无状态API不需要CSRF保护，认证通过Authorization Header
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
                .xssProtection(xss -> xss.headerValue( org.springframework.security.web.header.writers.XXssProtectionHeaderWriter.HeaderValue.ENABLED_MODE_BLOCK))
            )
            .authorizeHttpRequests(auth -> auth
                // ============ 认证相关 ============
                .requestMatchers("/v1/auth/**").permitAll()
                // ============ 需认证的用户专属GET端点（必须在通配符之前） ============
                // Bug Fix: /v1/errand/* 和 /v1/secondhand/* 通配符会匹配到 /my 等用户专属端点
                .requestMatchers(HttpMethod.GET,
                    "/v1/errand/my",
                    "/v1/secondhand/my",
                    // 用户中心需认证的GET端点
                    "/v1/user/me",
                    "/v1/user/verification",
                    "/v1/user/verification/check",
                    "/v1/user/vip",
                    "/v1/user/vip/check",
                    "/v1/user/follow/check/**",
                    // 活动需认证的GET端点
                    "/v1/activity/my",
                    "/v1/activity/owner/me",
                    "/v1/activity/*/signed-up",
                    "/v1/activity/*/participants"
                ).authenticated()
                // ============ 公开浏览接口 (仅GET) ============
                .requestMatchers(HttpMethod.GET,
                    "/v1/schools",
                    "/v1/plates",
                    "/v1/secondhand",
                    "/v1/secondhand/categories",
                    "/v1/secondhand/*",
                    "/v1/content",
                    "/v1/content/*",
                    "/v1/content/home",
                    "/v1/content/history",
                    "/v1/content/search",
                    "/v1/content/schools",
                    "/v1/content/schools/**",
                    "/v1/content/plates",
                    "/v1/content/plates/**",
                    "/v1/comment/main/**",
                    "/v1/comment/child/**",
                    "/v1/errand/list",
                    "/v1/errand/*",
                    "/v1/party/list",
                    "/v1/party/*",
                    // Bug Fix: 搜索接口应公开访问
                    "/v1/search/content",
                    "/v1/search/user-content",
                    "/v1/search/history",
                    "/v1/search/suggest",
                    "/v1/search/hot-keywords",
                    // 公共API
                    "/v1/common/search",
                    "/v1/common/hot",
                    // 二手聊天公开列表
                    "/v1/secondhand/categories",
                    // 用户中心公开GET端点
                    "/v1/user/profile/*",
                    "/v1/user/following/*",
                    "/v1/user/followers/*",
                    "/v1/user/follow-count/*",
                    // 活动公开GET端点
                    "/v1/activity/list",
                    "/v1/activity/owner/list",
                    "/v1/activity/*"
                ).permitAll()
                // ============ API文档 ============
                .requestMatchers(
                    "/doc.html",
                    "/swagger-ui/**",
                    "/v3/api-docs/**",
                    "/webjars/**",
                    "/favicon.ico",
                    "/actuator/health"
                ).permitAll()
                // ============ WebSocket ============
                .requestMatchers("/ws/**").permitAll()
                // ============ 管理后台接口 ============
                .requestMatchers("/v1/auth/admin/login").permitAll()
                .requestMatchers("/v1/admin/**").hasRole("ADMIN")
                // ============ 支付回调 (微信回调不带Token) ============
                .requestMatchers("/v1/payment/paySuccess").permitAll()
                .requestMatchers("/v1/payment/refundSuccess").permitAll()
                .requestMatchers("/v1/payment/transferSuccess").permitAll()
                // ============ 内部API (仅限集群内Feign调用，外部不可达) ============
                .requestMatchers("/api/internal/**").denyAll()
                // ============ 其他所有请求需要认证 ============
                .anyRequest().authenticated()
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
        boolean isProd = "prod".equals(activeProfile);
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
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
