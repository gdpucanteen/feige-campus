package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.SearchService;
import com.feige.web.security.RateLimit;
import com.feige.web.util.RequestAttributes;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 搜索控制器 — ES升级版
 * 迁移旧系统: ElasticSearchController + CommonSearchService
 *
 * 重构: Controller直注Mapper改为经SearchService层
 *
 * 搜索策略:
 * 1. 优先使用 Elasticsearch 全文搜索（当es.enabled=true且ES服务可用时）
 * 2. 降级为 MySQL LIKE 搜索（当ES不可用时）
 */
@Slf4j
@RestController
@RequestMapping("/v1/search")
@RequiredArgsConstructor
@Tag(name = "搜索", description = "帖子搜索/用户搜索/时光机")
public class SearchController {

    private final SearchService searchService;

    @Operation(summary = "帖子搜索(ES优先/MySQL降级)")
    @GetMapping("/content")
    @RateLimit(key = "ip", limit = 30, window = 60, name = "search-content")
    public CommonResult<?> searchContent(
            @RequestParam String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer searchDuration,
            @RequestParam(required = false) String userId,
            jakarta.servlet.http.HttpServletRequest request) {

        // SEC-RISK-005: schoolId 从 JWT 获取，移除客户端参数
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);

        Map<String, Object> result = searchService.searchContent(keyword, schoolId, page, Math.min(pageSize, 50),
                searchDuration, userId);
        return CommonResult.ok(result);
    }

    @Operation(summary = "用户发帖搜索")
    @GetMapping("/user-content")
    @RateLimit(key = "ip", limit = 30, window = 60, name = "search-user-content")
    public CommonResult<?> searchUserContent(
            @RequestParam String searchUserId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            jakarta.servlet.http.HttpServletRequest request) {
        // SEC-RISK-005: schoolId 从 JWT 获取
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);

        Page<Content> result = searchService.searchUserContent(searchUserId, schoolId, page, Math.min(pageSize, 50));
        return CommonResult.ok(result);
    }

    @Operation(summary = "时光机搜索")
    @GetMapping("/history")
    @RateLimit(key = "ip", limit = 30, window = 60, name = "search-history")
    public CommonResult<?> searchHistory(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "0") int duration,
            @RequestParam(required = false) String userId,
            jakarta.servlet.http.HttpServletRequest request) {
        // SEC-RISK-005: schoolId 从 JWT 获取
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);

        Page<Content> result = searchService.searchHistory(schoolId, page, Math.min(pageSize, 50), duration, userId);
        return CommonResult.ok(result);
    }

    @Operation(summary = "搜索建议(自动补全)")
    @GetMapping("/suggest")
    @RateLimit(key = "ip", limit = 30, window = 60, name = "search-suggest")
    public CommonResult<List<String>> suggest(@RequestParam String prefix,
                                                jakarta.servlet.http.HttpServletRequest request) {
        // SEC-RISK-005: schoolId 从 JWT 获取
        Object jwtSchoolId = request.getAttribute("schoolId");
        Integer schoolId = RequestAttributes.schoolIdInt(jwtSchoolId);
        return CommonResult.ok(searchService.suggest(prefix, schoolId));
    }

    @Operation(summary = "热门搜索词")
    @GetMapping("/hot-keywords")
    @RateLimit(key = "ip", limit = 30, window = 60, name = "search-hot-keywords")
    public CommonResult<List<String>> hotKeywords(jakarta.servlet.http.HttpServletRequest request) {
        // SEC-RISK-005: schoolId 从 JWT 获取
        Object jwtSchoolId = request.getAttribute("schoolId");
        Integer schoolId = RequestAttributes.schoolIdInt(jwtSchoolId);
        return CommonResult.ok(searchService.hotKeywords(schoolId));
    }

    @Operation(summary = "用户搜索(按昵称模糊，脱敏返回)")
    @GetMapping("/user")
    @RateLimit(key = "ip", limit = 30, window = 60, name = "search-user")
    public CommonResult<?> searchUser(
            @RequestParam String keyword,
            jakarta.servlet.http.HttpServletRequest request) {
        // P1-3: 搜索页用户Tab — 仅返回昵称/头像/等级等公开字段
        return CommonResult.ok(searchService.searchUser(keyword));
    }
}
