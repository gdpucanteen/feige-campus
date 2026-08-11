package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/**
 * 微信功能控制器
 * 任务 #2: 小程序码生成
 */
@Slf4j
@RestController
@RequestMapping("/v1/wx")
@RequiredArgsConstructor
@Tag(name = "微信功能", description = "小程序码/订阅消息")
public class WeChatController {

    private final WeChatProperties weChatProperties;
    private final WeChatSubscribeService weChatSubscribeService;
    private final StringRedisTemplate redisTemplate;
    // INFRA-056修复: 注入共享 RestTemplate Bean, 不再 new RestTemplate()
    private final RestTemplate restTemplate;

    @Operation(summary = "生成小程序码")
    @GetMapping("/wxacode")
    @RateLimit(key = "user", limit = 10, window = 60, name = "wx-wxacode")
    public void getWxacode(
            @RequestParam String scene,
            @RequestParam(defaultValue = "pages/index/index") String page,
            @RequestParam(defaultValue = "430") int width,
            HttpServletResponse response) {
        // Bug修复: scene参数长度校验，防止过长的scene导致请求失败
        if (scene == null || scene.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "scene参数不能为空");
        }
        if (scene.length() > 32) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "scene参数长度不能超过32字符");
        }
        
        // Bug修复: page参数白名单校验，防止任意页面跳转
        java.util.Set<String> allowedPages = java.util.Set.of(
                "pages/index/index",
                "pages/content/detail",
                "pages/secondhand/detail",
                "pages/errand/detail"
        );
        if (!allowedPages.contains(page)) {
            page = "pages/index/index"; // 默认首页
        }

        // 缓存key: scene + page 组合 (用 | 分隔，防止 scene/page 含冒号导致键冲突)
        String cacheKey = "wx:wxacode:" + scene + "|" + page;
        String cached = redisTemplate.opsForValue().get(cacheKey);

        if (cached != null) {
            // 返回缓存的base64图片
            try {
                byte[] imageBytes = Base64.getDecoder().decode(cached);
                response.setContentType("image/png");
                response.getOutputStream().write(imageBytes);
                response.getOutputStream().flush();
                return;
            } catch (Exception e) {
                log.warn("小程序码缓存读取失败，重新生成: {}", e.getMessage());
            }
        }

        String accessToken = weChatSubscribeService.getAccessToken();
        if (accessToken == null) {
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "获取微信access_token失败");
        }

        try {
            String url = "https://api.weixin.qq.com/wxa/getwxacodeunlimit?access_token=" + accessToken;

            Map<String, Object> body = Map.of(
                "scene", scene,
                "page", page,
                "width", width,
                "check_path", false
            );

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);

            ResponseEntity<byte[]> resp = restTemplate.postForEntity(url, entity, byte[].class);
            byte[] imageBytes = resp.getBody();

            // 修复: 微信API错误时返回JSON而非图片二进制，需要根据Content-Type区分
            String contentType = resp.getHeaders().getContentType() != null
                    ? resp.getHeaders().getContentType().toString() : "";
            if (contentType.contains("application/json")) {
                // 微信返回了错误JSON，不应缓存或作为图片输出
                String errorJson = imageBytes != null ? new String(imageBytes) : "unknown error";
                log.error("微信小程序码API返回错误: scene={}, response={}", scene, errorJson);
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "生成小程序码失败: " + errorJson);
            }

            if (imageBytes != null && imageBytes.length > 0) {
                // 缓存24小时
                String base64 = Base64.getEncoder().encodeToString(imageBytes);
                redisTemplate.opsForValue().set(cacheKey, base64, Duration.ofHours(24));

                response.setContentType("image/png");
                response.getOutputStream().write(imageBytes);
                response.getOutputStream().flush();
            } else {
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "生成小程序码失败: 返回数据为空");
            }
        } catch (BusinessException e) {
            // 已知业务异常直接抛出，保留原始错误信息（如微信API返回的具体错误）
            throw e;
        } catch (Exception e) {
            log.error("生成小程序码失败: scene={}, err={}", scene, e.getMessage(), e);
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "生成小程序码失败");
        }
    }

    @Operation(summary = "记录用户订阅授权")
    @PostMapping("/subscribe/record")
    public CommonResult<Void> recordSubscription(@RequestParam int count, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        weChatSubscribeService.recordSubscription(userId, count);
        return CommonResult.ok();
    }
}
