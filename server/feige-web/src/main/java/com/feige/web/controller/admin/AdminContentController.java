package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 帖子/内容管理
 * 路径: /v1/admin/contents/**
 */
@RestController
@RequestMapping("/v1/admin/contents")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-内容管理", description = "帖子管理接口")
public class AdminContentController {

    private final ContentService contentService;

    @Operation(summary = "帖子列表(管理)")
    @GetMapping
    public CommonResult<PageResult<Content>> getContents(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer state) {
        // 管理后台可以查看所有状态的帖子
        Page<Content> p = contentService.pageContents(page, pageSize, null, null, keyword, "createTime");
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "更新帖子状态")
    @PutMapping("/{contentId}/state")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-update-content-state")
    public CommonResult<Void> updateContentState(
            @PathVariable String contentId,
            @RequestParam int state) {
        // 修复Bug#45: Admin端也应校验state合法值
        if (state != 0 && state != 1 && state != 2 && state != 3) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "非法的帖子状态值");
        }
        contentService.updateContentState(contentId, state);
        return CommonResult.ok();
    }

    @Operation(summary = "折叠帖子")
    @PostMapping("/{contentId}/fold")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-fold-content")
    public CommonResult<Void> foldContent(
            @PathVariable String contentId,
            @RequestParam(required = false) String reason,
            HttpServletRequest request) {
        String operatorId = (String) request.getAttribute("userId");
        contentService.foldContent(contentId, operatorId, reason);
        return CommonResult.ok();
    }
}
