package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.domain.payment.entity.PayConfig;
import com.feige.service.domain.payment.service.PayConfigService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * 支付配置管理控制器
 * 管理后台「小程序管理 → 支付配置」页面操作
 * 支持微信支付和随行付配置的在线管理，保存后即时生效
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/pay-config")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "支付配置管理", description = "微信支付/随行付配置管理(需ADMIN角色)")
public class PayConfigController {

    private final PayConfigService payConfigService;
    private final DynamicPayConfigManager dynamicPayConfigManager;

    // ============ 微信支付配置 ============

    @Operation(summary = "获取微信支付配置")
    @GetMapping("/wechat")
    @Cacheable(value = "pay_config", key = "'wechat'")
    public CommonResult<PayConfig> getWechatConfig() {
        PayConfig config = payConfigService.getConfig("wechat");
        if (config == null) {
            config = new PayConfig();
            config.setConfigType("wechat");
            config.setEnabled(0);
        }
        // 安全处理: 不返回私钥内容和密钥明文，只返回是否已配置
        PayConfig safe = new PayConfig();
        safe.setId(config.getId());
        safe.setConfigType(config.getConfigType());
        safe.setAppId(config.getAppId());
        safe.setAppSecret(maskSecret(config.getAppSecret()));
        safe.setMchId(config.getMchId());
        safe.setApiV3Key(maskSecret(config.getApiV3Key()));
        safe.setMchSerialNo(config.getMchSerialNo());
        safe.setPrivateKeyContent(config.getPrivateKeyContent() != null ? "已上传" : null);
        safe.setNotifyUrl(config.getNotifyUrl());
        safe.setRefundNotifyUrl(config.getRefundNotifyUrl());
        safe.setTransferNotifyUrl(config.getTransferNotifyUrl());
        safe.setEnabled(config.getEnabled());
        return CommonResult.ok(safe);
    }

    @Operation(summary = "保存微信支付配置")
    @PostMapping("/wechat")
    @CacheEvict(value = "pay_config", key = "'wechat'")
    @com.feige.web.security.RateLimit(key = "user", limit = 5, window = 300, name = "pay-config-save-wechat")
    public CommonResult<Map<String, Object>> saveWechatConfig(@Valid @RequestBody WechatConfigRequest req) {
        PayConfig config = payConfigService.getConfig("wechat");
        if (config == null) {
            config = new PayConfig();
            config.setConfigType("wechat");
        }

        config.setAppId(req.getAppId());
        config.setMchId(req.getMchId());
        config.setMchSerialNo(req.getMchSerialNo());
        config.setNotifyUrl(req.getNotifyUrl());
        config.setRefundNotifyUrl(req.getRefundNotifyUrl());
        config.setTransferNotifyUrl(req.getTransferNotifyUrl());
        config.setEnabled(req.getEnabled() != null ? req.getEnabled() : 1);

        // 仅当传入新值时更新密钥（避免覆盖已有值）
        // 安全修复: 使用 contains("****") 替代 startsWith("****")，
        // 因为 maskSecret 返回格式为 "wx12****cdef"，不以 **** 开头
        if (req.getAppSecret() != null && !req.getAppSecret().isEmpty() && !req.getAppSecret().contains("****")) {
            config.setAppSecret(req.getAppSecret());
        }
        if (req.getApiV3Key() != null && !req.getApiV3Key().isEmpty() && !req.getApiV3Key().contains("****")) {
            config.setApiV3Key(req.getApiV3Key());
        }

        payConfigService.saveConfig(config);

        // 刷新SDK配置使其即时生效
        dynamicPayConfigManager.refresh();

        // 三次验证配置是否生效
        Map<String, Object> verifyResult = verifyWechatConfig(config);

        // E2-2修复: 支付渠道配置变更必须可追溯 — 记录操作者+目标（不落密钥明文）
        log.info("微信支付配置已保存并刷新: mchId={}, verify={}, operator={}",
                config.getMchId(), verifyResult.get("sdkReady"),
                com.feige.common.security.SecurityUtils.getCurrentUserId());

        return CommonResult.ok(verifyResult);
    }

    @Operation(summary = "上传微信支付商户私钥文件")
    @PostMapping("/wechat/private-key")
    @com.feige.web.security.RateLimit(key = "user", limit = 3, window = 300, name = "pay-config-upload-key")
    public CommonResult<Map<String, Object>> uploadPrivateKey(@RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) {
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "文件不能为空");
        }
        // Bug#90修复: 限制私钥文件大小，防止大文件上传导致OOM
        if (file.getSize() > 100 * 1024) { // 100KB限制(PEM私钥文件通常<10KB)
            return CommonResult.fail(ErrorCode.FILE_TOO_LARGE, "私钥文件大小不能超过100KB");
        }

        try {
            byte[] keyBytes = file.getBytes();
            // 验证是否为PEM格式
            String content = new String(keyBytes, java.nio.charset.StandardCharsets.UTF_8);
            if (!content.contains("PRIVATE KEY")) {
                return CommonResult.fail(ErrorCode.BAD_REQUEST, "文件格式错误：请上传PEM格式的商户私钥文件");
            }

            String base64Content = Base64.getEncoder().encodeToString(keyBytes);

            PayConfig config = payConfigService.getConfig("wechat");
            if (config == null) {
                config = new PayConfig();
                config.setConfigType("wechat");
            }
            config.setPrivateKeyContent(base64Content);
            payConfigService.saveConfig(config);

            // E2-2修复: 商户私钥更换必须可追溯 — 记录操作者（不落私钥内容）
            log.info("微信支付商户私钥已上传: operator={}",
                    com.feige.common.security.SecurityUtils.getCurrentUserId());

            Map<String, Object> result = new HashMap<>();
            result.put("uploaded", true);
            result.put("fileName", file.getOriginalFilename());
            result.put("size", keyBytes.length);
            return CommonResult.ok(result);
        } catch (Exception e) {
            // E2修复: 不向用户泄露内部异常信息，补充stacktrace用于排查
            log.error("私钥上传失败", e);
            return CommonResult.fail(ErrorCode.SYSTEM_ERROR, "私钥上传失败，请检查文件格式");
        }
    }

    // ============ 随行付配置 ============

    @Operation(summary = "获取随行付配置")
    @GetMapping("/tianque")
    @Cacheable(value = "pay_config", key = "'tianque'")
    public CommonResult<PayConfig> getTianqueConfig() {
        PayConfig config = payConfigService.getConfig("tianque");
        if (config == null) {
            config = new PayConfig();
            config.setConfigType("tianque");
            config.setEnabled(0);
        }
        PayConfig safe = new PayConfig();
        safe.setId(config.getId());
        safe.setConfigType(config.getConfigType());
        safe.setTianqueMerchantKey(maskSecret(config.getTianqueMerchantKey()));
        safe.setEnabled(config.getEnabled());
        return CommonResult.ok(safe);
    }

    @Operation(summary = "保存随行付配置")
    @PostMapping("/tianque")
    @CacheEvict(value = "pay_config", key = "'tianque'")
    @com.feige.web.security.RateLimit(key = "user", limit = 5, window = 300, name = "pay-config-save-tianque")
    public CommonResult<Map<String, Object>> saveTianqueConfig(@Valid @RequestBody TianqueConfigRequest req) {
        PayConfig config = payConfigService.getConfig("tianque");
        if (config == null) {
            config = new PayConfig();
            config.setConfigType("tianque");
        }

        if (req.getMerchantKey() != null && !req.getMerchantKey().isEmpty() && !req.getMerchantKey().contains("****")) {
            config.setTianqueMerchantKey(req.getMerchantKey());
        }
        config.setEnabled(req.getEnabled() != null ? req.getEnabled() : 1);

        payConfigService.saveConfig(config);

        // 刷新配置
        dynamicPayConfigManager.refresh();

        // E2-2修复: 支付渠道配置变更必须可追溯 — 记录操作者+目标
        log.info("随行付配置已保存并刷新: enabled={}, operator={}", config.getEnabled(),
                com.feige.common.security.SecurityUtils.getCurrentUserId());

        Map<String, Object> result = new HashMap<>();
        result.put("saved", true);
        result.put("enabled", config.getEnabled());
        return CommonResult.ok(result);
    }

    // ============ 测试支付配置 ============

    @Operation(summary = "测试支付配置是否生效")
    @PostMapping("/test")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "pay-config-test")
    public CommonResult<Map<String, Object>> testConfig() {
        Map<String, Object> result = new HashMap<>();

        String merchantId = dynamicPayConfigManager.getMerchantId();
        String apiV3Key = dynamicPayConfigManager.getApiV3Key();
        boolean sdkReady = dynamicPayConfigManager.getJsapiService() != null;
        String activePayway = dynamicPayConfigManager.getActivePayway();

        result.put("merchantId", merchantId != null ? merchantId : "未配置");
        result.put("apiV3KeyConfigured", apiV3Key != null && !apiV3Key.isEmpty());
        result.put("sdkReady", sdkReady);
        result.put("activePayway", activePayway);
        result.put("timestamp", System.currentTimeMillis());

        if (sdkReady) {
            result.put("status", "SUCCESS");
            result.put("message", "微信支付SDK初始化成功，配置已生效");
        } else {
            result.put("status", "WARNING");
            result.put("message", "微信支付SDK未就绪，请检查配置是否完整");
        }

        return CommonResult.ok(result);
    }

    // ============ 工具方法 ============

    /**
     * 三次验证配置是否生效
     */
    private Map<String, Object> verifyWechatConfig(PayConfig config) {
        Map<String, Object> result = new HashMap<>();

        // 验证1: 数据库读取验证
        PayConfig dbConfig = payConfigService.getConfig("wechat");
        boolean dbVerified = dbConfig != null
                && dbConfig.getMchId() != null
                && dbConfig.getApiV3Key() != null
                && dbConfig.getMchSerialNo() != null;
        result.put("dbVerified", dbVerified);

        // 验证2: SDK初始化验证
        boolean sdkReady = dynamicPayConfigManager.getJsapiService() != null;
        result.put("sdkReady", sdkReady);

        // 验证3: 核心字段完整性验证
        boolean fieldsComplete = config.getMchId() != null && !config.getMchId().isEmpty()
                && config.getApiV3Key() != null && !config.getApiV3Key().isEmpty()
                && config.getMchSerialNo() != null && !config.getMchSerialNo().isEmpty()
                && config.getPrivateKeyContent() != null && !config.getPrivateKeyContent().isEmpty();
        result.put("fieldsComplete", fieldsComplete);

        boolean allPassed = dbVerified && sdkReady && fieldsComplete;
        result.put("allPassed", allPassed);
        result.put("message", allPassed ? "配置已保存并验证通过" : "配置已保存但验证未全部通过，请检查缺失项");

        return result;
    }

    /**
     * 密钥脱敏
     */
    private String maskSecret(String secret) {
        if (secret == null || secret.isEmpty()) return null;
        if (secret.length() <= 8) return "****";
        return secret.substring(0, 4) + "****" + secret.substring(secret.length() - 4);
    }

    // ============ 请求DTO ============

    @Data
    public static class WechatConfigRequest {
        private String appId;
        private String appSecret;
        private String mchId;
        private String apiV3Key;
        private String mchSerialNo;
        private String notifyUrl;
        private String refundNotifyUrl;
        private String transferNotifyUrl;
        private Integer enabled;
    }

    @Data
    public static class TianqueConfigRequest {
        private String merchantKey;
        private Integer enabled;
    }
}
