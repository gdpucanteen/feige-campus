package com.feige.v2.web.config;

import java.util.List;
import java.util.function.UnaryOperator;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.RateLimitStore;
import com.feige.v2.web.security.V2RateLimitFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 限流过滤器的注册编排（独立于 {@link V2WebConfiguration}，避免两处过滤器清单互相踩）。
 *
 * <p>注册序必须在 {@code springSecurityFilterChain}（order = {@code SecurityProperties.DEFAULT_FILTER_ORDER}
 * = -100）之后：限流要在认证完成之后才能拿到 actorId 计桶。TraceId 更在其前，
 * 保证 429 响应也带得走 traceId。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(V2RateLimitProperties.class)
public class V2RateLimitFilterConfiguration {

    @Bean
    FilterRegistrationBean<V2RateLimitFilter> rateLimitFilter(RateLimitStore rateLimitStore,
                                                              UnaryOperator<String> principalHasher,
                                                              V2RateLimitProperties properties,
                                                              ObjectMapper mapper,
                                                              TimeProvider time,
                                                              MeterRegistry registry) {
        V2RateLimitFilter filter = new V2RateLimitFilter(rateLimitStore, principalHasher, mapper,
                properties.rules(), properties.switchedOn(), time, registry);
        FilterRegistrationBean<V2RateLimitFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setOrder(SecurityProperties.DEFAULT_FILTER_ORDER + 10);
        registration.setUrlPatterns(List.of("/api/v2/*"));
        // 关闭开关时仍注册但直通（过滤器内部短路），保留可观测的机制本体，不做 Bean 级裁撤
        return registration;
    }
}
