package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.operation.service.PageTemplateService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * 小程序管理 Controller — 管理后台「小程序管理」功能
 * 路径: /v1/admin/mini-app/*
 * 安全: /v1/admin/** 由 SecurityConfig 强制要求 ROLE_ADMIN
 *
 * H-01 断链修复: 补建前端 miniAppApi 所需的全部 13 个端点。
 * 配置存储复用 BbsConfig 表（configKey: mini_app_config / mini_app_domain）。
 * 微信公众平台 API 集成（upload/audit/release/qrcode）返回占位响应，
 * 待后续接入微信开放平台 API 后替换为真实实现。
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/mini-app")
@RequiredArgsConstructor
@Tag(name = "小程序管理", description = "小程序配置/版本/发布管理(需ADMIN角色)")
public class MiniAppController {

    private final BbsConfigService bbsConfigService;
    private final PageTemplateService pageTemplateService;
    private final ObjectMapper objectMapper;

    private static final String CONFIG_KEY = "mini_app_config";
    private static final String DOMAIN_KEY = "mini_app_domain";
    private static final Long GLOBAL_SCHOOL_ID = 0L;

    // ============ 基础配置 ============

    @Operation(summary = "获取小程序配置")
    @GetMapping("/config")
    public CommonResult<Map<String, Object>> getConfig() {
        Map<String, Object> configMap = bbsConfigService.getConfigAsMap(CONFIG_KEY, GLOBAL_SCHOOL_ID);
        // 安全: appSecret 脱敏返回
        Object appSecret = configMap.get("appSecret");
        if (appSecret instanceof String secret && !secret.isEmpty()) {
            configMap.put("appSecret", maskSecret(secret));
        }
        return CommonResult.ok(configMap);
    }

    @Operation(summary = "保存小程序配置")
    @PostMapping("/config")
    public CommonResult<Void> saveConfig(@Valid @RequestBody MiniAppConfigRequest request) {
        Map<String, Object> configMap = new LinkedHashMap<>();
        configMap.put("appId", request.getAppId());
        configMap.put("name", request.getName());
        configMap.put("description", request.getDescription());
        configMap.put("originalId", request.getOriginalId());

        // 安全: 仅当传入新明文值时更新 appSecret，脱敏值(含****)不覆盖原有密钥
        String incomingSecret = request.getAppSecret();
        if (incomingSecret != null && !incomingSecret.isEmpty() && !incomingSecret.contains("****")) {
            configMap.put("appSecret", incomingSecret);
        } else {
            // 保留已存储的 appSecret
            Map<String, Object> existing = bbsConfigService.getConfigAsMap(CONFIG_KEY, GLOBAL_SCHOOL_ID);
            configMap.put("appSecret", existing.getOrDefault("appSecret", ""));
        }

        String json;
        try {
            json = objectMapper.writeValueAsString(configMap);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "配置序列化失败");
        }
        bbsConfigService.saveOrUpdateConfig(CONFIG_KEY, json, GLOBAL_SCHOOL_ID, "小程序基础配置");
        log.info("小程序配置已保存: appId={}", request.getAppId());
        return CommonResult.ok();
    }

    // ============ 账户信息 ============

    @Operation(summary = "获取小程序账户信息（从微信公众平台同步）")
    @GetMapping("/account-info")
    public CommonResult<Map<String, Object>> getAccountInfo() {
        // 占位: 返回已保存的配置信息，微信公众平台 API 集成后替换
        Map<String, Object> config = bbsConfigService.getConfigAsMap(CONFIG_KEY, GLOBAL_SCHOOL_ID);
        Map<String, Object> accountInfo = new LinkedHashMap<>();
        accountInfo.put("nickname", config.getOrDefault("name", ""));
        accountInfo.put("appId", config.getOrDefault("appId", ""));
        accountInfo.put("originalId", config.getOrDefault("originalId", ""));
        accountInfo.put("releaseVersion", "");
        accountInfo.put("auditStatus", 0);
        accountInfo.put("description", config.getOrDefault("description", ""));
        return CommonResult.ok(accountInfo);
    }

    // ============ 版本管理 ============

    @Operation(summary = "获取小程序版本列表")
    @GetMapping("/versions")
    public CommonResult<List<Map<String, Object>>> getVersions() {
        // 占位: 返回空列表，微信 API 集成后填充真实版本数据
        return CommonResult.ok(Collections.emptyList());
    }

    @Operation(summary = "上传代码（生成体验版）")
    @PostMapping("/upload")
    public CommonResult<Map<String, Object>> uploadCode(@RequestBody UploadCodeRequest request) {
        // 占位: 微信开放平台代码上传 API 集成后实现
        log.info("小程序代码上传请求: version={}, description={}", request.getVersion(), request.getDescription());
        Map<String, Object> result = new HashMap<>();
        result.put("uploaded", false);
        result.put("message", "微信开放平台 API 尚未接入，请手动在微信公众平台上传代码");
        return CommonResult.ok(result);
    }

    @Operation(summary = "提交审核")
    @PostMapping("/submit-audit")
    public CommonResult<Map<String, Object>> submitAudit(@RequestBody(required = false) Map<String, Object> request) {
        // 占位: 微信开放平台提交审核 API 集成后实现
        log.info("小程序提交审核请求");
        Map<String, Object> result = new HashMap<>();
        result.put("submitted", false);
        result.put("message", "微信开放平台 API 尚未接入，请手动在微信公众平台提交审核");
        return CommonResult.ok(result);
    }

    @Operation(summary = "发布上线")
    @PostMapping("/release")
    public CommonResult<Map<String, Object>> release() {
        // 占位: 微信开放平台发布 API 集成后实现
        log.info("小程序发布上线请求");
        Map<String, Object> result = new HashMap<>();
        result.put("released", false);
        result.put("message", "微信开放平台 API 尚未接入，请手动在微信公众平台发布");
        return CommonResult.ok(result);
    }

    @Operation(summary = "版本回退")
    @PostMapping("/revert")
    public CommonResult<Map<String, Object>> revert() {
        // 占位: 微信开放平台版本回退 API 集成后实现
        log.info("小程序版本回退请求");
        Map<String, Object> result = new HashMap<>();
        result.put("reverted", false);
        result.put("message", "微信开放平台 API 尚未接入，请手动在微信公众平台回退版本");
        return CommonResult.ok(result);
    }

    // ============ 二维码 ============

    @Operation(summary = "获取体验版二维码")
    @GetMapping("/trial-qrcode")
    public CommonResult<Map<String, Object>> getTrialQrcode() {
        // 占位: 微信开放平台二维码 API 集成后实现
        Map<String, Object> result = new HashMap<>();
        result.put("url", "");
        result.put("message", "微信开放平台 API 尚未接入");
        return CommonResult.ok(result);
    }

    @Operation(summary = "获取线上版二维码")
    @GetMapping("/release-qrcode")
    public CommonResult<Map<String, Object>> getReleaseQrcode() {
        // 占位: 微信开放平台二维码 API 集成后实现
        Map<String, Object> result = new HashMap<>();
        result.put("url", "");
        result.put("message", "微信开放平台 API 尚未接入");
        return CommonResult.ok(result);
    }

    // ============ 服务器域名 ============

    @Operation(summary = "保存服务器域名配置")
    @PostMapping("/domain")
    public CommonResult<Void> setDomain(@Valid @RequestBody DomainConfigRequest request) {
        Map<String, Object> domainMap = new LinkedHashMap<>();
        domainMap.put("requestDomain", request.getRequestDomain());
        domainMap.put("uploadDomain", request.getUploadDomain());
        domainMap.put("downloadDomain", request.getDownloadDomain());
        domainMap.put("wsDomain", request.getWsDomain());

        String json;
        try {
            json = objectMapper.writeValueAsString(domainMap);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "域名配置序列化失败");
        }
        bbsConfigService.saveOrUpdateConfig(DOMAIN_KEY, json, GLOBAL_SCHOOL_ID, "小程序服务器域名配置");
        log.info("小程序域名配置已保存");
        return CommonResult.ok();
    }

    @Operation(summary = "获取服务器域名配置")
    @GetMapping("/domain")
    public CommonResult<Map<String, Object>> getDomain() {
        Map<String, Object> domain = bbsConfigService.getConfigAsMap(DOMAIN_KEY, GLOBAL_SCHOOL_ID);
        if (domain.isEmpty()) {
            domain.put("requestDomain", "");
            domain.put("uploadDomain", "");
            domain.put("downloadDomain", "");
            domain.put("wsDomain", "");
        }
        return CommonResult.ok(domain);
    }

    // ============ 页面发布 ============

    @Operation(summary = "发布页面到小程序")
    @PostMapping("/publish-page/{pageId}")
    public CommonResult<Void> publishPage(@PathVariable Long pageId) {
        // 复用 PageTemplateService 发布页面
        try {
            pageTemplateService.publish(pageId);
            log.info("页面已发布到小程序: pageId={}", pageId);
            return CommonResult.ok();
        } catch (Exception e) {
            log.error("发布页面到小程序失败: pageId={}", pageId, e);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "发布页面失败: " + e.getMessage());
        }
    }

    // ============ 工具方法 ============

    /**
     * 密钥脱敏 — 与 PayConfigController 保持一致
     */
    private String maskSecret(String secret) {
        if (secret == null || secret.isEmpty()) return null;
        if (secret.length() <= 8) return "****";
        return secret.substring(0, 4) + "****" + secret.substring(secret.length() - 4);
    }

    // ============ 请求 DTO ============

    @Data
    public static class MiniAppConfigRequest {
        private String appId;
        private String appSecret;
        private String name;
        private String description;
        private String originalId;
    }

    @Data
    public static class UploadCodeRequest {
        private String version;
        private String description;
    }

    @Data
    public static class DomainConfigRequest {
        private String requestDomain;
        private String uploadDomain;
        private String downloadDomain;
        private String wsDomain;
    }
}
