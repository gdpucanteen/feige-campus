package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.BbsConfig;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.social.service.ChatService;
import com.feige.service.domain.trade.service.SecondHandChatService;
import com.feige.web.ws.WebSocketSessionRegistry;
import com.feige.service.domain.content.service.SearchService;
import com.feige.service.domain.social.service.WeChatWorkService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 公共API控制器 — 迁移自旧系统 CommonAPIsController
 * 路径: /v1/common
 * 功能: 全局搜索/未读消息统计/热门帖子
 * 
 * 重构: Controller直注Mapper改为经Service层(SearchService/RemindService)
 */
@Slf4j
@RestController
@RequestMapping("/v1/common")
@RequiredArgsConstructor
@Tag(name = "公共API", description = "全局搜索/统计/热门")
public class CommonApiController {

    private final SearchService searchService;
    private final RemindService remindService;
    private final ChatService chatService;
    private final SecondHandChatService secondHandChatService;
    private final WebSocketSessionRegistry webSocketSessionRegistry;
    private final BbsConfigService bbsConfigService;
    private final WeChatWorkService weChatWorkService;

    // CURR-P1-5修复: 外部URL改为配置化管理，不再硬编码
    @org.springframework.beans.factory.annotation.Value("${external.buildings-url:https://vr.nju.edu.cn/njuxqapi/getAllBuilding}")
    private String externalBuildingsUrl;

    @Operation(summary = "全局搜索(帖子+板块)")
    @GetMapping("/search")
    @RateLimit(key = "ip", limit = 20, window = 60, name = "global-search")
    public CommonResult<Map<String, Object>> globalSearch(
            @RequestParam String keyword,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(defaultValue = "10") int limit,
            HttpServletRequest request) {
        // B19修复: 校验keyword长度，防止超长关键词导致ES OOM
        if (keyword == null || keyword.trim().isEmpty()) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "搜索关键词不能为空");
        }
        if (keyword.length() > 100) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "搜索关键词过长，请限制在100字以内");
        }
        // 限制limit参数范围，防止超大limit导致查询OOM
        if (limit < 1 || limit > 50) {
            limit = 10;
        }
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Integer jwtSchoolId = RequestAttributes.schoolIdInt(request.getAttribute("schoolId"));
        if (jwtSchoolId != null && schoolId != null && !schoolId.equals(jwtSchoolId)) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        if (jwtSchoolId != null) schoolId = jwtSchoolId;
        Map<String, Object> result = searchService.globalSearch(keyword, schoolId, limit);
        return CommonResult.ok(result);
    }

    @Operation(summary = "首页热门帖子")
    @GetMapping("/hot")
    public CommonResult<List<Content>> getHotContents(
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(defaultValue = "10") int limit,
            HttpServletRequest request) {
        // 限制limit参数范围
        if (limit < 1 || limit > 50) {
            limit = 10;
        }
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Integer jwtSchoolId = RequestAttributes.schoolIdInt(request.getAttribute("schoolId"));
        if (jwtSchoolId != null && schoolId != null && !schoolId.equals(jwtSchoolId)) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        if (jwtSchoolId != null) schoolId = jwtSchoolId;
        return CommonResult.ok(searchService.getHotContents(schoolId, limit));
    }

    @Operation(summary = "获取未读消息统计")
    @GetMapping("/unread-count")
    @RateLimit(key = "user", limit = 30, window = 60, name = "unread-count")
    public CommonResult<Map<String, Long>> getUnreadCount(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null || userId.isBlank()) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "请先登录");
        }
        int remindCount = remindService.getUnreadCount(userId);
        long chatCount = chatService.getUnreadCount(userId);
        long secondhandCount = secondHandChatService.getUnreadCount(userId);
        // WebSocket offline count is transport backlog for reminders already persisted in bbs_remind;
        // expose it for diagnostics but do not add it to total to avoid double counting.
        long offlinePending = webSocketSessionRegistry.getUnreadCount(userId);
        Map<String, Long> result = new java.util.HashMap<>();
        result.put("remind", (long) remindCount);
        result.put("chat", chatCount);
        result.put("secondhand", secondhandCount);
        result.put("offlinePending", offlinePending);
        result.put("total", (long) remindCount + chatCount + secondhandCount);
        return CommonResult.ok(result);
    }

    // ============ 系统配置 ============

    /**
     * BUG-1(P0)修复: 客户端配置键白名单。
     * BbsConfig 同时存放小程序 AppSecret(mini_app_config)、AI密钥(aiApiKey/apiSecret)、
     * 校友面对面认证码(offline_verification_code)、企微配置(wecom_group_config)等
     * 服务端敏感配置；原实现 getAllConfigsForClient/getConfigValue 不做键过滤即整体下发，
     * 任意登录用户可读取全部密钥，并用 offline_verification_code 组合
     * POST /v1/user/verification/offline 绕过校友认证。
     * 此处仅放行前端渲染确需的公开键，其余键一律拒绝；
     * 敏感键的存储与轮换由运维侧处理（见审计报告 r09 BUG-1 修复项4）。
     */
    static final java.util.Set<String> CLIENT_ALLOWED_CONFIG_KEYS = java.util.Set.of(
            "maintenance", "multi_adv_config",
            "privacy_policy_version", "privacy_policy_text", "privacy_require_consent",
            "minor_mode_enabled", "minor_curfew_start", "minor_curfew_end",
            // 收尾修复: 小程序公开渲染内容键（键名与 /v1/common/config/{key} 调用侧完全一致）:
            // welfareList → package_misc/pages/welfare, textPageList → package_misc/pages/rules,
            // QRCodeConfig → package_misc/pages/group-code。均为运营配置的公开内容，非敏感凭证。
            "welfareList", "textPageList", "QRCodeConfig");

    @Operation(summary = "获取前端配置(全部, 白名单键)")
    @GetMapping("/config")
    public CommonResult<Map<String, Object>> getConfigs(
            @RequestParam(required = false) Long schoolId, HttpServletRequest request) {
        schoolId = resolveSchoolId(schoolId, request);
        Map<String, Object> all = bbsConfigService.getAllConfigsForClient(schoolId);
        // BUG-1(P0)修复: 服务端白名单过滤，仅返回公开必要配置键
        Map<String, Object> safe = new java.util.LinkedHashMap<>();
        if (all != null) {
            for (Map.Entry<String, Object> e : all.entrySet()) {
                if (e.getKey() != null && CLIENT_ALLOWED_CONFIG_KEYS.contains(e.getKey())) {
                    safe.put(e.getKey(), e.getValue());
                }
            }
        }
        return CommonResult.ok(safe);
    }

    @Operation(summary = "获取单个配置项(仅白名单键)")
    @GetMapping("/config/{configKey}")
    public CommonResult<Object> getConfig(
            @PathVariable String configKey,
            @RequestParam(required = false) Long schoolId, HttpServletRequest request) {
        // BUG-1(P0)修复: 非白名单键（含 offline_verification_code/mini_app_config 等）直接 403
        if (!CLIENT_ALLOWED_CONFIG_KEYS.contains(configKey)) {
            log.warn("拒绝访问非白名单配置项: configKey={}", configKey);
            throw new com.feige.common.exception.BusinessException(ErrorCode.FORBIDDEN, "无权访问该配置项");
        }
        schoolId = resolveSchoolId(schoolId, request);
        return CommonResult.ok(bbsConfigService.getConfigValue(configKey, schoolId));
    }

    @Operation(summary = "维护模式状态")
    @GetMapping("/maintenance-status")
    public CommonResult<Map<String, Object>> getMaintenanceStatus(
            @RequestParam(required = false) Long schoolId, HttpServletRequest request) {
        schoolId = resolveSchoolId(schoolId, request);
        String value = bbsConfigService.getConfigValue("maintenance", schoolId);
        boolean isMaintenance = "true".equalsIgnoreCase(value) || "1".equals(value);
        Map<String, Object> result = new java.util.HashMap<>();
        result.put("maintenance", isMaintenance);
        result.put("message", isMaintenance ? "系统维护中，请稍后访问" : null);
        return CommonResult.ok(result);
    }

    // ============ T2.6: 隐私政策 ============

    @Operation(summary = "获取隐私政策(版本+文案)")
    @GetMapping("/privacy-policy")
    @RateLimit(key = "ip", limit = 30, window = 60, name = "privacy-policy")
    public CommonResult<Map<String, Object>> getPrivacyPolicy(
            @RequestParam(required = false) Long schoolId, HttpServletRequest request) {
        schoolId = resolveSchoolId(schoolId, request);
        // T2.6: 隐私政策通过 BbsConfig 管理，configKey: privacy_policy_version / privacy_policy_text
        String version = bbsConfigService.getConfigValue("privacy_policy_version", schoolId);
        String policyText = bbsConfigService.getConfigValue("privacy_policy_text", schoolId);
        String requireConsent = bbsConfigService.getConfigValue("privacy_require_consent", schoolId);

        Map<String, Object> result = new java.util.HashMap<>();
        result.put("version", version != null ? version : "1.0");
        result.put("policyText", policyText != null ? policyText : "");
        result.put("requireConsent", !"false".equals(requireConsent)); // 默认需要同意
        result.put("consentScenes", java.util.Map.of(
                "userInfo", "获取用户信息（昵称、头像）",
                "phone", "获取手机号（登录用）",
                "location", "获取地理位置（附近功能）",
                "album", "访问相册（上传图片）"
        ));
        return CommonResult.ok(result);
    }

    @Operation(summary = "记录用户隐私协议同意")
    @PostMapping("/privacy-policy/consent")
    @RateLimit(key = "user", limit = 5, window = 300, name = "privacy-consent")
    public CommonResult<Void> recordConsent(
            @RequestParam String version,
            @RequestParam(defaultValue = "all") String scopes,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "请先登录");
        }
        // T2.6: 记录用户同意的隐私政策版本与授权范围
        // 通过 BbsConfig 不可行（那是系统配置），这里使用 remind 表或新建 consent 记录
        // 简化实现：通过 BbsConfig 存储用户同意记录（configKey: privacy_consent:{userId}）
        bbsConfigService.saveOrUpdateConfig(
                "privacy_consent:" + userId,
                version + "|" + scopes + "|" + System.currentTimeMillis(),
                null,
                "用户隐私政策同意记录"
        );
        return CommonResult.ok(null, "已记录同意");
    }

    // ============ BbsConfig Admin 管理 ============

    @Operation(summary = "[Admin] 配置列表")
    @GetMapping("/admin/configs")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<List<BbsConfig>> adminConfigs(
            @RequestParam(required = false) Long schoolId, HttpServletRequest request) {
        schoolId = resolveSchoolId(schoolId, request);
        return CommonResult.ok(bbsConfigService.getConfigsBySchool(schoolId));
    }

    // P1-架构5修复: 添加 GET /admin/config/{configKey} 端点，统一配置管理
    @Operation(summary = "[Admin] 获取单个配置")
    @GetMapping("/admin/config/{configKey}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<BbsConfig> adminGetConfig(
            @PathVariable String configKey,
            @RequestParam(required = false) Long schoolId, HttpServletRequest request) {
        schoolId = resolveSchoolId(schoolId, request);
        BbsConfig config = bbsConfigService.getConfig(configKey, schoolId);
        return CommonResult.ok(config);
    }

    @Operation(summary = "[Admin] 创建/更新配置")
    @PutMapping("/admin/config/{configKey}")
    @PreAuthorize("hasRole('ADMIN')")
    @RateLimit(key = "user", limit = 10, window = 60, name = "admin-save-config")
    // P1-架构5修复: 改用 @RequestBody 接收 configValue，支持长 JSON 字符串
    public CommonResult<BbsConfig> adminSaveConfig(
            @PathVariable String configKey,
            @RequestBody ConfigSaveRequest req, HttpServletRequest request) {
        Long schoolId = resolveSchoolId(req.getSchoolId(), request);
        BbsConfig result = bbsConfigService.saveOrUpdateConfig(configKey, req.getConfigValue(), schoolId, req.getDescription());
        return CommonResult.ok(result, "配置保存成功");
    }

    @Operation(summary = "[Admin] 删除配置")
    @DeleteMapping("/admin/config/{configKey}")
    @PreAuthorize("hasRole('ADMIN')")
    @RateLimit(key = "user", limit = 10, window = 60, name = "admin-delete-config")
    public CommonResult<Void> adminDeleteConfig(
            @PathVariable String configKey,
            @RequestParam(required = false) Long schoolId, HttpServletRequest request) {
        schoolId = resolveSchoolId(schoolId, request);
        BbsConfig config = bbsConfigService.getConfig(configKey, schoolId);
        if (config != null) {
            bbsConfigService.removeById(config.getId());
        }
        return CommonResult.ok(null, "配置已删除");
    }

    // ============ 任务#6: 进群弹窗 ============

    @Operation(summary = "检查是否展示进群弹窗")
    @GetMapping("/popup/check")
    public CommonResult<Map<String, Object>> checkPopup(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Object schoolIdObj = request.getAttribute("schoolId");
        String schoolId = String.valueOf(RequestAttributes.schoolIdOrZero(schoolIdObj));
        return CommonResult.ok(weChatWorkService.checkPopup(userId, schoolId));
    }

    @Operation(summary = "记录弹窗不再提醒")
    @PostMapping("/popup/no-remind")
    @RateLimit(key = "user", limit = 5, window = 300, name = "popup-no-remind")
    public CommonResult<Void> setNoRemind(
            @RequestParam(defaultValue = "group_join") String popupType,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Object schoolIdObj = request.getAttribute("schoolId");
        Long schoolId = RequestAttributes.schoolId(schoolIdObj);
        if (schoolId == null) schoolId = 0L;
        // 业务逻辑(白名单校验+幂等插入)下沉至 Service 层
        weChatWorkService.setNoRemind(userId, popupType, schoolId);
        return CommonResult.ok(null, "已设置不再提醒");
    }

    // ============ 任务#13: 楼栋列表(NJU专用) ============

    @Operation(summary = "获取楼栋列表(NJU专用)")
    @GetMapping("/buildings")
    @RateLimit(key = "ip", limit = 10, window = 60, name = "buildings")
    public CommonResult<Object> getBuildings() {
        try {
            // CURR-P1-5修复: 使用配置化的URL，不再硬编码
            Object result = org.springframework.web.client.RestClient.builder().build()
                    .get()
                    .uri(externalBuildingsUrl)
                    .retrieve()
                    .body(Object.class);
            return CommonResult.ok(result);
        } catch (Exception e) {
            log.warn("获取楼栋列表失败(外部服务不可用): {}", e.getMessage());
            return CommonResult.ok(java.util.Collections.emptyList());
        }
    }

    // ============ 任务#20: 多业务广告配置 ============

    @Operation(summary = "获取多业务广告配置")
    @GetMapping("/multi-adv")
    @RateLimit(key = "ip", limit = 30, window = 60, name = "multi-adv")
    public CommonResult<Object> getMultiAdvConfig(
            @RequestParam(required = false) Long schoolId, HttpServletRequest request) {
        // 多业务广告通过 BbsConfig 管理，配置键: multi_adv_config
            schoolId = resolveSchoolId(schoolId, request);
            return CommonResult.ok(bbsConfigService.getConfigAsMap("multi_adv_config", schoolId));
    }

    // ============ P1-架构5: 配置保存 DTO ============
    @lombok.Data
    public static class ConfigSaveRequest {
        private String configValue;
        private Long schoolId;
        private String description;
    }

    private Long resolveSchoolId(Long requested, HttpServletRequest request) {
        Long jwtSchoolId = RequestAttributes.schoolId(request.getAttribute("schoolId"));
        if (jwtSchoolId != null) {
            if (requested != null && !requested.equals(jwtSchoolId)) {
                throw new com.feige.common.exception.BusinessException(ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
            }
            return jwtSchoolId;
        }
        return requested;
    }
}
