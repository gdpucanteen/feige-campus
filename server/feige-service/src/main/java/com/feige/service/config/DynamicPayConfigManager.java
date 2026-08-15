package com.feige.service.config;

import com.feige.service.domain.payment.entity.PayConfig;
import com.feige.service.domain.payment.service.PayConfigService;
import com.wechat.pay.java.core.Config;
import com.wechat.pay.java.core.RSAAutoCertificateConfig;
import com.wechat.pay.java.service.payments.jsapi.JsapiService;
import com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

/**
 * 动态支付配置管理器
 *
 * 支持管理后台在线配置支付参数，保存后即时生效，无需重启服务。
 * 优先使用数据库配置，数据库无配置时回退到 application.yml 静态配置。
 */
@Slf4j
@Component
public class DynamicPayConfigManager {

    private final PayConfigService payConfigService;
    private final WeChatProperties weChatProperties;

    // 缓存的SDK实例 — 使用AtomicReference保证线程安全 (SonarQube S3077)
    private final java.util.concurrent.atomic.AtomicReference<Config> sdkConfigRef = new java.util.concurrent.atomic.AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicReference<JsapiService> jsapiServiceRef = new java.util.concurrent.atomic.AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicReference<JsapiServiceExtension> jsapiServiceExtensionRef = new java.util.concurrent.atomic.AtomicReference<>();
    private volatile String cachedMchId;
    private volatile String cachedApiV3Key;

    public DynamicPayConfigManager(PayConfigService payConfigService,
                                    WeChatProperties weChatProperties) {
        this.payConfigService = payConfigService;
        this.weChatProperties = weChatProperties;
    }

    @PostConstruct
    public void init() {
        refresh();
    }

    /**
     * 刷新支付配置（管理后台保存配置后调用）
     */
    public synchronized void refresh() {
        log.info("开始刷新支付配置...");

        PayConfig dbConfig = payConfigService.getConfig("wechat");

        String mchId;
        String apiV3Key;
        String mchSerialNo;
        String privateKeyContent;

        if (dbConfig != null && dbConfig.getEnabled() == 1
                && dbConfig.getMchId() != null && !dbConfig.getMchId().isEmpty()
                && dbConfig.getApiV3Key() != null && !dbConfig.getApiV3Key().isEmpty()) {
            // 使用数据库配置
            mchId = dbConfig.getMchId();
            apiV3Key = dbConfig.getApiV3Key();
            mchSerialNo = dbConfig.getMchSerialNo();
            privateKeyContent = dbConfig.getPrivateKeyContent();
            log.info("使用数据库支付配置: mchId={}", mchId);

            // 同时更新 WeChatProperties 中的 payway
            if (dbConfig.getAppId() != null) {
                weChatProperties.getApp().setId(dbConfig.getAppId());
            }
            if (dbConfig.getAppSecret() != null) {
                weChatProperties.getApp().setSecret(dbConfig.getAppSecret());
            }
            weChatProperties.getMch().setId(mchId);
            weChatProperties.getMch().setApiV3Key(apiV3Key);
            weChatProperties.getMch().setMchSerialNo(mchSerialNo);
            if (dbConfig.getNotifyUrl() != null) {
                weChatProperties.getMch().setNotifyUrl(dbConfig.getNotifyUrl());
            }
            if (dbConfig.getRefundNotifyUrl() != null) {
                weChatProperties.getMch().setRefundNotifyUrl(dbConfig.getRefundNotifyUrl());
            }
            if (dbConfig.getTransferNotifyUrl() != null) {
                weChatProperties.getMch().setTransferNotifyUrl(dbConfig.getTransferNotifyUrl());
            }
        } else {
            // 回退到静态配置
            WeChatProperties.Mch mch = weChatProperties.getMch();
            mchId = mch.getId();
            apiV3Key = mch.getApiV3Key();
            mchSerialNo = mch.getMchSerialNo();
            privateKeyContent = null;

            if (mchId != null && !mchId.isEmpty()) {
                log.info("使用 application.yml 静态支付配置: mchId={}", mchId);
            } else {
                log.warn("微信支付配置不完整（数据库和yml均未配置），支付功能不可用");
            }
        }

        // 如果配置完整，初始化SDK
        if (mchId != null && !mchId.isEmpty()
                && apiV3Key != null && !apiV3Key.isEmpty()
                && mchSerialNo != null && !mchSerialNo.isEmpty()) {

            try {
                String privateKeyPath = resolvePrivateKeyPath(privateKeyContent);
                boolean isTempFile = privateKeyContent != null || 
                        (weChatProperties.getMch().getPrivateKeyPath() != null 
                                && weChatProperties.getMch().getPrivateKeyPath().startsWith("classpath:"));

                Config sdkConfig = new RSAAutoCertificateConfig.Builder()
                        .merchantId(mchId)
                        .privateKeyFromPath(privateKeyPath)
                        .merchantSerialNumber(mchSerialNo)
                        .apiV3Key(apiV3Key)
                        .build();

                JsapiService jsapiService = new JsapiService.Builder().config(sdkConfig).build();
                JsapiServiceExtension jsapiServiceExtension = new JsapiServiceExtension.Builder().config(sdkConfig).build();

                sdkConfigRef.set(sdkConfig);
                jsapiServiceRef.set(jsapiService);
                jsapiServiceExtensionRef.set(jsapiServiceExtension);

                cachedMchId = mchId;
                cachedApiV3Key = apiV3Key;

                log.info("微信支付SDK初始化成功: mchId={}", mchId);

                // 修复: 清理所有临时文件（包括classpath来源的），防止临时文件泄漏
                if (isTempFile) {
                    try { Files.deleteIfExists(Path.of(privateKeyPath)); } catch (Exception delEx) {
                        log.warn("清理临时私钥文件失败: path={}, err={}", privateKeyPath, delEx.getMessage());
                    }
                }
            } catch (Exception e) {
                log.error("微信支付SDK初始化失败: {}", e.getMessage(), e);
                sdkConfigRef.set(null);
                jsapiServiceRef.set(null);
                jsapiServiceExtensionRef.set(null);
            }
        } else {
            sdkConfigRef.set(null);
            jsapiServiceRef.set(null);
            jsapiServiceExtensionRef.set(null);
        }

        // 刷新随行付配置
        refreshTianqueConfig(dbConfig);
    }

    /**
     * 刷新随行付配置
     */
    private void refreshTianqueConfig(PayConfig wechatConfig) {
        PayConfig tianqueConfig = payConfigService.getConfig("tianque");
        if (tianqueConfig != null && tianqueConfig.getEnabled() == 1
                && tianqueConfig.getTianqueMerchantKey() != null
                && !tianqueConfig.getTianqueMerchantKey().isEmpty()) {
            log.info("随行付配置已加载");
            // 随行付配置通过 System property 或直接注入方式传递
            System.setProperty("tianque.merchant-key", tianqueConfig.getTianqueMerchantKey());
        }
    }

    /**
     * 解析私钥路径 — 支持数据库Base64内容和classpath路径
     */
    private String resolvePrivateKeyPath(String privateKeyContent) throws Exception {
        if (privateKeyContent != null && !privateKeyContent.isEmpty()) {
            // 从数据库存储的Base64内容解码到临时文件
            byte[] keyBytes = Base64.getDecoder().decode(privateKeyContent);
            // 安全修复: 创建临时文件时设置仅owner可读写的POSIX权限
            Path tempPath = createSecureTempFile();
            Files.write(tempPath, keyBytes);
            return tempPath.toString();
        }

        // 回退到classpath
        String privateKeyPath = weChatProperties.getMch().getPrivateKeyPath();
        if (privateKeyPath != null && privateKeyPath.startsWith("classpath:")) {
            String resourcePath = privateKeyPath.replace("classpath:", "");
            Path tempPath = createSecureTempFile();
            try (var is = new org.springframework.core.io.ClassPathResource(resourcePath).getInputStream()) {
                Files.copy(is, tempPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return tempPath.toString();
        }

        return privateKeyPath;
    }

    /**
     * 创建安全的临时文件 — 仅owner可读写，避免SonarQube S5443告警
     */
    private Path createSecureTempFile() throws Exception {
        Path tempPath = Files.createTempFile("wechat_pay_key_", ".pem");
        try {
            java.nio.file.attribute.PosixFilePermission[] perms = {
                java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                java.nio.file.attribute.PosixFilePermission.OWNER_WRITE
            };
            java.nio.file.Files.setPosixFilePermissions(tempPath, java.util.Set.of(perms));
        } catch (UnsupportedOperationException ignored) {
            // Windows不支持POSIX权限，跳过
        }
        return tempPath;
    }

    /**
     * 获取 JsapiService (动态)
     */
    public JsapiService getJsapiService() {
        return jsapiServiceRef.get();
    }

    /**
     * 获取 JsapiServiceExtension (动态)
     */
    public JsapiServiceExtension getJsapiServiceExtension() {
        return jsapiServiceExtensionRef.get();
    }

    /**
     * 获取商户号
     */
    public String getMerchantId() {
        return cachedMchId != null ? cachedMchId : weChatProperties.getMch().getId();
    }

    /**
     * 获取APIv3密钥
     */
    public String getApiV3Key() {
        return cachedApiV3Key != null ? cachedApiV3Key : weChatProperties.getMch().getApiV3Key();
    }

    /**
     * 获取SDK Config
     */
    public Config getSdkConfig() {
        return sdkConfigRef.get();
    }

    /**
     * 获取当前启用的支付方式
     */
    public String getActivePayway() {
        return payConfigService.getActivePayway();
    }
}
