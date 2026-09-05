package com.feige.service;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import okhttp3.OkHttpClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.mockito.Mockito;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal Spring Boot entry point for service-module integration tests.
 * The production entry point lives in feige-web and is intentionally not a
 * dependency of this module, so Spring Boot cannot discover it automatically.
 */
@SpringBootApplication(scanBasePackages = {"com.feige.common", "com.feige.service"})
@MapperScan("com.feige.service.domain.*.mapper")
public class ServiceTestApplication {

    @Bean
    OkHttpClient testOkHttpClient() {
        return new OkHttpClient();
    }

    @Bean
    MeterRegistry testMeterRegistry() {
        return new SimpleMeterRegistry();
    }

    @Bean
    RestTemplate testRestTemplate() {
        return new RestTemplate();
    }

    @Bean
    @org.springframework.context.annotation.Primary
    RedisTemplate<String, String> testStringValueRedisTemplate() {
        return mockRedisTemplate(new ConcurrentHashMap<>());
    }

    @Bean
    RedisTemplate<String, Object> testObjectRedisTemplate() {
        return mockRedisTemplate(new ConcurrentHashMap<>());
    }

    @Bean
    @org.springframework.context.annotation.Primary
    StringRedisTemplate testStringRedisTemplate() {
        StringRedisTemplate redis = Mockito.mock(StringRedisTemplate.class);
        configureValueOperations(redis, new ConcurrentHashMap<>());
        return redis;
    }

    @SuppressWarnings("unchecked")
    private static <K, V> RedisTemplate<K, V> mockRedisTemplate(Map<Object, Object> store) {
        RedisTemplate<K, V> redis = Mockito.mock(RedisTemplate.class);
        configureValueOperations(redis, store);
        return redis;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <K, V> void configureValueOperations(RedisTemplate<K, V> redis,
                                                          Map<Object, Object> store) {
        ValueOperations<K, V> valueOperations = Mockito.mock(ValueOperations.class);
        Mockito.when(redis.opsForValue()).thenReturn(valueOperations);
        Mockito.when(valueOperations.get(Mockito.any()))
                .thenAnswer(invocation -> store.get(invocation.getArgument(0)));
        Mockito.when(valueOperations.setIfAbsent(Mockito.any(), Mockito.any(), Mockito.any(Duration.class)))
                .thenAnswer(invocation -> store.putIfAbsent(
                        invocation.getArgument(0), invocation.getArgument(1)) == null);
        Mockito.doAnswer(invocation -> {
            store.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(valueOperations).set(Mockito.any(), Mockito.any(), Mockito.any(Duration.class));
        Mockito.doAnswer(invocation -> {
            store.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(valueOperations).set(Mockito.any(), Mockito.any());
        Mockito.when(valueOperations.increment(Mockito.any()))
                .thenAnswer(invocation -> increment(store, invocation.getArgument(0), 1L));
        Mockito.when(valueOperations.increment(Mockito.any(), Mockito.anyLong()))
                .thenAnswer(invocation -> increment(store, invocation.getArgument(0), invocation.getArgument(1)));
        Mockito.doAnswer(invocation -> {
            store.remove(invocation.getArgument(0));
            return true;
        }).when(redis).delete(Mockito.any());
    }

    private static Long increment(Map<Object, Object> store, Object key, long delta) {
        long current = 0L;
        Object value = store.get(key);
        if (value != null) {
            try {
                current = Long.parseLong(String.valueOf(value));
            } catch (NumberFormatException ignored) {
                // Treat malformed test state as zero, matching Redis numeric semantics for this fixture.
            }
        }
        long updated = current + delta;
        store.put(key, String.valueOf(updated));
        return updated;
    }
}
