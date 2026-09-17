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
                // V3-R1-5修复: 微信错误 JSON 原文只进日志，用户文案固定
                throw new BusinessException(ErrorCode.WECHAT_API_ERROR, "生成小程序码失败，请稍后重试");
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
     * V2复审修复(V2-5): 兼容微信"消息加解密"三种模式 —
     *  明文/兼容模式: signature = sha1(sort(token,timestamp,nonce))，3 参验签；
     *  安全(加密)模式: msg_signature = sha1(sort(token,timestamp,nonce,Encrypt密文)) 4 参验签，
     *    body 为 <xml><Encrypt>...</Encrypt></xml>，需按官方协议 AES-256-CBC 解密
     *    （key=Base64Decode(EncodingAESKey)，iv=key前16字节）后再走原有 dispatch 逻辑。
     *    原实现把加密模式的 msg_signature 当 3 参校验 → 恒 fail，机审回调全丢。
     * 验签失败/解密失败返回 "fail" 拒绝处理（fail-closed）。
     */
    @Operation(summary = "微信消息推送回调")
    @com.feige.web.security.PublicApi
    @PostMapping("/push")
    public String onPush(@RequestParam(required = false) String msgSignature,
                         @RequestParam(required = false) String signature,
                         @RequestParam(required = false) String timestamp,
                         @RequestParam(required = false) String nonce,
                         @RequestBody(required = false) String body) {
        String encrypt = body != null ? extractXmlTag(body, "Encrypt") : null;
        boolean encryptedMode = encrypt != null && !encrypt.isBlank()
                && msgSignature != null && !msgSignature.isBlank();
        if (encryptedMode) {
            if (!verifyWxSignature(msgSignature, timestamp, nonce, encrypt)) {
                log.warn("微信推送POST加密模式验签失败: timestamp={}, nonce={}", timestamp, nonce);
                return "fail";
            }
            String decrypted = decryptWxMessage(encrypt);
            if (decrypted == null) {
                log.warn("微信推送POST加密模式解密失败: timestamp={}, nonce={}", timestamp, nonce);
                return "fail";
            }
            body = decrypted;
        } else if (!verifyWxSignature(signature, timestamp, nonce)) {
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
                // V2复审修复(V2-D2-09): 顶层 result.suggest 与 detail 全部分项共同取最劣建议，
                // 原实现只读 detail[0] 会遗漏后续分项的 risky/review
                String suggest = json.path("result").path("suggest").asText("");
                int label = 0;
                JsonNode detail = json.path("detail");
                if (detail.isArray()) {
                    for (JsonNode item : detail) {
                        suggest = worstSuggest(suggest, item.path("suggest").asText(""));
                        if (label == 0) {
                            label = item.path("label").asInt();
                        }
                    }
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

    /** V2复审修复(V2-D2-09): 多分项建议聚合 — risky > review > pass > ""(未知/缺失不改判) */
    private static String worstSuggest(String a, String b) {
        if ("risky".equals(a) || "risky".equals(b)) {
            return "risky";
        }
        if ("review".equals(a) || "review".equals(b)) {
            return "review";
        }
        if ("pass".equals(a) || "pass".equals(b)) {
            return "pass";
        }
        return a;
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
        // V2复审修复(V2-D2-09): review(疑似违规需人审)不再当作通过 — 与文本链路"review 不放行"
        // 同一口径，risky 拒绝，二者均走既有"下架+举报/人审兜底"路径；
        // suggest 缺失(旧格式/空)保持原有放行语义不变
        boolean passed = !"risky".equals(suggest) && !"review".equals(suggest);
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

    /**
     * 微信消息推送签名校验（sha1(sort(token, ...params))）。
     * 明文/兼容模式: params = {timestamp, nonce}（3 参）；
     * 加密模式(V2复审修复 V2-5): params = {timestamp, nonce, Encrypt密文}（4 参）。
     */
    private boolean verifyWxSignature(String signature, String... params) {
        String token = weChatProperties.getPush().getToken();
        if (token == null || token.isEmpty() || signature == null) {
            log.warn("微信推送Token未配置或校验参数缺失");
            return false;
        }
        // SHA-1 为微信"服务器配置"签名校验协议固定算法（sha1(sort(token,timestamp,nonce[,encrypt]))），
        // 协议兼容性要求，不可替换为 SHA-256；此处仅用于校验微信平台请求，非密码存储场景
        String[] parts = new String[params.length + 1];
        parts[0] = token;
        for (int i = 0; i < params.length; i++) {
            parts[i + 1] = params[i] == null ? "" : params[i];
        }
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

    /**
     * V2复审修复(V2-5): 解密微信加密模式推送密文（官方"消息加解密"协议）。
     * encrypt = Base64( AES-256-CBC( random(16B) + msg_len(4B网络序) + msg + receiveid ) + PKCS7填充 )，
     * key = Base64Decode(EncodingAESKey)（32字节），iv = key 前16字节。
     * 解密成功且 receiveid 与 appId 一致时返回消息明文，否则返回 null（fail-closed）。
     */
    private String decryptWxMessage(String encrypt) {
        String encodingAesKey = weChatProperties.getPush().getEncodingAesKey();
        if (encodingAesKey == null || encodingAesKey.isBlank()) {
            log.warn("收到加密模式推送但未配置 wechat.push.encoding-aes-key，无法解密");
            return null;
        }
        try {
            byte[] aesKey = Base64.getDecoder().decode(encodingAesKey);
            if (aesKey.length != 32) {
                log.warn("wechat.push.encoding-aes-key 非法(解码后须为32字节): actual={}", aesKey.length);
                return null;
            }
            javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE,
                    new javax.crypto.spec.SecretKeySpec(aesKey, "AES"),
                    new javax.crypto.spec.IvParameterSpec(aesKey, 0, 16));
            byte[] decrypted = cipher.doFinal(Base64.getDecoder().decode(encrypt));
            // 去 PKCS7 填充（微信协议按32字节块填充，填充值 1~32）
            int pad = decrypted[decrypted.length - 1] & 0xFF;
            if (pad < 1 || pad > 32 || pad > decrypted.length) {
                log.warn("微信加密推送解密失败: 非法填充长度 {}", pad);
                return null;
            }
            int end = decrypted.length - pad;
            if (end < 20) {
                log.warn("微信加密推送解密失败: 明文过短");
                return null;
            }
            int msgLen = ((decrypted[16] & 0xFF) << 24) | ((decrypted[17] & 0xFF) << 16)
                    | ((decrypted[18] & 0xFF) << 8) | (decrypted[19] & 0xFF);
            if (msgLen < 0 || 20 + msgLen > end) {
                log.warn("微信加密推送解密失败: 消息长度非法 msgLen={}", msgLen);
                return null;
            }
            // receiveid 校验: 小程序推送的 receiveid 为 appId（配置了 wechat.app.id 时强校验）
            String appId = weChatProperties.getApp().getId();
            if (appId != null && !appId.isBlank() && end > 20 + msgLen) {
                String receiveid = new String(decrypted, 20 + msgLen, end - (20 + msgLen),
                        java.nio.charset.StandardCharsets.UTF_8);
                if (!appId.equals(receiveid)) {
                    log.warn("微信加密推送receiveid与appId不一致: expected={}, actual={}", appId, receiveid);
                    return null;
                }
            }
            return new String(decrypted, 20, msgLen, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("微信加密推送解密异常: {}", e.getMessage());
            return null;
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
