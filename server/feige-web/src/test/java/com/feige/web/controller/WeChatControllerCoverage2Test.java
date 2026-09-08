package com.feige.web.controller;

import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * WeChatController：微信签名校验 SHA-1(sort(token,timestamp,nonce)) 全分支
 */
class WeChatControllerCoverage2Test {

    @Mock private WeChatSubscribeService weChatSubscribeService;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private RestTemplate restTemplate;
    @Mock private ContentSecurityService contentSecurityService;

    private WeChatController controller;
    private WeChatProperties properties;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        properties = new WeChatProperties();
        controller = new WeChatController(properties, weChatSubscribeService,
                redisTemplate, restTemplate, contentSecurityService, new ObjectMapper());
        properties.getPush().setToken("wx-token");
    }

    private String sha1(String... parts) throws Exception {
        Arrays.sort(parts);
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        byte[] digest = md.digest(String.join("", parts).getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }

    @Test
    void verifyWxSignature_branches() throws Exception {
        // V2-5后签名泛化为 varargs verifyWxSignature(String signature, String... params)，
        // 反射调用需显式传 String[] 定位到 (String, String[]) 形参
        // 成功：正确签名
        String sig = sha1("wx-token", "123", "abc");
        assertTrue((Boolean) ReflectionTestUtils.invokeMethod(controller, "verifyWxSignature", sig, new String[]{"123", "abc"}));
        // timestamp null → 按空串参与
        String sigNullTs = sha1("wx-token", "abc", "");
        assertTrue((Boolean) ReflectionTestUtils.invokeMethod(controller, "verifyWxSignature", sigNullTs, new String[]{null, "abc"}));
        // nonce null
        String sigNullNonce = sha1("wx-token", "123", "");
        assertTrue((Boolean) ReflectionTestUtils.invokeMethod(controller, "verifyWxSignature", sigNullNonce, new String[]{"123", null}));
        // 错误签名 → false
        assertFalse((Boolean) ReflectionTestUtils.invokeMethod(controller, "verifyWxSignature", "wrong", new String[]{"123", "abc"}));
        // signature null → false
        assertFalse((Boolean) ReflectionTestUtils.invokeMethod(controller, "verifyWxSignature", null, new String[]{"123", "abc"}));
        // token 未配置 → false
        properties.getPush().setToken("");
        assertFalse((Boolean) ReflectionTestUtils.invokeMethod(controller, "verifyWxSignature", sig, new String[]{"123", "abc"}));
        properties.getPush().setToken(null);
        assertFalse((Boolean) ReflectionTestUtils.invokeMethod(controller, "verifyWxSignature", sig, new String[]{"123", "abc"}));
    }
}
