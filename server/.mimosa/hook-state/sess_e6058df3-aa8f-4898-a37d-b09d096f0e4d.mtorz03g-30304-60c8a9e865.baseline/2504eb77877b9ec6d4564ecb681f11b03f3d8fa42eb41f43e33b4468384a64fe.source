package com.feige.service;

import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.payment.entity.PayConfig;
import com.feige.service.domain.payment.service.PayConfigService;
import com.wechat.pay.java.core.Config;
import com.wechat.pay.java.core.RSAAutoCertificateConfig;
import com.wechat.pay.java.core.http.DefaultHttpClientBuilder;
import com.wechat.pay.java.service.payments.jsapi.JsapiService;
import com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentConfigCoverageTest {
    @Mock PayConfigService payConfigService;

    @Test
    void dynamicManagerRefreshesMerchantFieldsAndClearsSdkWhenProviderIsUnavailable() throws Exception {
        WeChatProperties properties = new WeChatProperties();
        PayConfig db = new PayConfig().setEnabled(1).setAppId("db-app").setAppSecret("db-secret")
                .setMchId("db-mch").setApiV3Key("12345678901234567890123456789012")
                .setMchSerialNo("serial").setNotifyUrl("https://notify")
                .setRefundNotifyUrl("https://refund").setTransferNotifyUrl("https://transfer")
                .setPrivateKeyContent(base64Pem());
        when(payConfigService.getConfig("wechat")).thenReturn(db);
        when(payConfigService.getConfig("tianque")).thenReturn(null);

        DynamicPayConfigManager manager = new DynamicPayConfigManager(payConfigService, properties);
        try (MockedConstruction<DefaultHttpClientBuilder> ignored = mockConstruction(DefaultHttpClientBuilder.class,
                (builder, context) -> {
                    when(builder.newInstance()).thenReturn(builder);
                    when(builder.config(any())).thenReturn(builder);
                    when(builder.credential(any())).thenReturn(builder);
                    when(builder.validator(any())).thenReturn(builder);
                    when(builder.build()).thenThrow(new IllegalStateException("provider unavailable"));
                })) {
            manager.init();
        }

        assertEquals("db-mch", manager.getMerchantId());
        assertEquals("12345678901234567890123456789012", manager.getApiV3Key());
        // The SDK attempts certificate discovery against the live WeChat endpoint;
        // the test still verifies the real configuration path without requiring network.
        assertNull(manager.getSdkConfig());
        assertNull(manager.getJsapiService());
        assertNull(manager.getJsapiServiceExtension());
        assertEquals("db-app", properties.getApp().getId());
        assertEquals("https://transfer", properties.getMch().getTransferNotifyUrl());
    }

    @Test
    void dynamicManagerHandlesClasspathKeyFailureAndClearsTianqueState() throws Exception {
        WeChatProperties properties = new WeChatProperties();
        properties.getMch().setPrivateKeyPath("classpath:/missing-payment-key.pem");
        properties.getMch().setId("mch");
        properties.getMch().setApiV3Key("key");
        properties.getMch().setMchSerialNo("serial");
        PayConfig tianque = new PayConfig().setEnabled(1).setTianqueMerchantKey("secret");
        when(payConfigService.getConfig("wechat")).thenReturn(null);
        when(payConfigService.getConfig("tianque")).thenReturn(tianque, new PayConfig().setEnabled(0));

        DynamicPayConfigManager manager = new DynamicPayConfigManager(payConfigService, properties);
        manager.refresh();
        assertEquals("secret", manager.getTianqueMerchantKey());
        assertNull(manager.getSdkConfig());
        manager.refresh();
        assertNull(manager.getTianqueMerchantKey());
    }

    @Test
    void wechatPayConfigDelegatesBeansAndReturnsFallbacks() {
        DynamicPayConfigManager manager = mock(DynamicPayConfigManager.class);
        WeChatProperties properties = new WeChatProperties();
        properties.getMch().setId("fallback-mch");
        WeChatPayConfig config = new WeChatPayConfig(manager, properties);
        when(manager.getMerchantId()).thenReturn(null);
        when(manager.getApiV3Key()).thenReturn("api-key");
        when(manager.getJsapiService()).thenReturn(null);
        when(manager.getJsapiServiceExtension()).thenReturn(null);
        when(manager.getSdkConfig()).thenReturn(null);
        when(manager.getTianqueMerchantKey()).thenReturn("tianque");

        assertEquals("fallback-mch", config.getMerchantId());
        assertEquals("api-key", config.getApiV3Key());
        assertNull(config.getRefundService());
        assertNull(config.jsapiService());
        assertNull(config.jsapiServiceExtension());
        assertNull(config.getJsapiService());
        assertNull(config.getJsapiServiceExtension());
        assertNull(config.getSdkConfig());
        assertEquals("tianque", config.getTianqueMerchantKey());
    }

    @Test
    void blankDatabasePrivateKeyMustNotDeleteStaticPrivateKey() throws Exception {
        Path staticKey = Files.createTempFile("feige-static-wechat-", ".pem");
        Files.writeString(staticKey, "static-key");
        try {
            WeChatProperties properties = new WeChatProperties();
            properties.getMch().setPrivateKeyPath(staticKey.toString());
            PayConfig db = new PayConfig().setEnabled(1)
                    .setMchId("db-mch").setApiV3Key("db-api-key").setMchSerialNo("serial")
                    .setPrivateKeyContent("");
            when(payConfigService.getConfig("wechat")).thenReturn(db);
            when(payConfigService.getConfig("tianque")).thenReturn(null);

            RSAAutoCertificateConfig sdkConfig = mock(RSAAutoCertificateConfig.class);
            JsapiService jsapiService = mock(JsapiService.class);
            JsapiServiceExtension jsapiServiceExtension = mock(JsapiServiceExtension.class);
            try (MockedConstruction<com.wechat.pay.java.core.RSAAutoCertificateConfig.Builder> configs =
                         mockConstruction(com.wechat.pay.java.core.RSAAutoCertificateConfig.Builder.class,
                                 (builder, context) -> {
                                     when(builder.merchantId(anyString())).thenReturn(builder);
                                     when(builder.privateKeyFromPath(anyString())).thenReturn(builder);
                                     when(builder.merchantSerialNumber(anyString())).thenReturn(builder);
                                     when(builder.apiV3Key(anyString())).thenReturn(builder);
                                     when(builder.build()).thenReturn(sdkConfig);
                                 });
                 MockedConstruction<JsapiService.Builder> jsapiBuilders = mockConstruction(JsapiService.Builder.class,
                         (builder, context) -> {
                             when(builder.config(any())).thenReturn(builder);
                             when(builder.build()).thenReturn(jsapiService);
                         });
                 MockedConstruction<JsapiServiceExtension.Builder> extensionBuilders =
                         mockConstruction(JsapiServiceExtension.Builder.class,
                                 (builder, context) -> {
                                     when(builder.config(any())).thenReturn(builder);
                                     when(builder.build()).thenReturn(jsapiServiceExtension);
                                 })) {
                new DynamicPayConfigManager(payConfigService, properties).refresh();
            }

            assertTrue(Files.exists(staticKey));
        } finally {
            Files.deleteIfExists(staticKey);
        }
    }

    @Test
    void failedRefreshMustNotExposePreviousMerchantCache() {
        WeChatProperties properties = new WeChatProperties();
        properties.getMch().setId("current-mch");
        properties.getMch().setApiV3Key("current-api-key");
        properties.getMch().setMchSerialNo("");
        when(payConfigService.getConfig("wechat")).thenReturn(new PayConfig().setEnabled(0));
        when(payConfigService.getConfig("tianque")).thenReturn(null);

        DynamicPayConfigManager manager = new DynamicPayConfigManager(payConfigService, properties);
        ReflectionTestUtils.setField(manager, "cachedMchId", "previous-mch");
        ReflectionTestUtils.setField(manager, "cachedApiV3Key", "previous-api-key");

        manager.refresh();

        assertEquals("current-mch", manager.getMerchantId());
        assertEquals("current-api-key", manager.getApiV3Key());
    }

    private static String base64Pem() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        byte[] der = generator.generateKeyPair().getPrivate().getEncoded();
        String encoded = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der);
        String pem = "-----BEGIN PRIVATE KEY-----\n" + encoded + "\n-----END PRIVATE KEY-----\n";
        return Base64.getEncoder().encodeToString(pem.getBytes(StandardCharsets.UTF_8));
    }
}
