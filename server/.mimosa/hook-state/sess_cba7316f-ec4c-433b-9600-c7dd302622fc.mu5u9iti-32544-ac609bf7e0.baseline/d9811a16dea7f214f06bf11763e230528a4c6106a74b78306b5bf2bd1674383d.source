package com.feige.web.config;

import com.feige.web.security.JwtAuthenticationEntryPoint;
import com.feige.web.security.JwtAuthenticationFilter;
import com.feige.web.security.PublicApiAuthorizationManager;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.ObjectPostProcessor;
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.DefaultSecurityFilterChain;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.StaticApplicationContext;

import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SecurityConfigBeanCoverageTest {
    @Test
    void developmentCorsAllowsLocalOriginsAndUsesStrongPasswordEncoder() {
        JwtAuthenticationFilter jwtFilter = mock(JwtAuthenticationFilter.class);
        // R10-BUG-7: prod 判定改为 Environment.matchesProfiles — 无激活 profile 视同非生产
        SecurityConfig config = new SecurityConfig(jwtFilter,
                mock(JwtAuthenticationEntryPoint.class), mock(PublicApiAuthorizationManager.class),
                new org.springframework.mock.env.MockEnvironment());
        var source = config.corsConfigurationSource();
        var cors = source.getCorsConfiguration(new org.springframework.mock.web.MockHttpServletRequest("GET", "/v1/content"));
        assertNotNull(cors);
        assertTrue(cors.getAllowedOriginPatterns().contains("http://localhost:*"));
        assertTrue(cors.getAllowedMethods().contains("PATCH"));
        assertTrue(cors.getAllowCredentials());
        PasswordEncoder encoder = config.passwordEncoder();
        assertTrue(encoder.matches("password", encoder.encode("password")));
    }

    @Test
    void productionCorsExcludesLocalOriginsAndAuthenticationManagerDelegates() throws Exception {
        org.springframework.mock.env.MockEnvironment env = new org.springframework.mock.env.MockEnvironment();
        // R10-BUG-7: 多 profile 生产部署 prod,sharding 也必须识别为生产
        env.setActiveProfiles("prod", "sharding");
        SecurityConfig config = new SecurityConfig(mock(JwtAuthenticationFilter.class),
                mock(JwtAuthenticationEntryPoint.class), mock(PublicApiAuthorizationManager.class), env);
        var cors = config.corsConfigurationSource().getCorsConfiguration(
                new org.springframework.mock.web.MockHttpServletRequest("GET", "/"));
        assertNotNull(cors);
        assertFalse(cors.getAllowedOriginPatterns().contains("http://localhost:*"));
        AuthenticationConfiguration authenticationConfiguration = mock(AuthenticationConfiguration.class);
        AuthenticationManager manager = mock(AuthenticationManager.class);
        when(authenticationConfiguration.getAuthenticationManager()).thenReturn(manager);
        assertSame(manager, config.authenticationManager(authenticationConfiguration));
    }

    @Test
    void filterChainBuildsStatelessRulesAndInstallsJwtFilter() throws Exception {
        JwtAuthenticationFilter jwtFilter = mock(JwtAuthenticationFilter.class);
        SecurityConfig config = new SecurityConfig(jwtFilter,
                mock(JwtAuthenticationEntryPoint.class), mock(PublicApiAuthorizationManager.class),
                new org.springframework.mock.env.MockEnvironment());
        ObjectPostProcessor<Object> postProcessor = new ObjectPostProcessor<>() {
            @Override
            public <O extends Object> O postProcess(O object) {
                return object;
            }
        };
        AuthenticationManagerBuilder authenticationBuilder = new AuthenticationManagerBuilder(postProcessor);
        ApplicationContext applicationContext = new StaticApplicationContext();
        HashMap<Class<?>, Object> sharedObjects = new HashMap<>();
        sharedObjects.put(ApplicationContext.class, applicationContext);
        HttpSecurity http = new HttpSecurity(postProcessor, authenticationBuilder, sharedObjects);

        DefaultSecurityFilterChain chain = (DefaultSecurityFilterChain) config.filterChain(http);

        assertNotNull(chain);
        assertTrue(chain.getFilters().contains(jwtFilter));
        assertTrue(chain.getFilters().size() > 5);
    }
}
