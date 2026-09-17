package com.feige.web.config;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;

/**
 * Redis缓存配置 — 使用Jackson序列化替代JDK默认序列化
 * 
 * 优化点：
 * 1. String key序列化（可读性好，占用空间小）
 * 2. Jackson value序列化（跨语言兼容）
 * 3. 开启Spring Cache注解支持（@Cacheable/@CacheEvict/@CachePut）
 * 4. P8修复: 全局TTL 1小时，防止缓存雪崩
 */
@Configuration
@EnableCaching
public class CacheConfig {

    /** P8修复: 缓存TTL 1小时 */
    private static final long CACHE_TTL_HOURS = 1;

    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory factory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(factory);

        StringRedisSerializer stringSerializer = new StringRedisSerializer();
        template.setKeySerializer(stringSerializer);
        template.setHashKeySerializer(stringSerializer);

        GenericJackson2JsonRedisSerializer jsonSerializer = new GenericJackson2JsonRedisSerializer();
        template.setValueSerializer(jsonSerializer);
        template.setHashValueSerializer(jsonSerializer);

        template.afterPropertiesSet();
        return template;
    }

    /**
     * P8修复: 配置RedisCacheManager，全局TTL 1小时
     */
    @Bean
    public RedisCacheManager cacheManager(RedisConnectionFactory factory) {
        RedisCacheConfiguration config = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofHours(CACHE_TTL_HOURS));
        // SEC-CACHE-01修复: 移除 disableCachingNullValues()，
        // 改为配合 @Cacheable(unless = "#result == null") 在方法层面控制 null 缓存。
        // disableCachingNullValues 会导致 @Cacheable 方法返回 null 时抛异常，
        // 调用方忘记处理异常会导致 NPE。

        return RedisCacheManager.builder(factory)
                .cacheDefaults(config)
                .build();
    }
}
