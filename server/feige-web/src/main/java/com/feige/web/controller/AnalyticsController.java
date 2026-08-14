package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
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

    private static final String ANALYTICS_KEY = "analytics:events";
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    @Operation(summary = "批量上报埋点事件")
    @PostMapping("/track")
    public CommonResult<Void> track(@RequestBody Map<String, Object> payload) {
        try {
            Object eventsObj = payload.get("events");
            if (eventsObj instanceof List<?> events) {
                String timestamp = LocalDateTime.now().format(FORMATTER);
                for (Object event : events) {
                    if (event instanceof Map<?, ?> eventMap) {
                        String eventJson = eventMap.toString();
                        // 写入 Redis List，按日期分 key
                        String dailyKey = ANALYTICS_KEY + ":" + timestamp.substring(0, 8);
                        redisTemplate.opsForList().rightPush(dailyKey, eventJson);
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
    public CommonResult<Void> trackSingle(@RequestBody Map<String, Object> event) {
        try {
            String timestamp = LocalDateTime.now().format(FORMATTER);
            String dailyKey = ANALYTICS_KEY + ":" + timestamp.substring(0, 8);
            redisTemplate.opsForList().rightPush(dailyKey, event.toString());
        } catch (Exception e) {
            log.warn("埋点数据写入失败: {}", e.getMessage());
        }
        return CommonResult.ok();
    }
}
