package com.feige.web.config;

import com.feige.web.security.JwtAuthenticationEntryPoint;
import com.feige.web.security.JwtAuthenticationFilter;
import com.feige.web.security.PublicApiAuthorizationManager;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistration;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.feige.common.security.SecurityUtils;

import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WebConfigCoverageTest {

    @Test
    void openApiDocumentsSecurityAndAllBusinessGroups() {
        OpenAPIConfig config = new OpenAPIConfig();
        OpenAPI api = config.customOpenAPI();
        assertEquals("2.0.0", api.getInfo().getVersion());
        assertEquals("bearer", api.getComponents().getSecuritySchemes().get("Bearer JWT").getScheme());
        assertEquals(SecurityScheme.Type.HTTP, api.getComponents().getSecuritySchemes().get("Bearer JWT").getType());
        assertEquals("auth", config.authGroup().getGroup());
        assertEquals("content", config.contentGroup().getGroup());
        assertEquals("social", config.socialGroup().getGroup());
        assertEquals("errand", config.errandGroup().getGroup());
        assertEquals("trade", config.tradeGroup().getGroup());
        assertEquals("payment", config.paymentGroup().getGroup());
        assertEquals("admin", config.adminGroup().getGroup());
        assertEquals("ai", config.aiGroup().getGroup());
        assertEquals("misc", config.miscGroup().getGroup());
    }

    @Test
    void rabbitAndAiQueuesHaveDurabilityTtlAndDeadLetterRouting() {
        RabbitMQConfig rabbit = new RabbitMQConfig();
        assertEquals(RabbitMQConfig.DLX_EXCHANGE, rabbit.dlxExchange().getName());
        assertTrue(rabbit.dlxQueue().isDurable());
        assertEquals(RabbitMQConfig.TOPIC_EXCHANGE, rabbit.topicExchange().getName());
        assertEquals(86400000, rabbit.notificationQueue().getArguments().get("x-message-ttl"));
        assertEquals(3600000, rabbit.esIndexQueue().getArguments().get("x-message-ttl"));
        assertEquals(7200000, rabbit.paymentCallbackQueue().getArguments().get("x-message-ttl"));
        Binding notification = rabbit.notificationBinding();
        assertEquals(RabbitMQConfig.NOTIFICATION_ROUTING_KEY, notification.getRoutingKey());
        assertEquals(RabbitMQConfig.PAYMENT_CALLBACK_ROUTING_KEY, rabbit.paymentCallbackBinding().getRoutingKey());
        assertEquals(RabbitMQConfig.ES_INDEX_ROUTING_KEY, rabbit.esIndexBinding().getRoutingKey());
        assertNotNull(rabbit.jsonMessageConverter());

        AIMqConfig ai = new AIMqConfig();
        assertEquals(3600000, ai.aiModerationQueue().getArguments().get("x-message-ttl"));
        assertEquals(600000, ai.aiRecommendationQueue().getArguments().get("x-message-ttl"));
        assertEquals(1800000, ai.aiCustomerServiceQueue().getArguments().get("x-message-ttl"));
        TopicExchange topic = rabbit.topicExchange();
        assertEquals(AIMqConfig.AI_MODERATION_ROUTING_KEY, ai.aiModerationBinding(topic).getRoutingKey());
        assertEquals(AIMqConfig.AI_RECOMMENDATION_ROUTING_KEY, ai.aiRecommendationBinding(topic).getRoutingKey());
        assertEquals(AIMqConfig.AI_CUSTOMER_SERVICE_ROUTING_KEY, ai.aiCustomerServiceBinding(topic).getRoutingKey());
    }

    @Test
    void rabbitTemplateAndListenerFactoryUseManualAcknowledgement() {
        RabbitMQConfig config = new RabbitMQConfig();
        ConnectionFactory connectionFactory = Mockito.mock(ConnectionFactory.class);
        var template = config.rabbitTemplate(connectionFactory);
        assertNotNull(template.getMessageConverter());
        MessageConverter converter = config.jsonMessageConverter();
        var factory = config.rabbitListenerContainerFactory(connectionFactory, converter);
        assertSame(connectionFactory, ReflectionTestUtils.getField(factory, "connectionFactory"));
        assertEquals(2, ReflectionTestUtils.getField(factory, "concurrentConsumers"));
        assertEquals(8, ReflectionTestUtils.getField(factory, "maxConcurrentConsumers"));
        assertNotNull(ReflectionTestUtils.invokeMethod(factory, "createContainerInstance"));
        assertEquals(org.springframework.amqp.core.AcknowledgeMode.MANUAL,
                ReflectionTestUtils.getField(factory, "acknowledgeMode"));
        assertEquals(10, ReflectionTestUtils.getField(factory, "prefetchCount"));
        assertFalse((Boolean) ReflectionTestUtils.getField(factory, "defaultRequeueRejected"));
    }

    @Test
    void cacheAndAsyncBeansExposeConfiguredOperationalDefaults() {
        RedisConnectionFactory redisFactory = Mockito.mock(RedisConnectionFactory.class);
        CacheConfig cache = new CacheConfig();
        RedisTemplate<String, Object> template = cache.redisTemplate(redisFactory);
        assertSame(redisFactory, template.getConnectionFactory());
        assertNotNull(template.getKeySerializer());
        assertNotNull(template.getValueSerializer());
        RedisCacheManager manager = cache.cacheManager(redisFactory);
        org.springframework.data.redis.cache.RedisCacheConfiguration defaults =
                ReflectionTestUtils.invokeMethod(manager, "getDefaultCacheConfiguration");
        assertEquals(Duration.ofHours(1), defaults.getTtl());

        AsyncConfig async = new AsyncConfig();
        ThreadPoolTaskExecutor task = (ThreadPoolTaskExecutor) async.taskExecutor();
        ThreadPoolTaskExecutor io = (ThreadPoolTaskExecutor) async.ioExecutor();
        assertEquals(Runtime.getRuntime().availableProcessors() * 2, task.getCorePoolSize());
        assertEquals(500, task.getThreadPoolExecutor().getQueue().remainingCapacity());
        assertEquals(Runtime.getRuntime().availableProcessors() * 4, io.getCorePoolSize());
        assertEquals(2000, io.getThreadPoolExecutor().getQueue().remainingCapacity());
        assertTrue(io.getThreadPoolExecutor().getRejectedExecutionHandler() instanceof AsyncConfig.LoggingDiscardOldestPolicy);
        task.shutdown();
        io.shutdown();
    }

    @Test
    void securityCorsAndPasswordConfigurationFollowEnvironment() {
        SecurityConfig security = new SecurityConfig(Mockito.mock(JwtAuthenticationFilter.class),
                Mockito.mock(JwtAuthenticationEntryPoint.class), Mockito.mock(PublicApiAuthorizationManager.class));
        ReflectionTestUtils.setField(security, "activeProfile", "dev");
        var dev = security.corsConfigurationSource().getCorsConfiguration(new org.springframework.mock.web.MockHttpServletRequest());
        assertTrue(dev.getAllowedOriginPatterns().contains("http://localhost:*"));
        assertTrue(dev.getAllowedMethods().contains("PATCH"));
        assertTrue(dev.getAllowedHeaders().contains("Authorization"));
        assertEquals(3600L, dev.getMaxAge());
        ReflectionTestUtils.setField(security, "activeProfile", "prod");
        var prod = security.corsConfigurationSource().getCorsConfiguration(new org.springframework.mock.web.MockHttpServletRequest());
        assertFalse(prod.getAllowedOriginPatterns().contains("http://localhost:*"));
        PasswordEncoder encoder = security.passwordEncoder();
        assertTrue(encoder.matches("correct horse", encoder.encode("correct horse")));
        assertFalse(encoder.matches("wrong", encoder.encode("correct horse")));
    }

    @Test
    void ossAndElasticsearchValidateConfigurationAndBuildClients() {
        OssConfig oss = new OssConfig();
        oss.setEndpoint("https://oss.example");
        oss.setAccessKeyId("id");
        oss.setAccessKeySecret("secret");
        oss.setBucketName("bucket");
        oss.setCdnDomain("https://cdn.example/");
        assertDoesNotThrow(oss::validateConfig);
        assertEquals("https://cdn.example/path.png", oss.getPublicUrl("path.png"));
        OssConfig missing = new OssConfig();
        assertThrows(IllegalStateException.class, missing::validateConfig);

        ElasticsearchConfig elastic = new ElasticsearchConfig();
        ReflectionTestUtils.setField(elastic, "scheme", "https");
        ReflectionTestUtils.setField(elastic, "host", "es.example");
        ReflectionTestUtils.setField(elastic, "port", 9243);
        ReflectionTestUtils.setField(elastic, "username", "elastic");
        ReflectionTestUtils.setField(elastic, "password", "secret");
        assertNotNull(elastic.clientConfiguration());
        ReflectionTestUtils.setField(elastic, "scheme", "http");
        ReflectionTestUtils.setField(elastic, "username", "");
        ReflectionTestUtils.setField(elastic, "password", "");
        assertNotNull(elastic.clientConfiguration());
    }

    @Test
    void rabbitSharedClientsCoverSecureAndInsecureTlsModes() {
        RabbitMQConfig rabbit = new RabbitMQConfig();
        ReflectionTestUtils.setField(rabbit, "sslInsecure", false);
        assertNotNull(rabbit.sharedOkHttpClient());
        ReflectionTestUtils.setField(rabbit, "sslInsecure", true);
        assertNotNull(rabbit.sharedOkHttpClient());
        assertNotNull(rabbit.sharedRestClient());
        assertNotNull(rabbit.sharedRestTemplate());
    }

    @Test
    void websocketConfigRegistersChatAndReminderHandlersWithInterceptorAndOrigins() {
        WebSocketConfig config = new WebSocketConfig(
                Mockito.mock(com.feige.web.ws.ChatWebSocketHandler.class),
                Mockito.mock(com.feige.web.ws.RemindWebSocketHandler.class),
                Mockito.mock(com.feige.web.security.JwtHandshakeInterceptor.class));
        ReflectionTestUtils.setField(config, "activeProfile", "dev");
        WebSocketHandlerRegistry registry = Mockito.mock(WebSocketHandlerRegistry.class);
        WebSocketHandlerRegistration chat = Mockito.mock(WebSocketHandlerRegistration.class);
        WebSocketHandlerRegistration remind = Mockito.mock(WebSocketHandlerRegistration.class);
        when(registry.addHandler(any(WebSocketHandler.class), eq("/ws/chat"))).thenReturn(chat);
        when(registry.addHandler(any(WebSocketHandler.class), eq("/ws/remind"))).thenReturn(remind);
        when(chat.addInterceptors(any())).thenReturn(chat);
        when(remind.addInterceptors(any())).thenReturn(remind);
        when(chat.setAllowedOriginPatterns(any(String[].class))).thenReturn(chat);
        when(remind.setAllowedOriginPatterns(any(String[].class))).thenReturn(remind);

        config.registerWebSocketHandlers(registry);

        verify(registry).addHandler(any(WebSocketHandler.class), eq("/ws/chat"));
        verify(registry).addHandler(any(WebSocketHandler.class), eq("/ws/remind"));
        verify(chat).setAllowedOriginPatterns(
                "https://*.feige-campus.com", "https://feige-campus.com",
                "http://localhost:*", "http://127.0.0.1:*");
        verify(remind).setAllowedOriginPatterns(
                "https://*.feige-campus.com", "https://feige-campus.com",
                "http://localhost:*", "http://127.0.0.1:*");
    }

    @Test
    void mybatisPlusConfigBuildsTenantPaginationAndOptimisticLockInterceptors() {
        MybatisPlusConfig config = new MybatisPlusConfig();
        MybatisPlusInterceptor interceptor = config.mybatisPlusInterceptor();
        assertEquals(3, interceptor.getInterceptors().size());
        TenantLineHandler tenant = ((TenantLineInnerInterceptor) interceptor.getInterceptors().get(0)).getTenantLineHandler();
        assertEquals("school_id", tenant.getTenantIdColumn());
        assertTrue(tenant.ignoreTable("bbs_user"));
        assertFalse(tenant.ignoreTable("bbs_content"));
        try (org.mockito.MockedStatic<SecurityUtils> security = Mockito.mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentSchoolId).thenReturn(12L);
            assertEquals("12", tenant.getTenantId().toString());
            security.when(SecurityUtils::getCurrentSchoolId).thenReturn(null);
            assertEquals("0", tenant.getTenantId().toString());
        }

        assertNotNull(config.metaObjectHandler());
    }
}
