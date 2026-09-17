package com.feige.service.domain.social.service.impl;

import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.social.entity.SubscriptionLog;
import com.feige.service.domain.social.mapper.SubscriptionLogMapper;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 微信订阅消息服务实现
 * 任务 #1: 迁移云函数 sendRemind + sendFinishRemind
 * 
 * 模板ID映射:
 * kind=1 → 订单通知
 * kind=5 → 订单内容通知
 * kind=7 → 评论通知(降级链: wechat.subscribe.template.comment → comment-2 → comment-3，未配置项自动剔除)
 * kind=8 → 用户互动通知
 * kind=9 → 活动通知
 * kind=10 → 通用通知
 * 
 * 修复:
 * 1. 补全 SubscriptionLog 日志记录（旧实现完全未写日志表）
 * 2. 补全 sendFinishRemind 方法（旧实现缺失）
 * 3. kind=7 降级链模板ID使用真实值替代占位符
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WeChatSubscribeServiceImpl implements WeChatSubscribeService {

    private final WeChatProperties weChatProperties;
    private final StringRedisTemplate redisTemplate;
    private final SubscriptionLogMapper subscriptionLogMapper;
    // INFRA-055修复: 注入共享 RestTemplate Bean, 不再 new RestTemplate()
    private final RestTemplate restTemplate;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    private static final String ACCESS_TOKEN_CACHE_KEY = "wechat:access_token";
    private static final Duration ACCESS_TOKEN_TTL = Duration.ofMinutes(110); // 微信token有效期2h，缓存110分钟

    /** INFRA-059修复: 模板ID从配置读取, 不再硬编码 */
    @Value("${wechat.subscribe.template.order:-qXhicNBGxP1TdCxPXRdjkJMqoKwhPQ1GQ-_pKfwirc}")
    private String templateIdOrder;
    @Value("${wechat.subscribe.template.order-content:9NY3ogiBc6oYWPo7gNrSst7YQPiZho6LumT4Lq39a2w}")
    private String templateIdOrderContent;
    @Value("${wechat.subscribe.template.comment:686HoQfgbXxWJmsA4GleSKUydD_ipuBGZt6UKyH15rM}")
    private String templateIdComment;
    // BUG-11修复: 补充kind=7评论通知的两个降级模板配置字段
    // 原实现把同一个templateIdComment重复放3遍，主模板失败时对同一失败模板重试3次后放弃，降级链完全失效
    // 未配置(默认空串)时降级链自动退化为仅主模板单次尝试，不再空转重试
    @Value("${wechat.subscribe.template.comment-2:}")
    private String templateIdComment2;
    @Value("${wechat.subscribe.template.comment-3:}")
    private String templateIdComment3;
    @Value("${wechat.subscribe.template.interaction:MnpqAhLRnormOZDiMB5eQ40Rgq38tYrpCThXwqruChw}")
    private String templateIdInteraction;
    @Value("${wechat.subscribe.template.activity:5hVWMWf7q3cCrc9N5_zQPksFR09KupnCwm6a0HRn9og}")
    private String templateIdActivity;
    @Value("${wechat.subscribe.template.common:_kzu6xFZh52bNX7EyWBPjIpuocsOF9H3NLmxkQ5W9A8}")
    private String templateIdCommon;
    @Value("${wechat.subscribe.template.finish-remind:qKU3vN8oOr8sYte2RgDAtpXJJicnIL6R0d9O9_Hvi24}")
    private String templateIdFinishRemind;

    @Override
    public boolean sendSubscribeMessage(String userId, int kind, Map<String, String> data) {
        // INFRA-059修复: 从配置读取模板ID
        String[] templateIds = getTemplateIds(kind);
        if (templateIds == null || templateIds.length == 0) {
            log.warn("未知消息类型: kind={}", kind);
            return false;
        }
        // 防御: data 为 null 时使用空Map
        if (data == null) {
            data = java.util.Collections.emptyMap();
        }

        String accessToken = getAccessToken();
        if (accessToken == null) {
            log.error("获取access_token失败，无法发送订阅消息: userId={}, kind={}", userId, kind);
            logSubscription(userId, String.valueOf(kind), kind, data.toString(), -1);
            return false;
        }

        // 尝试发送，kind=7 支持三模板降级链
        for (String templateId : templateIds) {
            int resultCode = trySend(accessToken, userId, templateId, data);
            if (resultCode == 0) {
                logSubscription(userId, templateId, kind, data.toString(), 0);
                return true;
            }
            log.warn("模板发送失败(errCode={})，尝试下一个: userId={}, templateId={}", resultCode, userId, templateId);
        }

        log.error("所有模板发送失败: userId={}, kind={}", userId, kind);
        logSubscription(userId, templateIds[0], kind, data.toString(), -1);
        return false;
    }

    /**
     * INFRA-059修复: 根据kind从配置字段获取模板ID数组
     * BUG-11修复: kind=7降级链改为 comment → comment-2 → comment-3 三个不同模板(可配置)，
     * 空配置项自动剔除，不再对同一失败模板重复尝试3次
     */
    private String[] getTemplateIds(int kind) {
        return switch (kind) {
            case 1 -> new String[]{templateIdOrder};
            case 5 -> new String[]{templateIdOrderContent};
            case 7 -> buildFallbackChain(templateIdComment, templateIdComment2, templateIdComment3);
            case 8 -> new String[]{templateIdInteraction};
            case 9 -> new String[]{templateIdActivity};
            case 10 -> new String[]{templateIdCommon};
            default -> null;
        };
    }

    /**
     * BUG-11修复: 构建降级模板链，剔除空白配置项
     */
    private String[] buildFallbackChain(String... templateIds) {
        return java.util.Arrays.stream(templateIds)
                .filter(id -> id != null && !id.isBlank())
                .toArray(String[]::new);
    }

    @Override
    public boolean sendFinishRemind(String publisherId, String orderContent, String remind, String nowTime) {
        String accessToken = getAccessToken();
        if (accessToken == null) {
            log.error("获取access_token失败，无法发送完成提醒: publisherId={}", publisherId);
            logSubscription(publisherId, templateIdFinishRemind, -1, orderContent, -1);
            return false;
        }

        try {
            String url = "https://api.weixin.qq.com/cgi-bin/message/subscribe/send?access_token=" + accessToken;

            Map<String, Object> body = new HashMap<>();
            body.put("touser", publisherId);
            body.put("template_id", templateIdFinishRemind);
            body.put("page", "pages/index/index");
            body.put("lang", "zh_CN");
            body.put("miniprogramState", "formal");

            // 完成提醒数据格式: thing1, phrase2, date10
            // 修复: Map.of() 不允许 null 值，改用 valueMap() 辅助方法
            Map<String, Object> dataMap = new HashMap<>();
            dataMap.put("thing1", valueMap(orderContent));
            dataMap.put("phrase2", valueMap(remind));
            dataMap.put("date10", valueMap(nowTime));
            body.put("data", dataMap);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);

            Map<String, Object> response = restTemplate.exchange(url, HttpMethod.POST, entity,
                    new ParameterizedTypeReference<Map<String, Object>>() {}).getBody();

            int resultCode = extractErrCode(response);
            if (resultCode == 0) {
                log.info("完成提醒发送成功: publisherId={}", publisherId);
                logSubscription(publisherId, templateIdFinishRemind, -1, orderContent, 0);
                return true;
            }
            log.warn("完成提醒发送失败: response={}", response);
            logSubscription(publisherId, templateIdFinishRemind, -1, orderContent, resultCode);
            return false;
        } catch (Exception e) {
            log.error("完成提醒发送异常: publisherId={}, err={}", publisherId, e.getMessage());
            logSubscription(publisherId, templateIdFinishRemind, -1, orderContent, -1);
            return false;
        }
    }

    /**
     * 尝试发送单条订阅消息，返回微信errCode
     */
    private int trySend(String accessToken, String userId, String templateId, Map<String, String> data) {
        try {
            String url = "https://api.weixin.qq.com/cgi-bin/message/subscribe/send?access_token=" + accessToken;

            Map<String, Object> body = new HashMap<>();
            body.put("touser", userId);
            body.put("template_id", templateId);
            body.put("page", "pages/index/index");
            body.put("lang", "zh_CN");
            body.put("miniprogramState", "formal");

            // 转换数据格式: {key: {value: "xxx"}}
            // 修复: Map.of() 不允许 null 值，改用 valueMap() 辅助方法
            Map<String, Object> dataMap = new HashMap<>();
            data.forEach((k, v) -> dataMap.put(k, valueMap(v)));
            body.put("data", dataMap);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);

            Map<String, Object> response = restTemplate.exchange(url, HttpMethod.POST, entity,
                    new ParameterizedTypeReference<Map<String, Object>>() {}).getBody();

            int errCode = extractErrCode(response);
            if (errCode == 0) {
                log.info("订阅消息发送成功: userId={}, templateId={}", userId, templateId);
            }
            return errCode;
        } catch (Exception e) {
            log.error("订阅消息发送异常: userId={}, templateId={}, err={}", userId, templateId, e.getMessage());
            return -1;
        }
    }

    private int extractErrCode(Map<String, Object> response) {
        if (response == null) return -1;
        Object errcode = response.get("errcode");
        if (errcode instanceof Integer) return (Integer) errcode;
        if (errcode instanceof Number) return ((Number) errcode).intValue();
        if (errcode instanceof String) {
            try { return Integer.parseInt((String) errcode); } catch (NumberFormatException e) { return -1; }
        }
        return -1;
    }

    /**
     * 记录订阅消息发送日志到数据库
     */
    private void logSubscription(String userId, String templateId, int messageKind, String content, int resultCode) {
        try {
            SubscriptionLog logEntry = new SubscriptionLog()
                    .setUserId(userId)
                    .setTemplateId(templateId)
                    .setMessageKind(messageKind)
                    .setContent(content != null && content.length() > 500 ? content.substring(0, 500) : content)
                    .setResultCode(resultCode)
                    .setCreateTime(LocalDateTime.now());
            subscriptionLogMapper.insert(logEntry);
        } catch (Exception e) {
            log.warn("写入订阅日志失败(不影响主流程): {}", e.getMessage());
        }
    }

    @Override
    public String getAccessToken() {
        // 先从缓存获取
        String cached = redisTemplate.opsForValue().get(ACCESS_TOKEN_CACHE_KEY);
        if (cached != null) {
            return cached;
        }

        // 调用微信API获取
        try {
            String url = String.format(
                "https://api.weixin.qq.com/cgi-bin/token?grant_type=client_credential&appid=%s&secret=%s",
                weChatProperties.getApp().getId(),
                weChatProperties.getApp().getSecret());

            Map<String, Object> response = restTemplate.exchange(url, HttpMethod.GET, null,
                    new ParameterizedTypeReference<Map<String, Object>>() {}).getBody();

            if (response != null && response.containsKey("access_token")) {
                String token = (String) response.get("access_token");
                redisTemplate.opsForValue().set(ACCESS_TOKEN_CACHE_KEY, token, ACCESS_TOKEN_TTL);
                log.info("微信access_token获取成功");
                return token;
            }
            // A4(可观测性审计)修复: 全量响应可能含 access_token，只输出 errcode/errmsg 摘要
            log.error("获取微信access_token失败: errcode={}, errmsg={}",
                    response != null ? response.get("errcode") : "empty-response",
                    response != null ? response.get("errmsg") : null);
            return null;
        } catch (Exception e) {
            log.error("获取微信access_token异常: {}", e.getMessage(), e);
            return null;
        }
    }

    @Override
    public void recordSubscription(String userId, int count) {
        String key = "wechat:subscription_count:" + userId;
        redisTemplate.opsForValue().increment(key, count);
    }

    /**
     * 查询用户订阅消息剩余次数
     * 从 Redis 缓存中读取用户剩余订阅次数, 并尝试通过微信API获取配额
     */
    @Override
    public int getSubscriptionQuota(String userId, String templateId) {
        // 从 Redis 获取用户记录的订阅次数
        String key = "wechat:subscription_count:" + userId;
        String countStr = redisTemplate.opsForValue().get(key);
        int remaining = countStr != null ? Integer.parseInt(countStr) : 0;

        // 尝试通过微信API获取模板配额
        try {
            String accessToken = getAccessToken();
            if (accessToken != null) {
                String url = "https://api.weixin.qq.com/cgi-bin/message/subscribe/get_category?access_token=" + accessToken;
                ResponseEntity<Map<String, Object>> resp = restTemplate.exchange(
                        url,
                        org.springframework.http.HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<Map<String, Object>>() {});
                Map<String, Object> response = resp.getBody();
                if (response != null && Integer.valueOf(0).equals(response.get("errcode"))) {
                    // 使用 objectMapper.convertValue 实现类型安全的反序列化
                    List<Map<String, Object>> categoryList = objectMapper.convertValue(
                            response.get("category_list"),
                            new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, Object>>>() {});
                    if (categoryList != null) {
                        for (Map<String, Object> category : categoryList) {
                            Object quotaObj = category.get("quota");
                            if (quotaObj instanceof Number) {
                                int quota = ((Number) quotaObj).intValue();
                                log.debug("微信订阅模板配额: userId={}, quota={}", userId, quota);
                                return Math.max(remaining, quota);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("查询微信订阅配额失败, 降级返回本地计数: userId={}, err={}", userId, e.getMessage());
        }
        return remaining;
    }

    /**
     * 构建微信模板数据的 value 包装对象
     * 修复: Map.of() 不允许 null 值，用 HashMap 替代并转为空字符串
     */
    private Map<String, Object> valueMap(String value) {
        Map<String, Object> m = new HashMap<>();
        m.put("value", value != null ? value : "");
        return m;
    }
}
