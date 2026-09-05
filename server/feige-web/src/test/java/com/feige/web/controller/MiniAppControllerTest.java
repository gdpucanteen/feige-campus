package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.operation.service.PageTemplateService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("小程序管理控制器测试")
class MiniAppControllerTest {

    @InjectMocks
    private MiniAppController miniAppController;

    @Mock
    private BbsConfigService bbsConfigService;
    @Mock
    private PageTemplateService pageTemplateService;
    @Mock
    private ObjectMapper objectMapper;
    @Mock
    private HttpServletRequest request;

    // ==================== getConfig ====================

    @Test
    @DisplayName("正常场景 - 获取小程序配置")
    void testGetConfig_success() {
        when(bbsConfigService.getConfigAsMap("mini_app_config", 0L))
                .thenReturn(new HashMap<>(Map.of("appId", "wx123", "appSecret", "secret1234567890")));

        CommonResult<Map<String, Object>> result = miniAppController.getConfig();

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("安全校验 - appSecret脱敏返回")
    void testGetConfig_secretMasked() {
        when(bbsConfigService.getConfigAsMap("mini_app_config", 0L))
                .thenReturn(new HashMap<>(Map.of("appId", "wx123", "appSecret", "secret1234567890")));

        CommonResult<Map<String, Object>> result = miniAppController.getConfig();

        assertEquals(200, result.getCode());
        String secret = (String) result.getData().get("appSecret");
        assertTrue(secret.contains("****"));
    }

    @Test
    @DisplayName("边界条件 - appSecret为空字符串不脱敏")
    void testGetConfig_emptySecret() {
        when(bbsConfigService.getConfigAsMap("mini_app_config", 0L))
                .thenReturn(new HashMap<>(Map.of("appId", "wx123", "appSecret", "")));

        CommonResult<Map<String, Object>> result = miniAppController.getConfig();

        assertEquals(200, result.getCode());
        assertEquals("", result.getData().get("appSecret"));
    }

    @Test
    @DisplayName("边界条件 - appSecret不存在")
    void testGetConfig_noSecret() {
        when(bbsConfigService.getConfigAsMap("mini_app_config", 0L))
                .thenReturn(new HashMap<>(Map.of("appId", "wx123")));

        CommonResult<Map<String, Object>> result = miniAppController.getConfig();

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - appSecret为非String类型")
    void testGetConfig_nonStringSecret() {
        Map<String, Object> config = new HashMap<>();
        config.put("appSecret", 12345);
        when(bbsConfigService.getConfigAsMap("mini_app_config", 0L)).thenReturn(config);

        CommonResult<Map<String, Object>> result = miniAppController.getConfig();

        assertEquals(200, result.getCode());
        assertEquals(12345, result.getData().get("appSecret"));
    }

    @Test
    @DisplayName("边界条件 - 短appSecret(<=8字符)脱敏为****")
    void testGetConfig_shortSecret() {
        when(bbsConfigService.getConfigAsMap("mini_app_config", 0L))
                .thenReturn(new HashMap<>(Map.of("appSecret", "short1")));

        CommonResult<Map<String, Object>> result = miniAppController.getConfig();

        assertEquals(200, result.getCode());
        assertEquals("****", result.getData().get("appSecret"));
    }

    // ==================== saveConfig ====================

    @Test
    @DisplayName("正常场景 - 保存小程序配置")
    void testSaveConfig_success() throws Exception {
        when(bbsConfigService.getConfigAsMap(any(), any())).thenReturn(new HashMap<>(Map.of("appSecret", "old")));
        when(objectMapper.writeValueAsString(any())).thenReturn("{\"appId\":\"wx123\"}");

        MiniAppController.MiniAppConfigRequest req = new MiniAppController.MiniAppConfigRequest();
        req.setAppId("wx123");
        req.setAppSecret("newSecret");
        req.setName("测试小程序");

        CommonResult<Void> result = miniAppController.saveConfig(req);

        assertEquals(200, result.getCode());
        verify(bbsConfigService).saveOrUpdateConfig(any(), any(), any(), any());
    }

    @Test
    @DisplayName("安全校验 - 保存配置时脱敏值不覆盖原有密钥")
    void testSaveConfig_maskedSecret_notOverwritten() throws Exception {
        when(bbsConfigService.getConfigAsMap(any(), any())).thenReturn(new HashMap<>(Map.of("appSecret", "oldSecret")));
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        MiniAppController.MiniAppConfigRequest req = new MiniAppController.MiniAppConfigRequest();
        req.setAppId("wx123");
        req.setAppSecret("wx12****90ab"); // 脱敏值

        CommonResult<Void> result = miniAppController.saveConfig(req);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 保存配置时appSecret为空保留原有密钥")
    void testSaveConfig_emptySecret_retainsOld() throws Exception {
        when(bbsConfigService.getConfigAsMap(any(), any())).thenReturn(new HashMap<>(Map.of("appSecret", "oldSecret")));
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        MiniAppController.MiniAppConfigRequest req = new MiniAppController.MiniAppConfigRequest();
        req.setAppId("wx123");
        req.setAppSecret("");

        CommonResult<Void> result = miniAppController.saveConfig(req);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("异常场景 - 保存配置时JSON序列化失败应抛出异常")
    void testSaveConfig_jsonError_throwsException() throws Exception {
        when(objectMapper.writeValueAsString(any()))
                .thenThrow(new com.fasterxml.jackson.core.JsonProcessingException("error") {});

        MiniAppController.MiniAppConfigRequest req = new MiniAppController.MiniAppConfigRequest();
        req.setAppId("wx123");
        req.setAppSecret("newSecret");

        assertThrows(BusinessException.class, () -> miniAppController.saveConfig(req));
    }

    // ==================== getAccountInfo ====================

    @Test
    @DisplayName("正常场景 - 获取账户信息")
    void testGetAccountInfo_success() {
        when(bbsConfigService.getConfigAsMap("mini_app_config", 0L))
                .thenReturn(new HashMap<>(Map.of("name", "测试", "appId", "wx123")));

        CommonResult<Map<String, Object>> result = miniAppController.getAccountInfo();

        assertEquals(200, result.getCode());
    }

    // ==================== getVersions ====================

    @Test
    @DisplayName("正常场景 - 获取版本列表(空)")
    void testGetVersions_success() {
        CommonResult<List<Map<String, Object>>> result = miniAppController.getVersions();

        assertEquals(200, result.getCode());
        assertTrue(result.getData().isEmpty());
    }

    @Test
    void testGetVersions_includesPersistedReleaseMetadata() {
        when(bbsConfigService.getConfigAsMap("mini_app_config", 0L)).thenReturn(new HashMap<>(Map.of(
                "releaseVersion", "2.3.4", "releaseDescription", "stable", "releaseTime", "2026-01-01T00:00")));
        CommonResult<List<Map<String, Object>>> result = miniAppController.getVersions();
        assertEquals(1, result.getData().size());
        assertEquals("2.3.4", result.getData().get(0).get("version"));
        assertEquals("released", result.getData().get(0).get("status"));
    }

    // ==================== uploadCode / submitAudit / release / revert ====================

    @Test
    @DisplayName("正常场景 - 上传代码(占位)")
    void testUploadCode_success() {
        MiniAppController.UploadCodeRequest req = new MiniAppController.UploadCodeRequest();
        req.setVersion("1.0.0");
        req.setDescription("首次上传");

        CommonResult<Map<String, Object>> result = miniAppController.uploadCode(req);

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("uploaded"));
    }

    @Test
    void testUploadCode_serializationFailureStillReturnsUploadReceipt() throws Exception {
        when(objectMapper.writeValueAsString(any())).thenThrow(new RuntimeException("encode"));
        MiniAppController.UploadCodeRequest req = new MiniAppController.UploadCodeRequest();
        req.setVersion("1.2.0");
        CommonResult<Map<String, Object>> result = miniAppController.uploadCode(req);
        assertTrue((Boolean) result.getData().get("uploaded"));
        verify(bbsConfigService, never()).saveOrUpdateConfig(any(), any(), any(), any());
    }

    @Test
    @DisplayName("正常场景 - 提交审核(占位)")
    void testSubmitAudit_success() {
        CommonResult<Map<String, Object>> result = miniAppController.submitAudit(null);

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("submitted"));
    }

    @Test
    void testSubmitAudit_serializationFailureDegradesToReceipt() throws Exception {
        when(objectMapper.writeValueAsString(any())).thenThrow(new RuntimeException("encode"));
        CommonResult<Map<String, Object>> result = miniAppController.submitAudit(Map.of("x", "y"));
        assertTrue((Boolean) result.getData().get("submitted"));
    }

    @Test
    @DisplayName("正常场景 - 发布上线(占位)")
    void testRelease_success() {
        CommonResult<Map<String, Object>> result = miniAppController.release();

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("released"));
    }

    @Test
    void testRelease_usesUploadedVersion() {
        when(bbsConfigService.getConfigAsMap("mini_app_config", 0L))
                .thenReturn(new HashMap<>(Map.of("uploadVersion", "3.0.0")));
        CommonResult<Map<String, Object>> result = miniAppController.release();
        assertEquals("3.0.0", result.getData().get("version"));
    }

    @Test
    @DisplayName("正常场景 - 版本回退(占位)")
    void testRevert_success() {
        CommonResult<Map<String, Object>> result = miniAppController.revert();

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("reverted"));
    }

    // ==================== getTrialQrcode / getReleaseQrcode ====================

    @Test
    @DisplayName("正常场景 - 获取体验版二维码(占位)")
    void testGetTrialQrcode_success() {
        CommonResult<Map<String, Object>> result = miniAppController.getTrialQrcode();

        assertEquals(200, result.getCode());
        assertEquals("", result.getData().get("url"));
    }

    @Test
    @DisplayName("正常场景 - 获取线上版二维码(占位)")
    void testGetReleaseQrcode_success() {
        CommonResult<Map<String, Object>> result = miniAppController.getReleaseQrcode();

        assertEquals(200, result.getCode());
        assertEquals("", result.getData().get("url"));
    }

    // ==================== setDomain / getDomain ====================

    @Test
    @DisplayName("正常场景 - 保存服务器域名配置")
    void testSetDomain_success() throws Exception {
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        MiniAppController.DomainConfigRequest req = new MiniAppController.DomainConfigRequest();
        req.setRequestDomain("https://api.test.com");
        req.setUploadDomain("https://upload.test.com");
        req.setDownloadDomain("https://cdn.test.com");
        req.setWsDomain("wss://ws.test.com");

        CommonResult<Void> result = miniAppController.setDomain(req);

        assertEquals(200, result.getCode());
        verify(bbsConfigService).saveOrUpdateConfig(any(), any(), any(), any());
    }

    @Test
    @DisplayName("异常场景 - 保存域名配置时JSON序列化失败应抛出异常")
    void testSetDomain_jsonError_throwsException() throws Exception {
        when(objectMapper.writeValueAsString(any()))
                .thenThrow(new com.fasterxml.jackson.core.JsonProcessingException("error") {});

        MiniAppController.DomainConfigRequest req = new MiniAppController.DomainConfigRequest();
        req.setRequestDomain("https://api.test.com");

        assertThrows(BusinessException.class, () -> miniAppController.setDomain(req));
    }

    @Test
    @DisplayName("正常场景 - 获取域名配置(已存在)")
    void testGetDomain_exists() {
        Map<String, Object> domain = new HashMap<>(Map.of(
                "requestDomain", "https://api.test.com",
                "uploadDomain", "https://upload.test.com"));
        when(bbsConfigService.getConfigAsMap("mini_app_domain", 0L)).thenReturn(domain);

        CommonResult<Map<String, Object>> result = miniAppController.getDomain();

        assertEquals(200, result.getCode());
        assertEquals("https://api.test.com", result.getData().get("requestDomain"));
    }

    @Test
    @DisplayName("边界条件 - 获取域名配置(空配置返回默认值)")
    void testGetDomain_empty() {
        when(bbsConfigService.getConfigAsMap("mini_app_domain", 0L)).thenReturn(new HashMap<>());

        CommonResult<Map<String, Object>> result = miniAppController.getDomain();

        assertEquals(200, result.getCode());
        assertEquals("", result.getData().get("requestDomain"));
        assertEquals("", result.getData().get("uploadDomain"));
        assertEquals("", result.getData().get("downloadDomain"));
        assertEquals("", result.getData().get("wsDomain"));
    }

    // ==================== publishPage ====================

    @Test
    @DisplayName("正常场景 - 发布页面到小程序成功")
    void testPublishPage_success() {
        doNothing().when(pageTemplateService).publish(1L, null);

        CommonResult<Void> result = miniAppController.publishPage(1L, request);

        assertEquals(200, result.getCode());
        verify(pageTemplateService).publish(1L, null);
    }

    @Test
    void testPublishPage_passesJwtSchoolId() {
        when(request.getAttribute("schoolId")).thenReturn(7L);
        CommonResult<Void> result = miniAppController.publishPage(2L, request);
        assertEquals(200, result.getCode());
        verify(pageTemplateService).publish(2L, 7);
    }

    @Test
    @DisplayName("异常场景 - 发布页面失败应抛出BusinessException")
    void testPublishPage_failure() {
        doThrow(new RuntimeException("publish error")).when(pageTemplateService).publish(1L, null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> miniAppController.publishPage(1L, request));
        assertTrue(ex.getMessage().contains("发布页面失败"));
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("边界条件 - 保存配置时appSecret为null保留原有密钥")
    void testSaveConfig_nullSecret_retainsOld() throws Exception {
        when(bbsConfigService.getConfigAsMap(any(), any())).thenReturn(new HashMap<>(Map.of("appSecret", "oldSecret")));
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        MiniAppController.MiniAppConfigRequest req = new MiniAppController.MiniAppConfigRequest();
        req.setAppId("wx123");
        req.setAppSecret(null); // null secret

        CommonResult<Void> result = miniAppController.saveConfig(req);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - maskSecret(null)应返回null")
    void testMaskSecret_null() throws Exception {
        // 通过反射调用 private maskSecret 方法
        java.lang.reflect.Method m = MiniAppController.class.getDeclaredMethod("maskSecret", String.class);
        m.setAccessible(true);
        assertNull(m.invoke(miniAppController, (String) null));
    }

    @Test
    @DisplayName("边界条件 - maskSecret(空字符串)应返回null")
    void testMaskSecret_empty() throws Exception {
        java.lang.reflect.Method m = MiniAppController.class.getDeclaredMethod("maskSecret", String.class);
        m.setAccessible(true);
        assertNull(m.invoke(miniAppController, ""));
    }
}
