package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.CollectFolderService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * P1-8: 收藏夹
 * 路径: /v1/collect-folder/**
 */
@RestController
@RequestMapping("/v1/collect-folder")
@RequiredArgsConstructor
@Tag(name = "收藏夹", description = "多文件夹收藏管理")
public class CollectFolderController {

    private final CollectFolderService collectFolderService;

    @Operation(summary = "我的收藏夹列表（含内容数）")
    @GetMapping("/list")
    public CommonResult<List<Map<String, Object>>> list(HttpServletRequest request) {
        String userId = requireUserId(request);
        return CommonResult.ok(collectFolderService.listFolders(userId));
    }

    @Operation(summary = "新建收藏夹")
    @PostMapping("/create")
    @RateLimit(key = "user", limit = 10, window = 60, name = "collect-folder-create")
    public CommonResult<?> create(@RequestParam String name, HttpServletRequest request) {
        String userId = requireUserId(request);
        return CommonResult.ok(collectFolderService.create(userId, name));
    }

    @Operation(summary = "重命名收藏夹")
    @PutMapping("/{folderId}/name")
    @RateLimit(key = "user", limit = 10, window = 60, name = "collect-folder-rename")
    public CommonResult<Void> rename(
            @PathVariable String folderId,
            @RequestParam String name,
            HttpServletRequest request) {
        collectFolderService.rename(requireUserId(request), folderId, name);
        return CommonResult.ok();
    }

    @Operation(summary = "删除收藏夹（夹内收藏一并移除）")
    @DeleteMapping("/{folderId}")
    @RateLimit(key = "user", limit = 10, window = 60, name = "collect-folder-delete")
    public CommonResult<Void> delete(@PathVariable String folderId, HttpServletRequest request) {
        collectFolderService.delete(requireUserId(request), folderId);
        return CommonResult.ok();
    }

    @Operation(summary = "将帖子加入收藏夹")
    @PostMapping("/{folderId}/add")
    @RateLimit(key = "user", limit = 30, window = 60, name = "collect-folder-add")
    public CommonResult<Void> addItem(
            @PathVariable String folderId,
            @RequestParam String contentId,
            HttpServletRequest request) {
        collectFolderService.addItem(requireUserId(request), folderId, contentId);
        return CommonResult.ok();
    }

    @Operation(summary = "从收藏夹移除帖子")
    @PostMapping("/{folderId}/remove")
    @RateLimit(key = "user", limit = 30, window = 60, name = "collect-folder-remove")
    public CommonResult<Void> removeItem(
            @PathVariable String folderId,
            @RequestParam String contentId,
            HttpServletRequest request) {
        collectFolderService.removeItem(requireUserId(request), folderId, contentId);
        return CommonResult.ok();
    }

    @Operation(summary = "收藏夹内的帖子列表")
    @GetMapping("/{folderId}/contents")
    public CommonResult<PageResult<Content>> folderContents(
            @PathVariable String folderId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request) {
        Page<Content> p = collectFolderService.folderContents(requireUserId(request), folderId, page, pageSize);
        return CommonResult.ok(PageResult.from(p));
    }

    private String requireUserId(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }
}
