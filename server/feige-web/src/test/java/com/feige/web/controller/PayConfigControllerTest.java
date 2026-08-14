package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.domain.payment.entity.PayConfig;
import com.feige.service.domain.payment.service.PayConfigService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockMultipartFile;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("支付配置管理控制器测试")
class PayConfigControllerTest {

    @InjectMocks
    private PayConfigController payConfigController;

    @Mock
    private PayConfigService payConfigService;
    @Mock
    private DynamicPayConfigManager dynamicPayConfigManager;

    @Test
    @DisplayName("正常场景 - 获取微信支付配置(已配置)")
    void testGetWechatConfig_configured() {
        PayConfig config = new PayConfig();
        config.setId(1L);
        config.setConfigType("wechat");
        config.setAppId("wx123");
        config.setAppSecret("secret1234567890");
        config.setEnabled(1);
        when(payConfigService.getConfig("wechat")).thenReturn(config);

        CommonResult<PayConfig> result = payConfigController.getWechatConfig();

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertTrue(result.getData().getAppSecret().contains("****"));
    }

    @Test
    @DisplayName("边界条件 - 微信支付配置不存在")
    void testGetWechatConfig_notFound() {
        when(payConfigService.getConfig("wechat")).thenReturn(null);

        CommonResult<PayConfig> result = payConfigController.getWechatConfig();

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getEnabled());
    }

    @Test
    @DisplayName("正常场景 - 保存微信支付配置")
    void testSaveWechatConfig_success() {
        PayConfig existing = new PayConfig();
        when(payConfigService.getConfig("wechat")).thenReturn(existing);
        when(payConfigService.saveConfig(any())).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setAppSecret("newSecret");
        req.setApiV3Key("newKey");
        req.setMchSerialNo("serial001");

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 保存微信配置时脱敏值不覆盖")
    void testSaveWechatConfig_maskedSecret_notOverwritten() {
        PayConfig existing = new PayConfig();
        existing.setAppSecret("oldSecret");
        existing.setApiV3Key("oldKey");
        when(payConfigService.getConfig("wechat")).thenReturn(existing);
        when(payConfigService.saveConfig(any())).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setAppSecret("wx12****90ab");
        req.setApiV3Key("key1****key2");

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);

        assertEquals(200, result.getCode());
        // 验证 oldSecret 和 oldKey 没有被覆盖
        assertEquals("oldSecret", existing.getAppSecret());
        assertEquals("oldKey", existing.getApiV3Key());
    }

    @Test
    @DisplayName("正常场景 - 上传商户私钥文件")
    void testUploadPrivateKey_success() {
        String pemContent = "-----BEGIN PRIVATE KEY-----\nsomeKeyData\n-----END PRIVATE KEY-----";
        MockMultipartFile file = new MockMultipartFile("file", "key.pem", "application/octet-stream", pemContent.getBytes());

        when(payConfigService.getConfig("wechat")).thenReturn(new PayConfig());
        when(payConfigService.saveConfig(any())).thenReturn(new PayConfig());

        CommonResult<Map<String, Object>> result = payConfigController.uploadPrivateKey(file);

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("uploaded"));
    }

    @Test
    @DisplayName("参数校验 - 私钥文件为空")
    void testUploadPrivateKey_emptyFile() {
        MockMultipartFile file = new MockMultipartFile("file", "key.pem", "application/octet-stream", "".getBytes());

        CommonResult<Map<String, Object>> result = payConfigController.uploadPrivateKey(file);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 私钥文件过大")
    void testUploadPrivateKey_fileTooLarge() {
        byte[] largeBytes = new byte[101 * 1024]; // 101KB
        MockMultipartFile file = new MockMultipartFile("file", "key.pem", "application/octet-stream", largeBytes);

        CommonResult<Map<String, Object>> result = payConfigController.uploadPrivateKey(file);

        assertEquals(60001, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 非PEM格式文件")
    void testUploadPrivateKey_wrongFormat() {
        MockMultipartFile file = new MockMultipartFile("file", "key.txt", "text/plain", "not a pem".getBytes());

        CommonResult<Map<String, Object>> result = payConfigController.uploadPrivateKey(file);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取随行付配置")
    void testGetTianqueConfig_success() {
        PayConfig config = new PayConfig();
        config.setConfigType("tianque");
        config.setTianqueMerchantKey("merchantKey123456");
        config.setEnabled(1);
        when(payConfigService.getConfig("tianque")).thenReturn(config);

        CommonResult<PayConfig> result = payConfigController.getTianqueConfig();

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 保存随行付配置")
    void testSaveTianqueConfig_success() {
        when(payConfigService.getConfig("tianque")).thenReturn(new PayConfig());
        when(payConfigService.saveConfig(any())).thenReturn(new PayConfig());
        doNothing().when(dynamicPayConfigManager).refresh();

        PayConfigController.TianqueConfigRequest req = new PayConfigController.TianqueConfigRequest();
        req.setMerchantKey("newKey123");
        req.setEnabled(1);

        CommonResult<Map<String, Object>> result = payConfigController.saveTianqueConfig(req);

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("saved"));
    }

    @Test
    @DisplayName("正常场景 - 测试支付配置")
    void testTestConfig_success() {
        when(dynamicPayConfigManager.getMerchantId()).thenReturn("mch001");
        when(dynamicPayConfigManager.getApiV3Key()).thenReturn("key123");
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);
        when(dynamicPayConfigManager.getActivePayway()).thenReturn("wechat");

        CommonResult<Map<String, Object>> result = payConfigController.testConfig();

        assertEquals(200, result.getCode());
        assertEquals("WARNING", result.getData().get("status"));
    }

    // ==================== 补全分支测试 ====================

    @Test
    @DisplayName("正常场景 - 测试支付配置SDK就绪")
    void testTestConfig_sdkReady() {
        when(dynamicPayConfigManager.getMerchantId()).thenReturn("mch001");
        when(dynamicPayConfigManager.getApiV3Key()).thenReturn("key123");
        // JsapiService 类在 feige-service 传递依赖中，用反射 mock 避免编译期依赖
        try {
            Class<?> jsapiServiceClass = Class.forName("com.wechat.pay.java.service.payments.jsapi.JsapiService");
            doReturn(org.mockito.Mockito.mock(jsapiServiceClass)).when(dynamicPayConfigManager).getJsapiService();
        } catch (ClassNotFoundException e) {
            throw new RuntimeException(e);
        }
        when(dynamicPayConfigManager.getActivePayway()).thenReturn("wechat");

        CommonResult<Map<String, Object>> result = payConfigController.testConfig();

        assertEquals(200, result.getCode());
        assertEquals("SUCCESS", result.getData().get("status"));
    }

    @Test
    @DisplayName("正常场景 - 获取微信配置含私钥已上传")
    void testGetWechatConfig_withPrivateKey() {
        PayConfig config = new PayConfig();
        config.setConfigType("wechat");
        config.setAppId("wx123");
        config.setAppSecret("short");
        config.setPrivateKeyContent("base64keycontent");
        config.setEnabled(1);
        when(payConfigService.getConfig("wechat")).thenReturn(config);

        CommonResult<PayConfig> result = payConfigController.getWechatConfig();

        assertEquals(200, result.getCode());
        assertEquals("已上传", result.getData().getPrivateKeyContent());
        assertEquals("****", result.getData().getAppSecret()); // short secret (len<=8) -> ****
    }

    @Test
    @DisplayName("正常场景 - 保存微信配置config为null时创建")
    void testSaveWechatConfig_configNull() {
        when(payConfigService.getConfig("wechat")).thenReturn(null);
        when(payConfigService.saveConfig(any())).thenReturn(new PayConfig());
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setEnabled(null);

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 保存随行付配置config为null时创建")
    void testSaveTianqueConfig_configNull() {
        when(payConfigService.getConfig("tianque")).thenReturn(null);
        when(payConfigService.saveConfig(any())).thenReturn(new PayConfig());
        doNothing().when(dynamicPayConfigManager).refresh();

        PayConfigController.TianqueConfigRequest req = new PayConfigController.TianqueConfigRequest();
        req.setMerchantKey("");
        req.setEnabled(null);

        CommonResult<Map<String, Object>> result = payConfigController.saveTianqueConfig(req);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().get("enabled"));
    }

    @Test
    @DisplayName("正常场景 - 保存随行付配置merchantKey为null不更新")
    void testSaveTianqueConfig_merchantKeyNull() {
        PayConfig existing = new PayConfig();
        existing.setTianqueMerchantKey("oldKey");
        when(payConfigService.getConfig("tianque")).thenReturn(existing);
        when(payConfigService.saveConfig(any())).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();

        PayConfigController.TianqueConfigRequest req = new PayConfigController.TianqueConfigRequest();
        req.setMerchantKey(null);
        req.setEnabled(0);

        CommonResult<Map<String, Object>> result = payConfigController.saveTianqueConfig(req);

        assertEquals(200, result.getCode());
        assertEquals("oldKey", existing.getTianqueMerchantKey());
    }

    @Test
    @DisplayName("正常场景 - 保存随行付配置脱敏key不覆盖")
    void testSaveTianqueConfig_maskedKey() {
        PayConfig existing = new PayConfig();
        existing.setTianqueMerchantKey("oldKey");
        when(payConfigService.getConfig("tianque")).thenReturn(existing);
        when(payConfigService.saveConfig(any())).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();

        PayConfigController.TianqueConfigRequest req = new PayConfigController.TianqueConfigRequest();
        req.setMerchantKey("old****key");
        req.setEnabled(1);

        CommonResult<Map<String, Object>> result = payConfigController.saveTianqueConfig(req);

        assertEquals(200, result.getCode());
        assertEquals("oldKey", existing.getTianqueMerchantKey());
    }

    @Test
    @DisplayName("正常场景 - 上传私钥config为null时创建")
    void testUploadPrivateKey_configNull() {
        String pemContent = "-----BEGIN PRIVATE KEY-----\ndata\n-----END PRIVATE KEY-----";
        MockMultipartFile file = new MockMultipartFile("file", "key.pem", "application/octet-stream", pemContent.getBytes());

        when(payConfigService.getConfig("wechat")).thenReturn(null);
        when(payConfigService.saveConfig(any())).thenReturn(new PayConfig());

        CommonResult<Map<String, Object>> result = payConfigController.uploadPrivateKey(file);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("异常场景 - 上传私钥读取失败")
    void testUploadPrivateKey_readFailure() throws Exception {
        MockMultipartFile file = mock(MockMultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getSize()).thenReturn(100L);
        when(file.getBytes()).thenThrow(new RuntimeException("读取失败"));

        CommonResult<Map<String, Object>> result = payConfigController.uploadPrivateKey(file);

        assertEquals(500, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取随行付配置不存在")
    void testGetTianqueConfig_notFound() {
        when(payConfigService.getConfig("tianque")).thenReturn(null);

        CommonResult<PayConfig> result = payConfigController.getTianqueConfig();

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getEnabled());
    }
}
