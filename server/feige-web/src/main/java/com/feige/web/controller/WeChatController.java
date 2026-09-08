package com.feige.web.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.content.service.ContentSecurityService;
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
    // P0-5: 图片机审回调
    private final ContentSecurityService contentSecurityService;
    private final ObjectMapper objectMapper;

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

    // ============ P0-5: 微信消息推送（内容安全 mediaCheckAsync 回调） ============

    /**
     * 服务器配置验证 — 微信后台"消息推送"URL 校验（GET echostr）
     * 注意：此接口必须匿名可访问（需在安全配置中放行 /v1/wx/push）
     */
    @Operation(summary = "微信消息推送验证")
    @com.feige.web.security.PublicApi
    @GetMapping("/push")
    public String verifyPush(@RequestParam(required = false) String signature,
                             @RequestParam(required = false) String timestamp,
                             @RequestParam(required = false) String nonce,
                             @RequestParam(required = false) String echostr) {
        if (!verifyWxSignature(signature, timestamp, nonce)) {
            return "fail";
        }
        return echostr != null ? echostr : "fail";
    }

    /**
     * 微信消息推送回调 — 处理 wxa_media_check 事件（图片机审结果）
     * 运维前提：小程序后台开启"消息推送"，URL 填 /v1/wx/push，Token 与 wechat.push.token 一致
     * BUG-2(P1)修复: POST 推送此前不验签（GET 验证口有校验而 POST 无），
     * 该端点 @PublicApi 匿名可达，攻击者可凭 trace_id（Redis 7 天有效窗口）伪造
     * wxa_media_check 结果定向下架他人帖子/放行违规图片。
     * 现与 GET 验证口共用 verifyWxSignature（sha1(sort(token,timestamp,nonce))），
     * 兼容 msg_signature 与 signature 两种参数名；验签失败返回 "fail" 拒绝处理。
     */
    @Operation(summary = "微信消息推送回调")
    @com.feige.web.security.PublicApi
    @PostMapping("/push")
    public String onPush(@RequestParam(required = false) String msgSignature,
                         @RequestParam(required = false) String signature,
                         @RequestParam(required = false) String timestamp,
                         @RequestParam(required = false) String nonce,
                         @RequestBody(required = false) String body) {
        if (!verifyWxSignature(msgSignature != null ? msgSignature : signature, timestamp, nonce)) {
            log.warn("微信推送POST验签失败: timestamp={}, nonce={}", timestamp, nonce);
            return "fail";
        }
        if (body == null || body.isBlank()) {
            return "success";
        }
        try {
            JsonNode json = objectMapper.readTree(body);
            String event = json.path("Event").asText(json.path("event").asText(""));
            if ("wxa_media_check".equals(event)) {
                String traceId = json.path("trace_id").asText("");
                String suggest = "";
                int label = 0;
                JsonNode detail = json.path("detail");
                if (detail.isArray() && detail.size() > 0) {
                    suggest = detail.get(0).path("suggest").asText("");
                    label = detail.get(0).path("label").asInt();
                }
                dispatchImageAuditResult(traceId, suggest, label);
            }
        } catch (Exception jsonEx) {
            // 兼容 XML 推送格式（控制台未选 JSON 时）
            handleXmlPush(body);
        }
        // 微信约定：返回 success 表示已处理，否则会重试推送
        return "success";
    }

    private void handleXmlPush(String body) {
        try {
            if (body.contains("wxa_media_check")) {
                String traceId = extractXmlTag(body, "trace_id");
                String suggest = extractXmlTag(body, "suggest");
                String labelStr = extractXmlTag(body, "label");
                dispatchImageAuditResult(traceId, suggest, parseSafely(labelStr));
            }
        } catch (Exception e) {
            log.error("XML推送回调处理失败: {}", e.getMessage());
        }
    }

    private void dispatchImageAuditResult(String traceId, String suggest, int label) {
        String contentId = resolveContentId(traceId);
        if (contentId == null) {
            log.warn("图片审核回调无trace映射: traceId={}", traceId);
            return;
        }
        boolean passed = !"risky".equals(suggest);
        contentSecurityService.handleImageCallback(contentId, "content", passed, suggest + (label > 0 ? ":" + label : ""));
    }

    private String resolveContentId(String traceId) {
        if (traceId == null || traceId.isEmpty()) {
            return null;
        }
        String mapping = redisTemplate.opsForValue().get("feige:audit:trace:" + traceId);
        if (mapping == null) {
            return null;
        }
        int sep = mapping.indexOf('|');
        return sep > 0 ? mapping.substring(0, sep) : mapping;
    }

    private boolean verifyWxSignature(String signature, String timestamp, String nonce) {
        String token = weChatProperties.getPush().getToken();
        if (token == null || token.isEmpty() || signature == null) {
            log.warn("微信推送Token未配置或校验参数缺失");
            return false;
        }
        // SHA-1 为微信"服务器配置"签名校验协议固定算法（sha1(sort(token,timestamp,nonce))），
        // 协议兼容性要求，不可替换为 SHA-256；此处仅用于校验微信平台请求，非密码存储场景
        String[] parts = {token, timestamp == null ? "" : timestamp, nonce == null ? "" : nonce};
        java.util.Arrays.sort(parts);
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(String.join("", parts).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString().equalsIgnoreCase(signature);
        } catch (Exception e) {
            log.error("微信推送签名计算失败: {}", e.getMessage());
            return false;
        }
    }

    private int parseSafely(String value) {
        try {
            return Integer.parseInt(value);
        } catch (Exception e) {
            return 0;
        }
    }

    private String extractXmlTag(String xml, String tag) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("<" + tag + ">(?:<!\\[CDATA\\[)?([^<]*?)(?:\\]\\]>)?</" + tag + ">")
                .matcher(xml);
        return matcher.find() ? matcher.group(1) : "";
    }
}
