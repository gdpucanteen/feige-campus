package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.BbsConfig;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.content.service.SearchService;
import com.feige.service.domain.social.service.WeChatWorkService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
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
    private final BbsConfigService bbsConfigService;
    private final WeChatWorkService weChatWorkService;

    @Operation(summary = "全局搜索(帖子+板块)")
    @GetMapping("/search")
    @RateLimit(key = "ip", limit = 20, window = 60, name = "global-search")
    public CommonResult<Map<String, Object>> globalSearch(
            @RequestParam String keyword,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(defaultValue = "10") int limit,
            HttpServletRequest request) {
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        if (jwtSchoolId != null && schoolId != null && schoolId != ((Number) jwtSchoolId).intValue()) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        Map<String, Object> result = searchService.globalSearch(keyword, schoolId, limit);
        return CommonResult.ok(result);
    }

    @Operation(summary = "首页热门帖子")
    @GetMapping("/hot")
    public CommonResult<List<Content>> getHotContents(
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(defaultValue = "10") int limit,
            HttpServletRequest request) {
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        if (jwtSchoolId != null && schoolId != null && schoolId != ((Number) jwtSchoolId).intValue()) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        return CommonResult.ok(searchService.getHotContents(schoolId, limit));
    }

    @Operation(summary = "获取未读消息统计")
    @GetMapping("/unread-count")
    public CommonResult<Map<String, Long>> getUnreadCount(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        int remindCount = remindService.getUnreadCount(userId);
        Map<String, Long> result = new java.util.HashMap<>();
        result.put("remind", (long) remindCount);
        result.put("total", (long) remindCount);
        return CommonResult.ok(result);
    }

    // ============ 系统配置 ============

    @Operation(summary = "获取前端配置(全部)")
    @GetMapping("/config")
    public CommonResult<Map<String, Object>> getConfigs(
            @RequestParam(required = false) Long schoolId) {
        return CommonResult.ok(bbsConfigService.getAllConfigsForClient(schoolId));
    }

    @Operation(summary = "获取单个配置项")
    @GetMapping("/config/{configKey}")
    public CommonResult<Object> getConfig(
            @PathVariable String configKey,
            @RequestParam(required = false) Long schoolId) {
        return CommonResult.ok(bbsConfigService.getConfigValue(configKey, schoolId));
    }

    @Operation(summary = "维护模式状态")
    @GetMapping("/maintenance-status")
    public CommonResult<Map<String, Object>> getMaintenanceStatus(
            @RequestParam(required = false) Long schoolId) {
        String value = bbsConfigService.getConfigValue("maintenance", schoolId);
        boolean isMaintenance = "true".equalsIgnoreCase(value) || "1".equals(value);
        Map<String, Object> result = new java.util.HashMap<>();
        result.put("maintenance", isMaintenance);
        result.put("message", isMaintenance ? "系统维护中，请稍后访问" : null);
        return CommonResult.ok(result);
    }

    // ============ BbsConfig Admin 管理 ============

    @Operation(summary = "[Admin] 配置列表")
    @GetMapping("/admin/configs")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<List<BbsConfig>> adminConfigs(
            @RequestParam(required = false) Long schoolId) {
        return CommonResult.ok(bbsConfigService.getConfigsBySchool(schoolId));
    }

    @Operation(summary = "[Admin] 创建/更新配置")
    @PutMapping("/admin/config/{configKey}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<BbsConfig> adminSaveConfig(
            @PathVariable String configKey,
            @RequestParam String configValue,
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) String description) {
        BbsConfig result = bbsConfigService.saveOrUpdateConfig(configKey, configValue, schoolId, description);
        return CommonResult.ok(result, "配置保存成功");
    }

    @Operation(summary = "[Admin] 删除配置")
    @DeleteMapping("/admin/config/{configKey}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> adminDeleteConfig(
            @PathVariable String configKey,
            @RequestParam(required = false) Long schoolId) {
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
        String schoolId = schoolIdObj != null ? String.valueOf(((Number) schoolIdObj).intValue()) : "0";
        return CommonResult.ok(weChatWorkService.checkPopup(userId, schoolId));
    }

    @Operation(summary = "记录弹窗不再提醒")
    @PostMapping("/popup/no-remind")
    public CommonResult<Void> setNoRemind(
            @RequestParam(defaultValue = "group_join") String popupType,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Object schoolIdObj = request.getAttribute("schoolId");
        Long schoolId = schoolIdObj != null ? ((Number) schoolIdObj).longValue() : 0L;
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
            Object result = org.springframework.web.client.RestClient.builder().build()
                    .get()
                    .uri("https://vr.nju.edu.cn/njuxqapi/getAllBuilding")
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
    public CommonResult<Object> getMultiAdvConfig(
            @RequestParam(required = false) Long schoolId) {
        // 多业务广告通过 BbsConfig 管理，配置键: multi_adv_config
        return CommonResult.ok(bbsConfigService.getConfigAsMap("multi_adv_config", schoolId));
    }
}
