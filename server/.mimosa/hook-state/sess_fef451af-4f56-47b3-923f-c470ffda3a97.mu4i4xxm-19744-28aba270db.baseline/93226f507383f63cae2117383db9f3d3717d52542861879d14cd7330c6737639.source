package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.PageBuilderTemplate;
import com.feige.service.domain.operation.service.PageBuilderTemplateSaveCommand;
import com.feige.service.domain.operation.service.PageTemplateLibraryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.experimental.Accessors;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 页面装修云端模板库 Controller（pm-editor P1-6）
 *
 * 与 PageBuilderController 的页面级 CRUD（bbs_page_template）完全隔离：
 * 模板为可复用资产，独立成表，保存前 schema 过 parsePageSchema 等价的服务端校验。
 * 删除权限：仅模板创建者或平台级管理员（JWT schoolId=0/空，与 SecurityUtils.isSuperAdmin 平台分支同口径）。
 */
@RestController
@RequestMapping("/v1/page-builder/templates")
@Tag(name = "页面装修云端模板库", description = "DIY编辑器可复用页面模板")
public class PageTemplateLibraryController {

    @Resource
    private PageTemplateLibraryService pageTemplateLibraryService;

    @GetMapping
    @Operation(summary = "模板列表（官方 + 本校 + 我的）")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 30, window = 60, name = "page-builder-template-list")
    public CommonResult<PageResult<PageBuilderTemplate>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String keyword,
            HttpServletRequest request) {
        return CommonResult.ok(pageTemplateLibraryService.listTemplates(
                schoolId(request), actorId(request), keyword, page, pageSize));
    }

    @PostMapping
    @Operation(summary = "保存为云端模板（schema 过 parsePageSchema 等价校验，≤500KB）")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "page-builder-template-save")
    public CommonResult<PageBuilderTemplate> save(@Valid @RequestBody SaveTemplateRequest body,
                                                  HttpServletRequest httpRequest) {
        // 与页面 save/draft 相同的 500KB 前置检查（fail-fast；canonicalSchema 内部还有字节级复核）
        if (body.getSchema() == null || body.getSchema().length() > 500_000) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "页面配置过大，请限制在500KB以内");
        }
        PageBuilderTemplate saved = pageTemplateLibraryService.saveTemplate(new PageBuilderTemplateSaveCommand(
                body.getName(), body.getDescription(), body.getSchema(), body.getThumbUrl(),
                schoolId(httpRequest), actorId(httpRequest)));
        return CommonResult.ok(saved);
    }

    @GetMapping("/{id}")
    @Operation(summary = "模板详情")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 30, window = 60, name = "page-builder-template-detail")
    public CommonResult<PageBuilderTemplate> detail(@PathVariable Long id, HttpServletRequest request) {
        return CommonResult.ok(pageTemplateLibraryService.getTemplate(id, schoolId(request)));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除模板（仅创建者/平台管理员）")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "page-builder-template-delete")
    public CommonResult<Void> delete(@PathVariable Long id, HttpServletRequest request) {
        pageTemplateLibraryService.deleteTemplate(id, schoolId(request), actorId(request));
        return CommonResult.ok();
    }

    private Integer schoolId(HttpServletRequest request) {
        Object value = request.getAttribute("schoolId");
        return value instanceof Number number ? number.intValue() : null;
    }

    private String actorId(HttpServletRequest request) {
        if (request != null && request.getUserPrincipal() != null && request.getUserPrincipal().getName() != null) {
            return request.getUserPrincipal().getName();
        }
        Object actor = request == null ? null : request.getAttribute("userId");
        return actor == null ? "admin" : String.valueOf(actor);
    }

    @Data
    @Accessors(chain = true)
    public static class SaveTemplateRequest {
        @NotBlank(message = "模板名称不能为空")
        @Size(max = 60, message = "模板名称不能超过60字")
        private String name;
        @Size(max = 255, message = "模板描述不能超过255字")
        private String description;
        @NotBlank(message = "页面配置不能为空")
        private String schema;
        @Size(max = 500, message = "缩略图地址过长")
        private String thumbUrl;
    }
}
