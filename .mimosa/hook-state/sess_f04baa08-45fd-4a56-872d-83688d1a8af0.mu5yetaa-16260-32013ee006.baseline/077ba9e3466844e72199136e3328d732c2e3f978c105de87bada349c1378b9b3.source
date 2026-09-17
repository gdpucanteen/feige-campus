package com.feige.service.domain.content.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.feige.service.config.WeChatProperties;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 微信内容安全审核服务
 *
 * 接入微信小程序内容安全API:
 * - msgSecCheck: 文本内容审核
 * - imgSecCheck: 图片内容审核
 *
 * 文档: https://developers.weixin.qq.com/miniprogram/dev/OpenApiDoc/sec-center/sec-check/msgSecCheck.html
 */
@Slf4j
@Service
public class WeChatContentModerationService {

    private final WeChatProperties weChatProperties;
    // INFRA-057修复: 注入Spring管理的ObjectMapper Bean, 不再new ObjectMapper()
    private final ObjectMapper objectMapper;
    // INFRA-057修复: 注入共享OkHttpClient Bean, 不再每次new OkHttpClient.Builder()
    private final OkHttpClient httpClient;

    @Autowired
    public WeChatContentModerationService(WeChatProperties weChatProperties,
                                           ObjectMapper objectMapper,
                                           OkHttpClient okHttpClient) {
        this.weChatProperties = weChatProperties;
        this.objectMapper = objectMapper;
        this.httpClient = okHttpClient;
    }

    // 微信API端点
    private static final String MSG_SEC_CHECK_URL = "https://api.weixin.qq.com/wxa/msg_sec_check";
    private static final String IMG_SEC_CHECK_URL = "https://api.weixin.qq.com/wxa/img_sec_check";
    private static final String ACCESS_TOKEN_URL = "https://api.weixin.qq.com/cgi-bin/token";

    // INFRA-053修复: cachedAccessToken 加 volatile, 保证多线程可见性
    private volatile String cachedAccessToken;
    private volatile long tokenExpireTime = 0;

    /**
     * 获取微信access_token
     * 修复 S1: AppSecret 不再通过URL Query传递，改为POST Body
     */
    private synchronized String getAccessToken() {
        if (cachedAccessToken != null && System.currentTimeMillis() < tokenExpireTime) {
            return cachedAccessToken;
        }

        String appId = weChatProperties.getApp().getId();
        String secret = weChatProperties.getApp().getSecret();

        if (appId == null || appId.isEmpty() || secret == null || secret.isEmpty()) {
            log.warn("微信小程序AppID/AppSecret未配置，内容审核不可用");
            return null;
        }

        try {
            // 修复 S1: 使用POST方式传递参数，避免AppSecret出现在URL中
            String url = ACCESS_TOKEN_URL;

            ObjectNode tokenPayload = objectMapper.createObjectNode();
            tokenPayload.put("grant_type", "client_credential");
            tokenPayload.put("appid", appId);
            tokenPayload.put("secret", secret);

            RequestBody requestBody = RequestBody.create(
                    objectMapper.writeValueAsString(tokenPayload),
                    okhttp3.MediaType.parse("application/json"));

            Request request = new Request.Builder().url(url).post(requestBody).build();
            try (Response response = httpClient.newCall(request).execute()) {
                String body = response.body() != null ? response.body().string() : "{}";
                JsonNode json = objectMapper.readTree(body);

                if (json.has("access_token")) {
                    cachedAccessToken = json.get("access_token").asText();
                    int expiresIn = json.has("expires_in") ? json.get("expires_in").asInt() : 7200;
                    // 提前5分钟过期
                    tokenExpireTime = System.currentTimeMillis() + (expiresIn - 300) * 1000L;
                    log.info("微信access_token获取成功，有效期{}秒", expiresIn);
                    return cachedAccessToken;
                } else {
                    log.error("获取微信access_token失败: {}", body);
                    return null;
                }
            }
        } catch (Exception e) {
            log.error("获取微信access_token异常: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 文本内容审核 (msgSecCheck)
     *
     * @param content 待审核文本
     * @param openid 用户openid(用于trace)
     * @return 审核结果: true=通过, false=违规
     */
    public ModerationResult checkText(String content, String openid) {
        String accessToken = getAccessToken();
        if (accessToken == null) {
            // 修复 S2: Fail-Closed — 审核不可用时拒绝内容，而非放行
            log.error("access_token获取失败，内容审核不可用，拒绝内容(Fail-Closed)");
            return new ModerationResult(false, "内容审核服务暂不可用，请稍后重试", null);
        }

        try {
            String url = MSG_SEC_CHECK_URL + "?access_token=" + accessToken;

            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("version", 2);
            payload.put("scene", 1); // 1=资料
            payload.put("openid", openid != null ? openid : "");
            payload.put("content", content);

            RequestBody requestBody = RequestBody.create(
                    objectMapper.writeValueAsString(payload),
                    okhttp3.MediaType.parse("application/json"));

            Request request = new Request.Builder().url(url).post(requestBody).build();
            try (Response response = httpClient.newCall(request).execute()) {
                String body = response.body() != null ? response.body().string() : "{}";
                JsonNode json = objectMapper.readTree(body);

                int errcode = json.path("errcode").asInt();
                if (errcode == 0) {
                    // 检查detail中的结果
                    JsonNode detail = json.path("detail");
                    if (detail.isArray() && detail.size() > 0) {
                        JsonNode firstResult = detail.get(0);
                        String strategy = firstResult.path("strategy").asText();
                        int suggest = firstResult.path("suggest").asInt(); // 0=pass, 1=review, 2=block

                        if (suggest == 2) {
                            String label = firstResult.path("label").asText();
                            String keyword = firstResult.path("keyword").asText();
                            log.warn("文本审核不通过: label={}, keyword={}", label, keyword);
                            return new ModerationResult(false, "内容包含违规信息", label);
                        }
                    }
                    return new ModerationResult(true, "pass", null);
                } else {
                    // 修复 S2: API错误时Fail-Closed，拒绝而非放行
                    log.error("文本审核API返回错误: errcode={}, errmsg={}", errcode, json.path("errmsg").asText());
                    return new ModerationResult(false, "内容审核服务异常，请稍后重试", null);
                }
            }
        } catch (Exception e) {
            // 修复 S2: 异常时Fail-Closed
            log.error("文本审核异常: {}", e.getMessage());
            return new ModerationResult(false, "内容审核服务异常，请稍后重试", null);
        }
    }

    /**
     * 审核结果DTO
     */
    public record ModerationResult(boolean passed, String message, String label) {}
}
