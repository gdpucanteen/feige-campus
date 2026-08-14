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
@SuppressWarnings({"unchecked", "varargs"})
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
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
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
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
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
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(new PayConfig());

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
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(new PayConfig());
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
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(new PayConfig());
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
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(new PayConfig());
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
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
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
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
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
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(new PayConfig());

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

    // ==================== 补全剩余分支 ====================

    @Test
    @DisplayName("testConfig - merchantId为null应返回未配置")
    void testTestConfig_merchantIdNull() {
        when(dynamicPayConfigManager.getMerchantId()).thenReturn(null);
        when(dynamicPayConfigManager.getApiV3Key()).thenReturn(null);
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);
        when(dynamicPayConfigManager.getActivePayway()).thenReturn(null);

        CommonResult<Map<String, Object>> result = payConfigController.testConfig();

        assertEquals(200, result.getCode());
        assertEquals("未配置", result.getData().get("merchantId"));
        assertEquals(false, result.getData().get("apiV3KeyConfigured"));
        assertEquals("WARNING", result.getData().get("status"));
    }

    @Test
    @DisplayName("testConfig - apiV3Key为空字符串")
    void testTestConfig_apiV3KeyEmpty() {
        when(dynamicPayConfigManager.getMerchantId()).thenReturn("mch001");
        when(dynamicPayConfigManager.getApiV3Key()).thenReturn("");
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);
        when(dynamicPayConfigManager.getActivePayway()).thenReturn("wechat");

        CommonResult<Map<String, Object>> result = payConfigController.testConfig();

        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("apiV3KeyConfigured"));
    }

    @Test
    @DisplayName("saveWechatConfig - appSecret为null和空字符串不更新")
    void testSaveWechatConfig_appSecretNullAndEmpty() {
        PayConfig existing = new PayConfig();
        existing.setAppSecret("oldSecret");
        existing.setApiV3Key("oldKey");
        when(payConfigService.getConfig("wechat")).thenReturn(existing);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        // appSecret = null, apiV3Key = ""
        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setAppSecret(null);
        req.setApiV3Key("");

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);

        assertEquals(200, result.getCode());
        assertEquals("oldSecret", existing.getAppSecret());
        assertEquals("oldKey", existing.getApiV3Key());
    }

    @Test
    @DisplayName("saveWechatConfig - 所有字段完整SDK就绪")
    void testSaveWechatConfig_allFieldsComplete_sdkReady() {
        PayConfig existing = new PayConfig();
        existing.setMchId("mch001");
        existing.setApiV3Key("apiV3KeyValue");
        existing.setMchSerialNo("serial001");
        existing.setPrivateKeyContent("privateKeyContent");
        when(payConfigService.getConfig("wechat")).thenReturn(existing);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();

        // SDK 就绪
        try {
            Class<?> jsapiServiceClass = Class.forName("com.wechat.pay.java.service.payments.jsapi.JsapiService");
            doReturn(org.mockito.Mockito.mock(jsapiServiceClass)).when(dynamicPayConfigManager).getJsapiService();
        } catch (ClassNotFoundException e) {
            throw new RuntimeException(e);
        }

        // verifyWechatConfig 中 payConfigService.getConfig("wechat") 也需要返回完整配置
        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId("mch001");
        dbConfig.setApiV3Key("apiV3KeyValue");
        dbConfig.setMchSerialNo("serial001");
        when(payConfigService.getConfig("wechat")).thenReturn(existing);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setAppSecret("newSecret123");
        req.setApiV3Key("newApiV3Key");
        req.setMchSerialNo("serial001");
        req.setEnabled(1);

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("allPassed"));
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig DB验证失败")
    void testSaveWechatConfig_verifyDbFailed() {
        PayConfig existing = new PayConfig();
        when(payConfigService.getConfig("wechat")).thenReturn(existing);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setEnabled(1);

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);

        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("dbVerified"));
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig 部分字段为空")
    void testSaveWechatConfig_verifyFieldsIncomplete() {
        PayConfig existing = new PayConfig();
        existing.setMchId("mch001");
        // apiV3Key, mchSerialNo, privateKeyContent 都为 null
        when(payConfigService.getConfig("wechat")).thenReturn(existing);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setEnabled(1);

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);

        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("fieldsComplete"));
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig 字段为空字符串")
    void testSaveWechatConfig_verifyFieldsEmptyString() {
        PayConfig existing = new PayConfig();
        existing.setMchId("");
        existing.setApiV3Key("");
        existing.setMchSerialNo("");
        existing.setPrivateKeyContent("");
        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId("mch001");
        dbConfig.setApiV3Key("apiV3Key");
        dbConfig.setMchSerialNo("serial001");
        when(payConfigService.getConfig("wechat")).thenReturn(existing, dbConfig);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("");
        req.setEnabled(1);

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("dbVerified"));
        assertEquals(false, result.getData().get("fieldsComplete"));
    }

    @Test
    @DisplayName("saveWechatConfig - appSecret为空字符串不更新")
    void testSaveWechatConfig_appSecretEmpty() {
        PayConfig existing = new PayConfig();
        existing.setAppSecret("oldSecret");
        existing.setApiV3Key("oldKey");
        when(payConfigService.getConfig("wechat")).thenReturn(existing);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setAppSecret("");
        req.setApiV3Key("newKey123");

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals("oldSecret", existing.getAppSecret());
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig allPassed为true")
    void testSaveWechatConfig_verifyAllPassed() {
        PayConfig existing = new PayConfig();
        existing.setMchId("mch001");
        existing.setApiV3Key("apiV3Key");
        existing.setMchSerialNo("serial001");
        existing.setPrivateKeyContent("privateKey");
        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId("mch001");
        dbConfig.setApiV3Key("apiV3Key");
        dbConfig.setMchSerialNo("serial001");
        when(payConfigService.getConfig("wechat")).thenReturn(existing, dbConfig);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();

        try {
            Class<?> jsapiServiceClass = Class.forName("com.wechat.pay.java.service.payments.jsapi.JsapiService");
            doReturn(org.mockito.Mockito.mock(jsapiServiceClass)).when(dynamicPayConfigManager).getJsapiService();
        } catch (ClassNotFoundException e) {
            throw new RuntimeException(e);
        }

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setMchSerialNo("serial001");
        req.setApiV3Key("apiV3Key");
        req.setEnabled(1);

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("dbVerified"));
        assertEquals(true, result.getData().get("sdkReady"));
        assertEquals(true, result.getData().get("fieldsComplete"));
        assertEquals(true, result.getData().get("allPassed"));
    }

    @Test
    @DisplayName("saveWechatConfig - DB验证通过但SDK不就绪")
    void testSaveWechatConfig_dbVerified_sdkNotReady() {
        PayConfig existing = new PayConfig();
        existing.setMchId("mch001");
        existing.setApiV3Key("apiV3Key");
        existing.setMchSerialNo("serial001");
        existing.setPrivateKeyContent("privateKey");
        when(payConfigService.getConfig("wechat")).thenReturn(existing);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setAppSecret("newSecret123");
        req.setApiV3Key("newApiV3Key");
        req.setMchSerialNo("serial001");
        req.setEnabled(1);

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("dbVerified"));
        assertEquals(false, result.getData().get("sdkReady"));
        assertEquals(false, result.getData().get("allPassed"));
    }

    @Test
    @DisplayName("getWechatConfig - appSecret为null和空字符串")
    void testGetWechatConfig_nullAndEmptySecret() {
        // null secret
        PayConfig config1 = new PayConfig();
        config1.setConfigType("wechat");
        config1.setAppSecret(null);
        when(payConfigService.getConfig("wechat")).thenReturn(config1);

        CommonResult<PayConfig> result1 = payConfigController.getWechatConfig();
        assertNull(result1.getData().getAppSecret());

        // empty secret
        PayConfig config2 = new PayConfig();
        config2.setConfigType("wechat");
        config2.setAppSecret("");
        when(payConfigService.getConfig("wechat")).thenReturn(config2);

        CommonResult<PayConfig> result2 = payConfigController.getWechatConfig();
        assertNull(result2.getData().getAppSecret());
    }

    @Test
    @DisplayName("getWechatConfig - privateKeyContent为null")
    void testGetWechatConfig_privateKeyNull() {
        PayConfig config = new PayConfig();
        config.setConfigType("wechat");
        config.setPrivateKeyContent(null);
        when(payConfigService.getConfig("wechat")).thenReturn(config);

        CommonResult<PayConfig> result = payConfigController.getWechatConfig();
        assertNull(result.getData().getPrivateKeyContent());
    }

    @Test
    @DisplayName("getTianqueConfig - merchantKey为null和短密钥")
    void testGetTianqueConfig_nullAndShortKey() {
        // null key
        PayConfig config1 = new PayConfig();
        config1.setConfigType("tianque");
        config1.setTianqueMerchantKey(null);
        when(payConfigService.getConfig("tianque")).thenReturn(config1);

        CommonResult<PayConfig> result1 = payConfigController.getTianqueConfig();
        assertNull(result1.getData().getTianqueMerchantKey());

        // short key (len <= 8)
        PayConfig config2 = new PayConfig();
        config2.setConfigType("tianque");
        config2.setTianqueMerchantKey("short");
        when(payConfigService.getConfig("tianque")).thenReturn(config2);

        CommonResult<PayConfig> result2 = payConfigController.getTianqueConfig();
        assertEquals("****", result2.getData().getTianqueMerchantKey());
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig DB返回null")
    void testSaveWechatConfig_verifyDbNull() {
        PayConfig existing = new PayConfig();
        existing.setMchId("mch001");
        existing.setApiV3Key("apiV3Key");
        existing.setMchSerialNo("serial001");
        existing.setPrivateKeyContent("privateKey");
        // 第一次 getConfig 返回 existing（用于 save），第二次返回 null（用于 verify）
        when(payConfigService.getConfig("wechat")).thenReturn(existing, (PayConfig) null);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("dbVerified"));
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig DB各字段为null")
    void testSaveWechatConfig_verifyDbFieldsNull() {
        PayConfig existing = new PayConfig();
        existing.setMchId("mch001");
        existing.setApiV3Key("apiV3Key");
        existing.setMchSerialNo("serial001");
        existing.setPrivateKeyContent("privateKey");

        // DB config with null fields
        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId(null);
        // 第一次返回 existing，第二次返回 dbConfig
        when(payConfigService.getConfig("wechat")).thenReturn(existing, dbConfig);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("dbVerified"));
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig DB apiV3Key为null")
    void testSaveWechatConfig_verifyDbApiV3KeyNull() {
        PayConfig existing = new PayConfig();
        existing.setMchId("mch001");
        existing.setApiV3Key("apiV3Key");
        existing.setMchSerialNo("serial001");
        existing.setPrivateKeyContent("privateKey");

        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId("mch001");
        dbConfig.setApiV3Key(null);
        when(payConfigService.getConfig("wechat")).thenReturn(existing, dbConfig);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("dbVerified"));
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig DB mchSerialNo为null")
    void testSaveWechatConfig_verifyDbSerialNull() {
        PayConfig existing = new PayConfig();
        existing.setMchId("mch001");
        existing.setApiV3Key("apiV3Key");
        existing.setMchSerialNo("serial001");
        existing.setPrivateKeyContent("privateKey");

        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId("mch001");
        dbConfig.setApiV3Key("apiV3Key");
        dbConfig.setMchSerialNo(null);
        when(payConfigService.getConfig("wechat")).thenReturn(existing, dbConfig);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("dbVerified"));
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig config mchId为null")
    void testSaveWechatConfig_verifyConfigMchIdNull() {
        PayConfig existing = new PayConfig();
        existing.setMchId(null);
        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId("mch001");
        dbConfig.setApiV3Key("apiV3Key");
        dbConfig.setMchSerialNo("serial001");
        when(payConfigService.getConfig("wechat")).thenReturn(existing, dbConfig);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("fieldsComplete"));
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig config apiV3Key为null")
    void testSaveWechatConfig_verifyConfigApiV3KeyNull() {
        PayConfig existing = new PayConfig();
        existing.setMchId("mch001");
        existing.setApiV3Key(null);
        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId("mch001");
        dbConfig.setApiV3Key("apiV3Key");
        dbConfig.setMchSerialNo("serial001");
        when(payConfigService.getConfig("wechat")).thenReturn(existing, dbConfig);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("fieldsComplete"));
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig config mchSerialNo为null")
    void testSaveWechatConfig_verifyConfigSerialNull() {
        PayConfig existing = new PayConfig();
        existing.setMchId("mch001");
        existing.setApiV3Key("apiV3Key");
        existing.setMchSerialNo(null);
        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId("mch001");
        dbConfig.setApiV3Key("apiV3Key");
        dbConfig.setMchSerialNo("serial001");
        when(payConfigService.getConfig("wechat")).thenReturn(existing, dbConfig);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("fieldsComplete"));
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig config privateKeyContent为null")
    void testSaveWechatConfig_verifyConfigPrivateKeyNull() {
        PayConfig existing = new PayConfig();
        existing.setMchId("mch001");
        existing.setApiV3Key("apiV3Key");
        existing.setMchSerialNo("serial001");
        existing.setPrivateKeyContent(null);
        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId("mch001");
        dbConfig.setApiV3Key("apiV3Key");
        dbConfig.setMchSerialNo("serial001");
        when(payConfigService.getConfig("wechat")).thenReturn(existing, dbConfig);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("fieldsComplete"));
    }

    @Test
    @DisplayName("saveWechatConfig - enabled为null应默认1")
    void testSaveWechatConfig_enabledNull() {
        PayConfig existing = new PayConfig();
        when(payConfigService.getConfig("wechat")).thenReturn(existing);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setEnabled(null);

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(1, existing.getEnabled());
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig mchId非空但apiV3Key空字符串")
    void testSaveWechatConfig_verifyApiV3KeyEmpty() {
        PayConfig existing = new PayConfig();
        existing.setApiV3Key("");
        existing.setPrivateKeyContent("privateKey");
        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId("mch001");
        dbConfig.setApiV3Key("apiV3Key");
        dbConfig.setMchSerialNo("serial001");
        when(payConfigService.getConfig("wechat")).thenReturn(existing, dbConfig);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setMchSerialNo("serial001");
        req.setEnabled(1);

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("dbVerified"));
        assertEquals(false, result.getData().get("fieldsComplete"));
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig mchId和apiV3Key非空但mchSerialNo空字符串")
    void testSaveWechatConfig_verifyMchSerialNoEmpty() {
        PayConfig existing = new PayConfig();
        existing.setApiV3Key("apiV3Key");
        existing.setPrivateKeyContent("privateKey");
        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId("mch001");
        dbConfig.setApiV3Key("apiV3Key");
        dbConfig.setMchSerialNo("serial001");
        when(payConfigService.getConfig("wechat")).thenReturn(existing, dbConfig);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setMchSerialNo("");
        req.setEnabled(1);

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("dbVerified"));
        assertEquals(false, result.getData().get("fieldsComplete"));
    }

    @Test
    @DisplayName("saveWechatConfig - verifyWechatConfig 前三字段非空但privateKeyContent空字符串")
    void testSaveWechatConfig_verifyPrivateKeyEmpty() {
        PayConfig existing = new PayConfig();
        existing.setApiV3Key("apiV3Key");
        existing.setPrivateKeyContent("");
        PayConfig dbConfig = new PayConfig();
        dbConfig.setMchId("mch001");
        dbConfig.setApiV3Key("apiV3Key");
        dbConfig.setMchSerialNo("serial001");
        when(payConfigService.getConfig("wechat")).thenReturn(existing, dbConfig);
        when(payConfigService.saveConfig(any(PayConfig.class))).thenReturn(existing);
        doNothing().when(dynamicPayConfigManager).refresh();
        when(dynamicPayConfigManager.getJsapiService()).thenReturn(null);

        PayConfigController.WechatConfigRequest req = new PayConfigController.WechatConfigRequest();
        req.setAppId("wx123");
        req.setMchId("mch001");
        req.setMchSerialNo("serial001");
        req.setEnabled(1);

        CommonResult<Map<String, Object>> result = payConfigController.saveWechatConfig(req);
        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("dbVerified"));
        assertEquals(false, result.getData().get("fieldsComplete"));
    }
}
