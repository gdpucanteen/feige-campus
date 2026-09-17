package com.feige.web.config;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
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
 *
 * R10-BUG-2修复: ObjectMapper 注册 JavaTimeModule 并启用默认类型信息 —
 * GenericJackson2JsonRedisSerializer 默认自建的 ObjectMapper 不支持 java.time 类型，
 * plateList/schoolList/schoolSearch/pay_config 等含 LocalDateTime 的返回值
 * 首次写入缓存即抛 InvalidDefinitionException → 接口 500 且缓存永不命中。
 */
@Configuration
@EnableCaching
public class CacheConfig {

    /** P8修复: 缓存TTL 1小时 */
    private static final long CACHE_TTL_HOURS = 1;

    /**
     * R10-BUG-2修复: 构建支持 java.time 与多态类型信息的 ObjectMapper。
     * 与 GenericJackson2JsonRedisSerializer 默认行为对齐（NON_FINAL 默认类型 + @class 属性），
     * 反序列化时可还原真实类型。
     */
    private static ObjectMapper buildCacheObjectMapper() {
        ObjectMapper om = new ObjectMapper();
        om.registerModule(new JavaTimeModule());
        om.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        // 与 GenericJackson2JsonRedisSerializer 默认构造行为一致，否则读回时无法还原具体类型
        om.activateDefaultTyping(om.getPolymorphicTypeValidator(),
                ObjectMapper.DefaultTyping.NON_FINAL, JsonTypeInfo.As.PROPERTY);
        // 缓存 NullValue 占位对象（配合 @Cacheable 未加 unless 的场景）仍可正常序列化/反序列化
        GenericJackson2JsonRedisSerializer.registerNullValueSerializer(om, null);
        return om;
    }

    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory factory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(factory);

        StringRedisSerializer stringSerializer = new StringRedisSerializer();
        template.setKeySerializer(stringSerializer);
        template.setHashKeySerializer(stringSerializer);

        // R10-BUG-2修复: 使用注册了 JavaTimeModule 的 ObjectMapper
        GenericJackson2JsonRedisSerializer jsonSerializer =
                new GenericJackson2JsonRedisSerializer(buildCacheObjectMapper());
        template.setValueSerializer(jsonSerializer);
        template.setHashValueSerializer(jsonSerializer);

        template.afterPropertiesSet();
        return template;
    }

    /**
     * P8修复: 配置RedisCacheManager，全局TTL 1小时
     * R10-BUG-2修复: @Cacheable 默认走 RedisCacheConfiguration.defaultCacheConfig() 的
     * JDK 序列化，实体未实现 Serializable 或 java.time 字段时同样抛异常 —
     * 显式指定与 RedisTemplate 相同的 Jackson 序列化器（含 JavaTimeModule）。
     */
    @Bean
    public RedisCacheManager cacheManager(RedisConnectionFactory factory) {
        RedisCacheConfiguration config = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofHours(CACHE_TTL_HOURS))
                .serializeKeysWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(new GenericJackson2JsonRedisSerializer(buildCacheObjectMapper())));
        // SEC-CACHE-01修复: 移除 disableCachingNullValues()，
        // 改为配合 @Cacheable(unless = "#result == null") 在方法层面控制 null 缓存。
        // disableCachingNullValues 会导致 @Cacheable 方法返回 null 时抛异常，
        // 调用方忘记处理异常会导致 NPE。

        return RedisCacheManager.builder(factory)
                .cacheDefaults(config)
                .build();
    }
}
