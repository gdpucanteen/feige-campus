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

    /**
     * T7.1: 小程序码落地页白名单 — 路径与 app.config.ts 注册逐一核对
     * 修复前: pages/content/detail 等三条路径全部不匹配真实页面，导致扫码静默降级到首页
     * T7.3修复: 新增 package_rating/pages/object-detail/index（评分对象详情页），
     *           share-poster 海报页的 wxacode 需指向此页
     */
    static final java.util.Set<String> ALLOWED_WXACODE_PAGES = java.util.Set.of(
            "pages/index/index",
            "pages/content-detail/index",
            "package_trade/pages/secondhand/detail",
            "package_errand/pages/errand-detail/index",
            "package_rating/pages/object-detail/index"
    );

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
        
        // T7.1修复: page参数白名单校验，防止任意页面跳转
        // 白名单路径与 app.config.ts 注册路径逐一核对，确保扫码直达对应落地页
        if (!ALLOWED_WXACODE_PAGES.contains(page)) {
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
            // B1修复: 使用语义正确的错误码
            throw new BusinessException(ErrorCode.WECHAT_API_ERROR, "获取微信access_token失败");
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
                String errorJson = imageBytes != null ? new String(imageBytes, java.nio.charset.StandardCharsets.UTF_8) : "unknown error";
                log.error("微信小程序码API返回错误: scene={}, response={}", scene, errorJson);
                throw new BusinessException(ErrorCode.WECHAT_API_ERROR, "生成小程序码失败: " + errorJson);
            }

            if (imageBytes != null && imageBytes.length > 0) {
                // 缓存24小时
                String base64 = Base64.getEncoder().encodeToString(imageBytes);
                redisTemplate.opsForValue().set(cacheKey, base64, Duration.ofHours(24));

                response.setContentType("image/png");
                response.getOutputStream().write(imageBytes);
                response.getOutputStream().flush();
            } else {
                throw new BusinessException(ErrorCode.WECHAT_API_ERROR, "生成小程序码失败: 返回数据为空");
            }
        } catch (BusinessException e) {
            // 已知业务异常直接抛出，保留原始错误信息（如微信API返回的具体错误）
            throw e;
        } catch (Exception e) {
            log.error("生成小程序码失败: scene={}, err={}", scene, e.getMessage(), e);
            throw new BusinessException(ErrorCode.WECHAT_API_ERROR, "生成小程序码失败");
        }
    }

    @Operation(summary = "记录用户订阅授权")
    @PostMapping("/subscribe/record")
    @RateLimit(key = "user", limit = 10, window = 60, name = "wx-subscribe-record")
    public CommonResult<Void> recordSubscription(@RequestParam int count, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        weChatSubscribeService.recordSubscription(userId, count);
        return CommonResult.ok();
    }
}
