package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.service.PageTemplateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.Data;
import lombok.experimental.Accessors;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 页面编辑器 Controller — DIY页面管理
 * 安全修复: 写操作(save/delete/publish)加管理员鉴权
 */
@RestController
@RequestMapping("/v1/page-builder")
@Tag(name = "页面编辑器", description = "DIY页面编辑器接口")
public class PageBuilderController {

    @Resource
    private PageTemplateService pageTemplateService;

    @GetMapping("/list")
    @Operation(summary = "获取页面列表")
    public CommonResult<List<PageTemplate>> list() {
        return CommonResult.ok(pageTemplateService.listAll());
    }

    @GetMapping("/{id}")
    @Operation(summary = "获取页面详情")
    public CommonResult<PageTemplate> detail(@PathVariable Long id) {
        return CommonResult.ok(pageTemplateService.getPageById(id));
    }

    @PostMapping("/save")
    @Operation(summary = "保存页面")
    public CommonResult<PageTemplate> save(@Valid @RequestBody SavePageRequest request, HttpServletRequest httpRequest) {
        requireAdmin(httpRequest);
        PageTemplate pageTemplate = new PageTemplate()
                .setId(request.getId())
                .setPageName(request.getPageName())
                .setPageKey(request.getPageKey())
                .setPageType(request.getPageType())
                .setSchema(request.getSchema());
        PageTemplate saved = pageTemplateService.savePage(pageTemplate);
        return CommonResult.ok(saved);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除页面")
    public CommonResult<Void> delete(@PathVariable Long id, HttpServletRequest httpRequest) {
        requireAdmin(httpRequest);
        pageTemplateService.deleteById(id);
        return CommonResult.ok();
    }

    @PostMapping("/{id}/publish")
    @Operation(summary = "发布页面 — 发布后小程序即时生效")
    public CommonResult<Void> publish(@PathVariable Long id, HttpServletRequest httpRequest) {
        requireAdmin(httpRequest);
        pageTemplateService.publish(id);
        return CommonResult.ok();
    }

    @GetMapping("/published/{pageKey}")
    @Operation(summary = "获取已发布的页面 — 供小程序端调用")
    public CommonResult<PageTemplate> getPublished(@PathVariable String pageKey) {
        PageTemplate page = pageTemplateService.getPublishedByKey(pageKey);
        if (page == null) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.NOT_FOUND, "页面未发布或不存在");
        }
        return CommonResult.ok(page);
    }

    @Data
    @Accessors(chain = true)
    public static class SavePageRequest {
        private Long id;
        private String pageName;
        private String pageKey;
        private Integer pageType;
        private String schema;
    }

    /**
     * 安全修复: 鉴权 — 仅管理员可操作页面编辑器写接口
     */
    private void requireAdmin(HttpServletRequest request) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null ||
                auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.FORBIDDEN, "需要管理员权限");
        }
    }
}
