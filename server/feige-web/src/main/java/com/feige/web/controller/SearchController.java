package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.SearchService;
import com.feige.web.security.RateLimit;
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
            @RequestParam int schoolId,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer searchDuration,
            @RequestParam(required = false) String userId,
            jakarta.servlet.http.HttpServletRequest request) {

        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        if (jwtSchoolId != null && schoolId != ((Number) jwtSchoolId).intValue()) {
            return CommonResult.fail(com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }

        Map<String, Object> result = searchService.searchContent(keyword, schoolId, pageNum, pageSize,
                searchDuration, userId);
        return CommonResult.ok(result);
    }

    @Operation(summary = "用户发帖搜索")
    @GetMapping("/user-content")
    public CommonResult<?> searchUserContent(
            @RequestParam String searchUserId,
            @RequestParam int schoolId,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize,
            jakarta.servlet.http.HttpServletRequest request) {
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        if (jwtSchoolId != null && schoolId != ((Number) jwtSchoolId).intValue()) {
            return CommonResult.fail(com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }

        Page<Content> result = searchService.searchUserContent(searchUserId, schoolId, pageNum, pageSize);
        return CommonResult.ok(result);
    }

    @Operation(summary = "时光机搜索")
    @GetMapping("/history")
    public CommonResult<?> searchHistory(
            @RequestParam int schoolId,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "0") int duration,
            @RequestParam(required = false) String userId,
            jakarta.servlet.http.HttpServletRequest request) {
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        if (jwtSchoolId != null && schoolId != ((Number) jwtSchoolId).intValue()) {
            return CommonResult.fail(com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }

        Page<Content> result = searchService.searchHistory(schoolId, pageNum, pageSize, duration, userId);
        return CommonResult.ok(result);
    }

    @Operation(summary = "搜索建议(自动补全)")
    @GetMapping("/suggest")
    public CommonResult<List<String>> suggest(@RequestParam String prefix,
                                                @RequestParam(required = false) Integer schoolId) {
        return CommonResult.ok(searchService.suggest(prefix, schoolId));
    }

    @Operation(summary = "热门搜索词")
    @GetMapping("/hot-keywords")
    public CommonResult<List<String>> hotKeywords(@RequestParam(required = false) Integer schoolId) {
        return CommonResult.ok(searchService.hotKeywords(schoolId));
    }
}
