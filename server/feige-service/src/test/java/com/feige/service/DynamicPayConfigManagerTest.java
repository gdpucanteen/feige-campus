package com.feige.service;

import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.payment.entity.PayConfig;
import com.feige.service.domain.payment.service.PayConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DynamicPayConfigManagerTest {

    @Mock
    private PayConfigService payConfigService;

    private WeChatProperties properties;
    private DynamicPayConfigManager manager;

    @BeforeEach
    void setUp() {
        properties = new WeChatProperties();
        properties.getMch().setId("static-mch");
        properties.getMch().setApiV3Key("static-key");
        properties.getMch().setMchSerialNo("static-serial");
        manager = new DynamicPayConfigManager(payConfigService, properties);
    }

    @Test
    void refreshFallsBackToStaticConfigWhenDatabaseConfigMissing() {
        when(payConfigService.getConfig("wechat")).thenReturn(null);
        when(payConfigService.getConfig("tianque")).thenReturn(null);

        manager.refresh();

        assertEquals("static-mch", manager.getMerchantId());
        assertEquals("static-key", manager.getApiV3Key());
        assertNull(manager.getSdkConfig());
        assertNull(manager.getJsapiService());
        verify(payConfigService).getConfig("wechat");
        verify(payConfigService).getConfig("tianque");
    }

    @Test
    void refreshKeepsProcessHealthyWhenDatabaseReadFailsAndLoadsTianqueKey() {
        when(payConfigService.getConfig("wechat")).thenThrow(new IllegalStateException("db unavailable"));
        PayConfig tianque = new PayConfig().setEnabled(1).setTianqueMerchantKey("tianque-secret");
        when(payConfigService.getConfig("tianque")).thenReturn(tianque);

        manager.refresh();

        assertEquals("tianque-secret", manager.getTianqueMerchantKey());
        assertEquals("static-mch", manager.getMerchantId());
    }

    @Test
    void refreshClearsTianqueKeyWhenConfigDisabledOrMissing() {
        when(payConfigService.getConfig("wechat")).thenReturn(null);
        when(payConfigService.getConfig("tianque"))
                .thenReturn(new PayConfig().setEnabled(1).setTianqueMerchantKey("one"))
                .thenReturn(new PayConfig().setEnabled(0).setTianqueMerchantKey("two"));

        manager.refresh();
        assertEquals("one", manager.getTianqueMerchantKey());
        manager.refresh();
        assertNull(manager.getTianqueMerchantKey());
    }

    @Test
    void databaseConfigUpdatesPropertiesAndClearsSdkWhenPrivateKeyIsInvalid() {
        PayConfig db = new PayConfig().setEnabled(1)
                .setAppId("db-app").setAppSecret("db-secret")
                .setMchId("db-mch").setApiV3Key("db-key").setMchSerialNo("db-serial")
                .setNotifyUrl("https://notify").setRefundNotifyUrl("https://refund")
                .setTransferNotifyUrl("https://transfer")
                .setPrivateKeyContent(Base64.getEncoder().encodeToString("not-a-private-key".getBytes(StandardCharsets.UTF_8)));
        when(payConfigService.getConfig("wechat")).thenReturn(db);
        when(payConfigService.getConfig("tianque")).thenReturn(null);

        manager.refresh();

        assertEquals("db-app", properties.getApp().getId());
        assertEquals("db-secret", properties.getApp().getSecret());
        assertEquals("db-mch", properties.getMch().getId());
        assertEquals("db-key", properties.getMch().getApiV3Key());
        assertEquals("https://notify", properties.getMch().getNotifyUrl());
        assertNull(manager.getSdkConfig());
        assertNull(manager.getJsapiService());
        assertNull(manager.getJsapiServiceExtension());
        assertEquals("db-mch", manager.getMerchantId());
        assertEquals("db-key", manager.getApiV3Key());
    }

    @Test
    void resolvePrivateKeyPathDecodesContentToTemporaryFile() throws Exception {
        String content = Base64.getEncoder().encodeToString("private-key".getBytes(StandardCharsets.UTF_8));

        String path = (String) ReflectionTestUtils.invokeMethod(manager, "resolvePrivateKeyPath", content);
        Path temp = Path.of(path);
        try {
            assertTrue(Files.exists(temp));
            assertArrayEquals("private-key".getBytes(StandardCharsets.UTF_8), Files.readAllBytes(temp));
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Test
    void activePaywayDelegatesToConfigService() {
        when(payConfigService.getActivePayway()).thenReturn("tianque");
        assertEquals("tianque", manager.getActivePayway());
        verify(payConfigService).getActivePayway();
    }

}
