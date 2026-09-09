package com.feige.web.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * WeChatController 覆盖补齐：wxacode 缓存命中/缓存损坏/accessToken 缺失/JSON错误/空数据/异常、
 * 消息推送签名校验、JSON 与 XML 回调、图片审核分发、trace 映射解析
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("微信控制器覆盖补齐测试")
class WeChatControllerCoverageTest {

    @InjectMocks
    private WeChatController weChatController;

    @Mock
    private WeChatProperties weChatProperties;
    @Mock
    private WeChatSubscribeService weChatSubscribeService;
    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private RestTemplate restTemplate;
    @Mock
    private ContentSecurityService contentSecurityService;
    @Mock
    private ObjectMapper objectMapper;
    @Mock
    private HttpServletResponse response;
    @Mock
    private ValueOperations<String, String> valueOps;

    @BeforeEach
    void setUp() throws Exception {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        // 默认用真实解析；XML 测试单独覆盖为抛异常
        when(objectMapper.readTree(anyString())).thenAnswer(inv ->
                new ObjectMapper().readTree((String) inv.getArgument(0)));
        WeChatProperties.Push push = new WeChatProperties.Push();
        push.setToken("pushToken123");
        when(weChatProperties.getPush()).thenReturn(push);
        ServletOutputStream sos = new ServletOutputStream() {
            private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
            @Override
            public void write(int b) { buf.write(b); }
            @Override
            public boolean isReady() { return true; }
            @Override
            public void setWriteListener(jakarta.servlet.WriteListener writeListener) { /* noop */ }
        };
        when(response.getOutputStream()).thenReturn(sos);
    }

    private static String sha1Hex(String value) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        StringBuilder hex = new StringBuilder();
        for (byte b : md.digest(value.getBytes(StandardCharsets.UTF_8))) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }

    // ==================== getWxacode 缓存分支 ====================

    @Test
    @DisplayName("wxacode 缓存命中应直接输出图片")
    void wxacode_cacheHitWritesBytes() throws Exception {
        byte[] image = new byte[]{1, 2, 3};
        when(valueOps.get("wx:wxacode:scene1|pages/index/index"))
                .thenReturn(Base64.getEncoder().encodeToString(image));
        weChatController.getWxacode("scene1", "pages/index/index", 430, response);
        verify(response).setContentType("image/png");
        verify(restTemplate, never()).postForEntity(anyString(), any(), eq(byte[].class));
    }

    @Test
    @DisplayName("wxacode 缓存损坏时应重新生成")
    void wxacode_cacheCorruptRegenerates() throws Exception {
        when(valueOps.get(anyString())).thenReturn("!!!not-base64!!!");
        byte[] image = new byte[]{9, 8, 7};
        ResponseEntity<byte[]> ok = ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG).body(image);
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(ok);
        when(weChatSubscribeService.getAccessToken()).thenReturn("at");
        weChatController.getWxacode("s", "pages/index/index", 430, response);
        verify(valueOps).set(contains("wx:wxacode:"), anyString(), eq(Duration.ofHours(24)));
    }

    @Test
    @DisplayName("wxacode 无效页面应回退首页并命中缓存键")
    void wxacode_invalidPageFallsBackToIndex() throws Exception {
        byte[] image = new byte[]{5};
        when(valueOps.get("wx:wxacode:scene2|pages/index/index"))
                .thenReturn(Base64.getEncoder().encodeToString(image));
        weChatController.getWxacode("scene2", "evil/page", 100, response);
        verify(response).setContentType("image/png");
    }

    // ==================== getWxacode 失败分支 ====================

    @Test
    @DisplayName("wxacode scene 超长应抛异常")
    void wxacode_sceneTooLongThrows() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> weChatController.getWxacode("a".repeat(33), "pages/index/index", 430, response));
        assertTrue(ex.getMessage().contains("32"));
    }

    @Test
    @DisplayName("wxacode accessToken 缺失应抛异常")
    void wxacode_noAccessTokenThrows() {
        when(weChatSubscribeService.getAccessToken()).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> weChatController.getWxacode("s", "pages/index/index", 430, response));
    }

    @Test
    @DisplayName("wxacode 微信返回 JSON 错误应抛业务异常")
    void wxacode_jsonErrorThrows() throws Exception {
        when(weChatSubscribeService.getAccessToken()).thenReturn("at");
        ResponseEntity<byte[]> err = ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"errcode\":40001}".getBytes(StandardCharsets.UTF_8));
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(err);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> weChatController.getWxacode("s", "pages/index/index", 430, response));
        // P2-5 文案泄漏修复：上游 errcode 原文只进日志，用户侧统一友好文案
        assertTrue(ex.getMessage().contains("生成小程序码失败"));
        assertTrue(!ex.getMessage().contains("errcode"));
    }

    @Test
    @DisplayName("wxacode 返回空数据应抛业务异常")
    void wxacode_emptyBodyThrows() {
        when(weChatSubscribeService.getAccessToken()).thenReturn("at");
        ResponseEntity<byte[]> empty = ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG).body(new byte[0]);
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(empty);
        assertThrows(BusinessException.class,
                () -> weChatController.getWxacode("s", "pages/index/index", 430, response));
    }

    @Test
    @DisplayName("wxacode restTemplate 异常应转为业务异常")
    void wxacode_restExceptionThrows() {
        when(weChatSubscribeService.getAccessToken()).thenReturn("at");
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class)))
                .thenThrow(new IllegalStateException("conn refused"));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> weChatController.getWxacode("s", "pages/index/index", 430, response));
        assertTrue(ex.getMessage().contains("生成小程序码失败"));
    }

    @Test
    @DisplayName("wxacode 成功生成应写入输出流并缓存24小时")
    void wxacode_successWritesAndCaches() throws Exception {
        byte[] image = new byte[]{10, 20, 30};
        when(weChatSubscribeService.getAccessToken()).thenReturn("at");
        ResponseEntity<byte[]> ok = ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG).body(image);
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(ok);
        weChatController.getWxacode("s", "pages/index/index", 430, response);
        verify(valueOps).set(eq("wx:wxacode:s|pages/index/index"),
                eq(Base64.getEncoder().encodeToString(image)), eq(Duration.ofHours(24)));
    }

    // ==================== 推送签名校验 ====================

    /** BUG-2修复后: POST 推送必须携带有效签名，helper 统一计算合法签名 */
    private String onPushValid(String body) throws Exception {
        String token = "pushToken123", ts = "1700000000", nonce = "abc";
        String[] parts = {token, ts, nonce};
        Arrays.sort(parts);
        String sig = sha1Hex(String.join("", parts));
        // V2-5后 onPush 首参为加密模式 msgSignature，明文模式签名走第2参 signature
        return weChatController.onPush(null, sig, ts, nonce, body);
    }

    @Test
    @DisplayName("push 签名校验通过应回显 echostr")
    void push_verifyValidSignatureReturnsEchostr() throws Exception {
        String token = "pushToken123", ts = "1700000000", nonce = "abc";
        String[] parts = {token, ts, nonce};
        Arrays.sort(parts);
        String sig = sha1Hex(String.join("", parts));
        assertEquals("echostr-value", weChatController.verifyPush(sig, ts, nonce, "echostr-value"));
    }

    @Test
    @DisplayName("push 签名不匹配应返回 fail")
    void push_invalidSignatureFails() {
        assertEquals("fail", weChatController.verifyPush("wrong-sig", "1700000000", "abc", "echostr"));
    }

    @Test
    @DisplayName("push token 未配置或签名缺失应返回 fail")
    void push_missingTokenFails() {
        WeChatProperties.Push empty = new WeChatProperties.Push();
        when(weChatProperties.getPush()).thenReturn(empty);
        assertEquals("fail", weChatController.verifyPush(null, "1", "2", "x"));
    }

    @Test
    @DisplayName("push 签名有效但 echostr 为空应返回 fail")
    void push_validSignatureNoEchostrFails() throws Exception {
        String token = "pushToken123", ts = "1700000000", nonce = "abc";
        String[] parts = {token, ts, nonce};
        Arrays.sort(parts);
        assertEquals("fail", weChatController.verifyPush(sha1Hex(String.join("", parts)), ts, nonce, null));
    }

    // ==================== 推送回调 ====================

    @Test
    @DisplayName("push POST 签名缺失/错误应返回 fail 且不处理（BUG-2修复）")
    void push_postWithoutValidSignatureFails() {
        assertEquals("fail", weChatController.onPush(null, null, null, null, "{}"));
        assertEquals("fail", weChatController.onPush("bad-sig", null, "1700000000", "abc", "{}"));
        verify(contentSecurityService, never()).handleImageCallback(any(), any(), anyBoolean(), anyString());
    }

    @Test
    @DisplayName("push 空请求体(有效签名)应直接返回 success")
    void push_blankBodyReturnsSuccess() throws Exception {
        assertEquals("success", onPushValid("  "));
        assertEquals("success", onPushValid(null));
    }

    @Test
    @DisplayName("push JSON 图片审核回调应分发结果")
    void push_jsonMediaCheckDispatches() throws Exception {
        when(valueOps.get("feige:audit:trace:trace-1")).thenReturn("content001|user001");
        String body = "{\"Event\":\"wxa_media_check\",\"trace_id\":\"trace-1\","
                + "\"detail\":[{\"suggest\":\"risky\",\"label\":100}]}";
        assertEquals("success", onPushValid(body));
        verify(contentSecurityService).handleImageCallback("content001", "content", false, "risky:100");
    }

    @Test
    @DisplayName("push JSON 审核通过应传 passed=true")
    void push_jsonMediaCheckPass() throws Exception {
        when(valueOps.get("feige:audit:trace:t-ok")).thenReturn("content002");
        String body = "{\"event\":\"wxa_media_check\",\"trace_id\":\"t-ok\",\"detail\":[{\"suggest\":\"pass\",\"label\":0}]}";
        assertEquals("success", onPushValid(body));
        verify(contentSecurityService).handleImageCallback("content002", "content", true, "pass");
    }

    @Test
    @DisplayName("push JSON 无 detail 数组也应分发")
    void push_jsonNoDetailDispatches() throws Exception {
        when(valueOps.get("feige:audit:trace:t3")).thenReturn("content003");
        String body = "{\"Event\":\"wxa_media_check\",\"trace_id\":\"t3\"}";
        assertEquals("success", onPushValid(body));
        verify(contentSecurityService).handleImageCallback("content003", "content", true, "");
    }

    @Test
    @DisplayName("push suggest=review 应判不通过（V2-D2-09修复: review 不放行）")
    void push_jsonMediaCheckReviewNotPassed() throws Exception {
        when(valueOps.get("feige:audit:trace:t-rev")).thenReturn("content004");
        String body = "{\"Event\":\"wxa_media_check\",\"trace_id\":\"t-rev\","
                + "\"detail\":[{\"suggest\":\"review\",\"label\":20002}]}";
        assertEquals("success", onPushValid(body));
        verify(contentSecurityService).handleImageCallback("content004", "content", false, "review:20002");
    }

    @Test
    @DisplayName("push detail 多分项应全量遍历（V2-D2-09修复: 首个pass后续risky判不通过）")
    void push_jsonMultiDetailTraversed() throws Exception {
        when(valueOps.get("feige:audit:trace:t-multi")).thenReturn("content006");
        String body = "{\"Event\":\"wxa_media_check\",\"trace_id\":\"t-multi\","
                + "\"result\":{\"suggest\":\"review\"},"
                + "\"detail\":[{\"suggest\":\"pass\",\"label\":100},{\"suggest\":\"risky\",\"label\":20001}]}";
        assertEquals("success", onPushValid(body));
        // 顶层 result.suggest=review 与 detail 全部分项聚合取最劣 → risky；label 取首个非0分项
        verify(contentSecurityService).handleImageCallback("content006", "content", false, "risky:100");
    }

    @Test
    @DisplayName("push 加密模式: msg_signature 4参验签 + AES解密后分发（V2-5修复）")
    void push_encryptedModeDecryptsAndDispatches() throws Exception {
        String aesKeyB64 = Base64.getEncoder().encodeToString(new byte[32]);
        WeChatProperties.Push push = new WeChatProperties.Push();
        push.setToken("pushToken123");
        push.setEncodingAesKey(aesKeyB64);
        when(weChatProperties.getPush()).thenReturn(push);
        WeChatProperties.App app = new WeChatProperties.App();
        app.setId("wx123");
        when(weChatProperties.getApp()).thenReturn(app);

        String plain = "{\"Event\":\"wxa_media_check\",\"trace_id\":\"t-enc\","
                + "\"detail\":[{\"suggest\":\"pass\",\"label\":0}]}";
        // 官方加密结构: random(16B) + msg_len(4B网络序) + msg + receiveid(appId)，PKCS7(32B)填充
        byte[] msg = plain.getBytes(StandardCharsets.UTF_8);
        byte[] receive = "wx123".getBytes(StandardCharsets.UTF_8);
        int rawLen = 16 + 4 + msg.length + receive.length;
        int pad = 32 - rawLen % 32;
        byte[] data = new byte[rawLen + pad];
        Arrays.fill(data, 0, 16, (byte) 0x11);
        data[16] = (byte) ((msg.length >>> 24) & 0xFF);
        data[17] = (byte) ((msg.length >>> 16) & 0xFF);
        data[18] = (byte) ((msg.length >>> 8) & 0xFF);
        data[19] = (byte) (msg.length & 0xFF);
        System.arraycopy(msg, 0, data, 20, msg.length);
        System.arraycopy(receive, 0, data, 20 + msg.length, receive.length);
        Arrays.fill(data, rawLen, data.length, (byte) pad);
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE,
                new javax.crypto.spec.SecretKeySpec(new byte[32], "AES"),
                new javax.crypto.spec.IvParameterSpec(new byte[16]));
        String encrypt = Base64.getEncoder().encodeToString(cipher.doFinal(data));

        String token = "pushToken123", ts = "1700000000", nonce = "abc";
        String[] parts = {token, ts, nonce, encrypt};
        Arrays.sort(parts);
        String sig = sha1Hex(String.join("", parts));

        when(valueOps.get("feige:audit:trace:t-enc")).thenReturn("contentEnc");
        String body = "<xml><Encrypt><![CDATA[" + encrypt + "]]></Encrypt></xml>";
        assertEquals("success", weChatController.onPush(sig, null, ts, nonce, body));
        verify(contentSecurityService).handleImageCallback("contentEnc", "content", true, "pass");
    }

    @Test
    @DisplayName("push 加密模式: 4参验签失败应返回 fail")
    void push_encryptedModeBadSignatureFails() {
        String encrypt = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
        assertEquals("fail", weChatController.onPush("bad-sig", null, "1700000000", "abc",
                "<xml><Encrypt><![CDATA[" + encrypt + "]]></Encrypt></xml>"));
        verify(contentSecurityService, never()).handleImageCallback(any(), any(), anyBoolean(), anyString());
    }

    @Test
    @DisplayName("push 非审核事件 JSON 应忽略")
    void push_otherJsonIgnored() throws Exception {
        assertEquals("success", onPushValid("{\"Event\":\"subscribe\"}"));
        verify(contentSecurityService, never()).handleImageCallback(any(), any(), anyBoolean(), anyString());
    }

    @Test
    @DisplayName("push 非法 JSON 应回退 XML 解析")
    void push_invalidJsonFallsBackToXml() throws Exception {
        when(objectMapper.readTree(anyString()))
                .thenThrow(new RuntimeException("xml body, not json"));
        when(valueOps.get("feige:audit:trace:trace-x")).thenReturn("contentX");
        String xml = "<xml><Event><![CDATA[wxa_media_check]]></Event>"
                + "<trace_id>trace-x</trace_id><suggest>risky</suggest><label>200</label></xml>";
        assertEquals("success", onPushValid(xml));
        verify(contentSecurityService).handleImageCallback("contentX", "content", false, "risky:200");
    }

    @Test
    @DisplayName("push XML 非审核事件应忽略")
    void push_otherXmlIgnored() throws Exception {
        when(objectMapper.readTree(anyString()))
                .thenThrow(new RuntimeException("xml body"));
        assertEquals("success", onPushValid("<xml><Event>subscribe</Event></xml>"));
        verify(contentSecurityService, never()).handleImageCallback(any(), any(), anyBoolean(), anyString());
    }

    // ==================== 审核分发与 trace 映射 ====================

    @Test
    @DisplayName("trace 无映射时仅告警不回调")
    void dispatch_noMappingWarns() throws Exception {
        when(valueOps.get("feige:audit:trace:no-map")).thenReturn(null);
        when(weChatSubscribeService.getAccessToken()).thenReturn("at");
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class)))
                .thenThrow(new IllegalStateException("x"));
        // 通过 onPush 触发分发路径
        String body = "{\"Event\":\"wxa_media_check\",\"trace_id\":\"no-map\"}";
        assertEquals("success", onPushValid(body));
        verify(contentSecurityService, never()).handleImageCallback(any(), any(), anyBoolean(), anyString());
    }

    @Test
    @DisplayName("trace 映射带竖线分隔应取 contentId 前缀")
    void dispatch_mappingWithSeparator() throws Exception {
        when(valueOps.get("feige:audit:trace:t5")).thenReturn("content005|file");
        String body = "{\"Event\":\"wxa_media_check\",\"trace_id\":\"t5\",\"detail\":[{\"suggest\":\"pass\"}]}";
        onPushValid(body);
        verify(contentSecurityService).handleImageCallback("content005", "content", true, "pass");
    }

    @Test
    @DisplayName("trace 为空串应视为无映射")
    void dispatch_emptyTraceIdNoCallback() throws Exception {
        when(valueOps.get("feige:audit:trace:")).thenReturn("c1");
        String body = "{\"Event\":\"wxa_media_check\",\"trace_id\":\"\",\"detail\":[{\"suggest\":\"pass\"}]}";
        onPushValid(body);
        verify(contentSecurityService, never()).handleImageCallback(any(), any(), anyBoolean(), anyString());
    }

    @Test
    @DisplayName("XML label 非法时安全返回 0")
    void xmlInvalidLabelParsesSafely() throws Exception {
        when(objectMapper.readTree(anyString()))
                .thenThrow(new RuntimeException("xml body"));
        when(valueOps.get("feige:audit:trace:t-bad")).thenReturn("contentB");
        String xml = "<xml><Event><![CDATA[wxa_media_check]]></Event>"
                + "<trace_id>t-bad</trace_id><suggest>pass</suggest><label>not-a-number</label></xml>";
        assertEquals("success", onPushValid(xml));
        // label=0 时后缀不含冒号
        verify(contentSecurityService).handleImageCallback("contentB", "content", true, "pass");
    }

    @Test
    @DisplayName("HTTP 响应头缺失时应按空字符串处理")
    void wxacode_missingContentTypeHeader() throws Exception {
        byte[] image = new byte[]{1};
        when(weChatSubscribeService.getAccessToken()).thenReturn("at");
        HttpHeaders headers = new HttpHeaders();
        ResponseEntity<byte[]> noHeader = new ResponseEntity<>(image, headers, HttpStatus.OK);
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(noHeader);
        weChatController.getWxacode("s", "pages/index/index", 430, response);
        verify(valueOps).set(anyString(), anyString(), any(Duration.class));
    }
}
