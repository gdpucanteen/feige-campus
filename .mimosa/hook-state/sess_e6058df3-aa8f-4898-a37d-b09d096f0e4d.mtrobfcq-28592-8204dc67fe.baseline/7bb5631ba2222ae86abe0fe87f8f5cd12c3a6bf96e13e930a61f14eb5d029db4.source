package com.feige.service;

import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.payment.entity.PayConfig;
import com.feige.service.domain.payment.service.PayConfigService;
import com.wechat.pay.java.core.Config;
import com.wechat.pay.java.core.RSAAutoCertificateConfig;
import com.wechat.pay.java.service.payments.jsapi.JsapiService;
import com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * DynamicPayConfigManager.refresh 全分支：DB 配置 / 静态回退 / SDK 初始化成功与失败 /
 * resolvePrivateKeyPath 三种来源（base64 / classpath / 普通路径）/ 天犬配置
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DynamicPayConfigManagerCoverageTest {

    @Mock private PayConfigService payConfigService;

    private WeChatProperties props;

    @BeforeEach
    void setUp() {
        props = new WeChatProperties();
        props.getApp().setId("app1");
        props.getApp().setSecret("sec1");
        props.getMch().setId("mch1");
        props.getMch().setApiV3Key("v3key");
        props.getMch().setMchSerialNo("SERIAL1");
        props.getMch().setPrivateKeyPath("classpath:test-wechat-key.pem");
        props.getMch().setNotifyUrl("http://n");
        props.getMch().setRefundNotifyUrl("http://rn");
        props.getMch().setTransferNotifyUrl("http://tn");
    }

    private PayConfig dbConfig(String content) {
        return new PayConfig()
                .setEnabled(1).setAppId("db-app").setAppSecret("db-sec").setMchId("dbmch")
                .setApiV3Key("dbv3").setMchSerialNo("DBSER").setPrivateKeyContent(content)
                .setNotifyUrl("http://dbn").setRefundNotifyUrl("http://dbrn").setTransferNotifyUrl("http://dbtn");
    }

    @Test
    void refresh_dbReadFailsFallsBackStaticUnconfigured() {
        when(payConfigService.getConfig("wechat")).thenThrow(new IllegalStateException("db down"));
        when(payConfigService.getConfig("tianque")).thenReturn(null);
        DynamicPayConfigManager mgr = new DynamicPayConfigManager(payConfigService, props);
        mgr.refresh();
        assertNull(mgr.getJsapiService());
        assertNull(mgr.getJsapiServiceExtension());
        assertNull(mgr.getTianqueMerchantKey());
        assertEquals("mch1", mgr.getMerchantId());
        assertEquals("v3key", mgr.getApiV3Key());
    }

    @Test
    void refresh_staticFallbackWithoutSdk() {
        WeChatProperties empty = new WeChatProperties();
        empty.getMch().setId("");
        empty.getMch().setApiV3Key("");
        empty.getMch().setMchSerialNo(null);
        when(payConfigService.getConfig("wechat")).thenReturn(null);
        when(payConfigService.getConfig("tianque")).thenReturn(null);
        DynamicPayConfigManager mgr = new DynamicPayConfigManager(payConfigService, empty);
        mgr.refresh();
        assertNull(mgr.getJsapiService());
        assertEquals("", mgr.getMerchantId());
        assertEquals("", mgr.getApiV3Key());
    }

    @Test
    void refresh_dbConfigBase64SdkInitFailsCleansTemp() {
        String b64 = Base64.getEncoder().encodeToString("not-a-real-private-key".getBytes());
        PayConfig cfg = dbConfig(b64);
        when(payConfigService.getConfig("wechat")).thenReturn(cfg);
        when(payConfigService.getConfig("tianque")).thenReturn(null);
        DynamicPayConfigManager mgr = new DynamicPayConfigManager(payConfigService, props);
        mgr.refresh();
        // 数据库配置已写回 properties
        assertEquals("dbmch", props.getMch().getId());
        assertEquals("dbv3", props.getMch().getApiV3Key());
        // 私钥无效 → SDK 初始化失败 → refs 清空
        assertNull(mgr.getJsapiService());
        assertNull(mgr.getJsapiServiceExtension());
        assertNull(((java.util.concurrent.atomic.AtomicReference<?>) ReflectionTestUtils.getField(mgr, "sdkConfigRef")).get());
    }

    @Test
    void refresh_dbConfigMissingContentUsesClasspathKey() {
        PayConfig cfg = dbConfig(null);
        when(payConfigService.getConfig("wechat")).thenReturn(cfg);
        when(payConfigService.getConfig("tianque")).thenReturn(null);
        DynamicPayConfigManager mgr = new DynamicPayConfigManager(payConfigService, props);
        mgr.refresh();
        // classpath 私钥内容无效 → SDK 失败 → refs 空
        assertNull(mgr.getJsapiService());
        assertNull(mgr.getJsapiServiceExtension());
    }

    @Test
    void refresh_plainPrivateKeyPath() {
        PayConfig cfg = dbConfig(null);
        props.getMch().setPrivateKeyPath("file:///definitely-missing.pem");
        when(payConfigService.getConfig("wechat")).thenReturn(cfg);
        when(payConfigService.getConfig("tianque")).thenReturn(null);
        DynamicPayConfigManager mgr = new DynamicPayConfigManager(payConfigService, props);
        mgr.refresh();
        assertNull(mgr.getJsapiService());
    }

    @Test
    void refresh_sdkSuccessWithMockedBuilders() {
        PayConfig cfg = dbConfig(null);
        when(payConfigService.getConfig("wechat")).thenReturn(cfg);
        PayConfig tianque = new PayConfig().setEnabled(1).setTianqueMerchantKey("tk-123");
        when(payConfigService.getConfig("tianque")).thenReturn(tianque);

        RSAAutoCertificateConfig sdkConfig = mock(RSAAutoCertificateConfig.class);
        JsapiService jsapi = mock(JsapiService.class);
        JsapiServiceExtension extension = mock(JsapiServiceExtension.class);
        try (MockedConstruction<RSAAutoCertificateConfig.Builder> cfgBuilder =
                     mockConstruction(RSAAutoCertificateConfig.Builder.class,
                             (mock, ctx) -> {
                                 when(mock.merchantId(anyString())).thenReturn(mock);
                                 when(mock.privateKeyFromPath(anyString())).thenReturn(mock);
                                 when(mock.merchantSerialNumber(anyString())).thenReturn(mock);
                                 when(mock.apiV3Key(anyString())).thenReturn(mock);
                                 when(mock.build()).thenReturn(sdkConfig);
                             });
             MockedConstruction<JsapiService.Builder> jsapiBuilder =
                     mockConstruction(JsapiService.Builder.class,
                             (mock, ctx) -> {
                                 when(mock.config(any(Config.class))).thenReturn(mock);
                                 when(mock.build()).thenReturn(jsapi);
                             });
             MockedConstruction<JsapiServiceExtension.Builder> extBuilder =
                     mockConstruction(JsapiServiceExtension.Builder.class,
                             (mock, ctx) -> {
                                 when(mock.config(any(Config.class))).thenReturn(mock);
                                 when(mock.build()).thenReturn(extension);
                             })) {

            DynamicPayConfigManager mgr = new DynamicPayConfigManager(payConfigService, props);
            mgr.refresh();
            assertSame(jsapi, mgr.getJsapiService());
            assertSame(extension, mgr.getJsapiServiceExtension());
            assertEquals("tk-123", mgr.getTianqueMerchantKey());
            assertEquals("dbmch", mgr.getMerchantId());
            assertEquals("dbv3", mgr.getApiV3Key());
        }
    }

    @Test
    void refresh_dbDisabledUsesStatic() {
        PayConfig cfg = new PayConfig().setEnabled(0);
        when(payConfigService.getConfig("wechat")).thenReturn(cfg);
        when(payConfigService.getConfig("tianque")).thenReturn(null);
        DynamicPayConfigManager mgr = new DynamicPayConfigManager(payConfigService, props);
        mgr.refresh();
        assertEquals("mch1", mgr.getMerchantId());
        assertNull(mgr.getJsapiService());
    }
}
