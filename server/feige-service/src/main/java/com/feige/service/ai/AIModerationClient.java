package com.feige.service.ai;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.*;

/**
 * AI 审核客户端 — 调用外部 AI API 进行内容审核
 * <p>
 * 支持的审核维度:
 * 1. 文本分类 (涉政/涉黄/广告/辱骂)
 * 2. 命名实体识别 (敏感人物/地点)
 * 3. 意图识别
 * </p>
 */
@Slf4j
@Component
public class AIModerationClient {

    @Value("${ai.moderation.api-url:https://api.coze.cn/v1/moderation}")
    private String apiUrl;

    @Value("${ai.moderation.api-key:}")
    private String apiKey;

    @Value("${ai.moderation.enabled:false}")
    private boolean enabled;

    // BUG-6 修复: 不再注入共享 RestTemplate（feige-web RabbitMQConfig 中定义、未配置任何超时，
    // 外部 AI 审核 API 挂起时会永久阻塞 MQ 消费者线程，2 次即耗尽全部并发消费者）。
    // 改为持有带连接/读取超时的专用实例；不注册为 Bean，避免影响
    // WeChatSubscribeServiceImpl/WeChatController 等按类型注入共享实例的调用方。
    // 测试可通过反射向本字段注入 mock。
    private volatile RestTemplate restTemplate;

    /**
     * 获取RestTemplate实例 — 默认为带超时的专用实例
     */
    private RestTemplate getRestTemplate() {
        RestTemplate rt = restTemplate;
        if (rt == null) {
            // 懒创建: 连接 5s / 读取 10s，确保审核链路不会无限期阻塞
            rt = buildTimeoutRestTemplate();
            restTemplate = rt;
        }
        return rt;
    }

    private static RestTemplate buildTimeoutRestTemplate() {
        org.springframework.http.client.SimpleClientHttpRequestFactory factory =
                new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(10_000);
        return new RestTemplate(factory);
    }

    // 敏感词列表 (降级方案: AI 不可用时使用)
    private static final Set<String> SENSITIVE_WORDS = Set.of(
        "赌博", "色情", "枪支", "毒品", "诈骗", "传销"
    );

    /**
     * 审核内容
     */
    public ModerationResult moderate(String content, String contentType) {
        if (!enabled) {
            // AI 审核未启用, 直接通过
            return ModerationResult.approved();
        }

        try {
            // 调用 AI API
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setBearerAuth(apiKey);

            Map<String, Object> body = new HashMap<>();
            body.put("content", content);
            body.put("type", contentType);

            HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);
            ResponseEntity<Map<String, Object>> response = getRestTemplate().exchange(
                    apiUrl,
                    HttpMethod.POST,
                    request,
                    new ParameterizedTypeReference<Map<String, Object>>() {});

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                Map<String, Object> body2 = response.getBody();
                String decision = String.valueOf(body2.getOrDefault("decision", "APPROVED"));
                String reason = String.valueOf(body2.getOrDefault("reason", ""));
                Object confidenceObj = body2.getOrDefault("confidence", 0.99);
                Double confidence = confidenceObj instanceof Number ? ((Number) confidenceObj).doubleValue() : 0.99;
                Object categoriesObj = body2.getOrDefault("categories", Collections.emptyList());
                String[] categories = categoriesObj instanceof List
                    ? ((List<?>) categoriesObj).stream()
                        .map(String::valueOf)
                        .toArray(String[]::new)
                    : new String[0];

                // Bug修复: Decision.valueOf 可能抛 IllegalArgumentException, 做安全转换
                ModerationResult.Decision enumDecision;
                try {
                    enumDecision = ModerationResult.Decision.valueOf(decision.toUpperCase());
                } catch (IllegalArgumentException ex) {
                    log.warn("AI 返回未知决策值: {}, 默认为 NEED_REVIEW", decision);
                    enumDecision = ModerationResult.Decision.NEED_REVIEW;
                }

                return ModerationResult.builder()
                    .decision(enumDecision)
                    .reason(reason)
                    .confidence(confidence)
                    .categories(categories)
                    .build();
            }
        } catch (Exception e) {
            log.warn("AI API 调用失败, 降级到敏感词匹配: {}", e.getMessage());
        }

        // 降级: 简单敏感词匹配
        return fallbackModeration(content);
    }

    /**
     * 降级方案: 基于敏感词列表的简单匹配
     */
    private ModerationResult fallbackModeration(String content) {
        // 历史问题修复: content 为 null 时直接返回通过，避免 NPE
        if (content == null || content.isEmpty()) {
            return ModerationResult.approved();
        }
        String lowerContent = content.toLowerCase();
        for (String word : SENSITIVE_WORDS) {
            if (lowerContent.contains(word)) {
                return ModerationResult.rejected("内容包含敏感词: " + word, "sensitive_word");
            }
        }
        return ModerationResult.approved();
    }
}
