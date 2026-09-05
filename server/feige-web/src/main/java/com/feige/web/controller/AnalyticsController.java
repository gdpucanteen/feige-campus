package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * 埋点数据控制器 — 接收前端上报的用户行为数据
 * 数据写入 Redis，后续可异步同步到数据库或分析平台
 */
@Slf4j
@RestController
@RequestMapping("/v1/analytics")
@RequiredArgsConstructor
@Tag(name = "数据埋点", description = "用户行为数据采集")
public class AnalyticsController {

    private final StringRedisTemplate redisTemplate;

    /** Jackson keeps persisted events machine-readable and escapes user data safely. */
    @Autowired(required = false)
    private ObjectMapper objectMapper = JsonMapper.builder().build();

    private static final String ANALYTICS_KEY = "analytics:events";
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    // SEC-ANALYTICS-01修复: 限制单条事件最大长度，防止超大 payload 填满 Redis
    private static final int MAX_EVENT_LENGTH = 2048;
    // SEC-ANALYTICS-01修复: 限制批量事件最大数量
    private static final int MAX_EVENTS_PER_BATCH = 50;

    @Operation(summary = "批量上报埋点事件")
    @PostMapping("/track")
    // SEC-ANALYTICS-02修复: 添加限流注解
    @RateLimit(key = "user", limit = 30, window = 60, name = "analytics-track")
    public CommonResult<Void> track(@RequestBody Map<String, Object> payload, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        try {
            Object eventsObj = payload.get("events");
            if (eventsObj instanceof List<?> events) {
                // SEC-ANALYTICS-01修复: 限制批量事件数量
                if (events.size() > MAX_EVENTS_PER_BATCH) {
                    return CommonResult.fail(400, "单次批量上报事件数不能超过 " + MAX_EVENTS_PER_BATCH);
                }
                String timestamp = LocalDateTime.now().format(FORMATTER);
                for (Object event : events) {
                    if (event instanceof Map<?, ?> eventMap) {
                        // SEC修复: 注入 userId 到事件中，便于按用户分析
                        Map<String, Object> eventPayload = new java.util.HashMap<>();
                        eventMap.forEach((key, value) -> eventPayload.put(String.valueOf(key), value));
                        eventPayload.put("userId", userId);
                        String eventJson = objectMapper.writeValueAsString(eventPayload);
                        // SEC-ANALYTICS-01修复: 限制单条事件长度
                        if (eventJson.length() > MAX_EVENT_LENGTH) {
                            log.warn("埋点事件过长，跳过: length={}", eventJson.length());
                            continue;
                        }
                        // 写入 Redis List，按日期分 key
                        String dailyKey = ANALYTICS_KEY + ":" + timestamp.substring(0, 8);
                        redisTemplate.opsForList().rightPush(dailyKey, eventJson);
                        // SEC-ANALYTICS-01修复: 设置 daily key 的 TTL，7天后自动过期
                        redisTemplate.expire(dailyKey, java.time.Duration.ofDays(7));
                    }
                }
            }
        } catch (Exception e) {
            log.warn("埋点数据写入失败: {}", e.getMessage());
        }
        return CommonResult.ok();
    }

    @Operation(summary = "上报单个埋点事件")
    @PostMapping("/track/single")
    // SEC-ANALYTICS-02修复: 添加限流注解
    @RateLimit(key = "user", limit = 60, window = 60, name = "analytics-track-single")
    public CommonResult<Void> trackSingle(@RequestBody Map<String, Object> event, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        try {
            // SEC修复: 注入 userId 到事件中，便于按用户分析
            Map<String, Object> eventPayload = new java.util.HashMap<>(event);
            eventPayload.put("userId", userId);
            String eventJson = objectMapper.writeValueAsString(eventPayload);
            // SEC-ANALYTICS-01修复: 限制单条事件长度
            if (eventJson.length() > MAX_EVENT_LENGTH) {
                log.warn("埋点事件过长，跳过: length={}", eventJson.length());
                return CommonResult.fail(400, "单条事件数据过大");
            }
            String timestamp = LocalDateTime.now().format(FORMATTER);
            String dailyKey = ANALYTICS_KEY + ":" + timestamp.substring(0, 8);
            redisTemplate.opsForList().rightPush(dailyKey, eventJson);
            // SEC-ANALYTICS-01修复: 设置 daily key 的 TTL，7天后自动过期
            redisTemplate.expire(dailyKey, java.time.Duration.ofDays(7));
        } catch (Exception e) {
            log.warn("埋点数据写入失败: {}", e.getMessage());
        }
        return CommonResult.ok();
    }
}
