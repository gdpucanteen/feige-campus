package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.ServletOutputStream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.*;
import org.springframework.http.*;
import org.springframework.web.client.RestTemplate;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("微信功能控制器测试")
class WeChatControllerTest {

    @InjectMocks
    private WeChatController weChatController;

    @Mock
    private WeChatProperties weChatProperties;
    @Mock
    private WeChatSubscribeService weChatSubscribeService;
    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private org.springframework.web.client.RestTemplate restTemplate;
    @Mock
    private HttpServletRequest request;
    @Mock
    private HttpServletResponse response;

    // ==================== recordSubscription ====================

    @Test
    @DisplayName("正常场景 - 记录用户订阅授权")
    void testRecordSubscription_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(weChatSubscribeService).recordSubscription("user001", 3);

        CommonResult<Void> result = weChatController.recordSubscription(3, request);

        assertEquals(200, result.getCode());
        verify(weChatSubscribeService).recordSubscription("user001", 3);
    }

    @Test
    @DisplayName("权限校验 - userId为null时记录订阅抛出UNAUTHORIZED")
    void testRecordSubscription_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class, () ->
                weChatController.recordSubscription(3, request));
    }

    // ==================== getWxacode ====================

    @Test
    @DisplayName("小程序码-参数校验 scene为空抛出异常")
    void testGetWxacode_emptyScene_throwsException() {
        BusinessException ex = assertThrows(BusinessException.class, () ->
                weChatController.getWxacode("", "pages/index/index", 430, response));
        assertTrue(ex.getMessage().contains("scene参数不能为空"));
    }

    @Test
    @DisplayName("小程序码-参数校验 scene为null抛出异常")
    void testGetWxacode_nullScene_throwsException() {
        BusinessException ex = assertThrows(BusinessException.class, () ->
                weChatController.getWxacode(null, "pages/index/index", 430, response));
        assertTrue(ex.getMessage().contains("scene参数不能为空"));
    }

    @Test
    @DisplayName("小程序码-参数校验 scene超长(>32)抛出异常")
    void testGetWxacode_sceneTooLong_throwsException() {
        BusinessException ex = assertThrows(BusinessException.class, () ->
                weChatController.getWxacode("a".repeat(33), "pages/index/index", 430, response));
        assertTrue(ex.getMessage().contains("32"));
    }

    @Test
    @DisplayName("小程序码-缓存命中应直接返回base64图片")
    void testGetWxacode_cacheHit_success() throws Exception {
        byte[] imageBytes = "fake-image".getBytes();
        String base64 = Base64.getEncoder().encodeToString(imageBytes);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(base64);
        ServletOutputStream sos = mock(ServletOutputStream.class);
        when(response.getOutputStream()).thenReturn(sos);

        weChatController.getWxacode("scene1", "pages/index/index", 430, response);

        verify(response).setContentType("image/png");
        verify(sos).write(any(byte[].class));
    }

    @Test
    @DisplayName("小程序码-缓存读取异常应重新生成")
    void testGetWxacode_cacheCorrupt_regenerates() throws Exception {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        // 返回无效base64触发异常
        when(valueOps.get(anyString())).thenReturn("!!!invalid-base64!!!");
        when(weChatSubscribeService.getAccessToken()).thenReturn("token001");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.IMAGE_PNG);
        byte[] imageBytes = "fake-image".getBytes();
        ResponseEntity<byte[]> resp = new ResponseEntity<>(imageBytes, headers, HttpStatus.OK);
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(resp);

        ServletOutputStream sos = mock(ServletOutputStream.class);
        when(response.getOutputStream()).thenReturn(sos);

        weChatController.getWxacode("scene1", "pages/index/index", 430, response);

        verify(response).setContentType("image/png");
        verify(sos).write(any(byte[].class));
    }

    @Test
    @DisplayName("小程序码-缓存未命中但accessToken为null抛出异常")
    void testGetWxacode_cacheMiss_tokenNull_throwsException() {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(weChatSubscribeService.getAccessToken()).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                weChatController.getWxacode("scene1", "pages/index/index", 430, response));
        assertTrue(ex.getMessage().contains("access_token"));
    }

    @Test
    @DisplayName("小程序码-正常生成应缓存并返回图片")
    void testGetWxacode_generate_success() throws Exception {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(weChatSubscribeService.getAccessToken()).thenReturn("token001");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.IMAGE_PNG);
        byte[] imageBytes = "fake-png-image".getBytes();
        ResponseEntity<byte[]> resp = new ResponseEntity<>(imageBytes, headers, HttpStatus.OK);
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(resp);

        ServletOutputStream sos = mock(ServletOutputStream.class);
        when(response.getOutputStream()).thenReturn(sos);

        weChatController.getWxacode("scene1", "pages/index/index", 430, response);

        verify(response).setContentType("image/png");
        verify(sos).write(any(byte[].class));
        verify(valueOps).set(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("小程序码-微信API返回JSON错误应抛出异常")
    void testGetWxacode_wechatApiError_throwsException() {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(weChatSubscribeService.getAccessToken()).thenReturn("token001");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        byte[] errorJson = "{\"errcode\":40013}".getBytes();
        ResponseEntity<byte[]> resp = new ResponseEntity<>(errorJson, headers, HttpStatus.OK);
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(resp);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                weChatController.getWxacode("scene1", "pages/index/index", 430, response));
        assertTrue(ex.getMessage().contains("生成小程序码失败"));
    }

    @Test
    @DisplayName("小程序码-微信API返回空数据抛出异常")
    void testGetWxacode_emptyResponse_throwsException() {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(weChatSubscribeService.getAccessToken()).thenReturn("token001");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.IMAGE_PNG);
        ResponseEntity<byte[]> resp = new ResponseEntity<>(new byte[0], headers, HttpStatus.OK);
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(resp);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                weChatController.getWxacode("scene1", "pages/index/index", 430, response));
        assertTrue(ex.getMessage().contains("返回数据为空"));
    }

    @Test
    @DisplayName("小程序码-RestTemplate异常应抛出BusinessException")
    void testGetWxacode_restException_throwsException() {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(weChatSubscribeService.getAccessToken()).thenReturn("token001");
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class)))
                .thenThrow(new RuntimeException("connection timeout"));

        BusinessException ex = assertThrows(BusinessException.class, () ->
                weChatController.getWxacode("scene1", "pages/index/index", 430, response));
        assertTrue(ex.getMessage().contains("生成小程序码失败"));
    }

    @Test
    @DisplayName("小程序码-非白名单page应回退到默认首页")
    void testGetWxacode_nonWhitelistPage_fallsBackToDefault() throws Exception {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(weChatSubscribeService.getAccessToken()).thenReturn("token001");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.IMAGE_PNG);
        byte[] imageBytes = "fake-png".getBytes();
        ResponseEntity<byte[]> resp = new ResponseEntity<>(imageBytes, headers, HttpStatus.OK);
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(resp);

        ServletOutputStream sos = mock(ServletOutputStream.class);
        when(response.getOutputStream()).thenReturn(sos);

        // 使用不在白名单中的page
        weChatController.getWxacode("scene1", "pages/nonexistent/index", 430, response);

        verify(response).setContentType("image/png");
        // 验证缓存key中包含了默认首页路径
        verify(valueOps).set(contains("pages/index/index"), anyString(), any());
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("小程序码-contentType为null时应正常返回图片")
    void testGetWxacode_nullContentType_success() throws Exception {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(weChatSubscribeService.getAccessToken()).thenReturn("token001");

        // contentType 为 null（new HttpHeaders() 默认无 Content-Type）
        ResponseEntity<byte[]> resp = new ResponseEntity<>("fake-png".getBytes(), new HttpHeaders(), HttpStatus.OK);
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(resp);

        ServletOutputStream sos = mock(ServletOutputStream.class);
        when(response.getOutputStream()).thenReturn(sos);

        weChatController.getWxacode("scene1", "pages/index/index", 430, response);

        // contentType 为 null 时，toString() 返回空字符串，不包含 application/json
        // imageBytes 不为空，所以会正常缓存和返回图片
        verify(response).setContentType("image/png");
        verify(sos).write(any(byte[].class));
        verify(valueOps).set(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("小程序码-响应body为null但contentType为image/png应抛出异常")
    void testGetWxacode_nullBody_throwsException() {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(weChatSubscribeService.getAccessToken()).thenReturn("token001");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.IMAGE_PNG);
        ResponseEntity<byte[]> resp = new ResponseEntity<>(null, headers, HttpStatus.OK);
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(resp);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                weChatController.getWxacode("scene1", "pages/index/index", 430, response));
        assertTrue(ex.getMessage().contains("返回数据为空"));
    }

    @Test
    @DisplayName("小程序码-微信API返回JSON错误且body为null")
    void testGetWxacode_jsonError_nullBody_throwsException() {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(weChatSubscribeService.getAccessToken()).thenReturn("token001");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<byte[]> resp = new ResponseEntity<>(null, headers, HttpStatus.OK);
        when(restTemplate.postForEntity(anyString(), any(), eq(byte[].class))).thenReturn(resp);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                weChatController.getWxacode("scene1", "pages/index/index", 430, response));
        assertTrue(ex.getMessage().contains("生成小程序码失败"));
    }
}
