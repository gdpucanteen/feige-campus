package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.service.PageTemplateDraftCommand;
import com.feige.service.domain.operation.service.PageTemplateDraftResult;
import com.feige.service.domain.operation.service.PageTemplatePublishCommand;
import com.feige.service.domain.operation.service.PageTemplateReleaseResult;
import com.feige.service.domain.operation.service.PageTemplateRollbackCommand;
import com.feige.service.domain.operation.service.PageTemplateService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import lombok.experimental.Accessors;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.security.access.prepost.PreAuthorize;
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

    @Resource
    private ObjectMapper objectMapper;

    @GetMapping("/list")
    @Operation(summary = "获取页面列表")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<List<PageTemplate>> list(HttpServletRequest request) {
        return CommonResult.ok(pageTemplateService.listAll(schoolId(request)));
    }

    @GetMapping("/{id}")
    @Operation(summary = "获取页面详情")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<PageTemplate> detail(@PathVariable Long id, HttpServletRequest request) {
        return CommonResult.ok(pageTemplateService.getPageById(id, schoolId(request)));
    }

    @PostMapping("/save")
    @Operation(summary = "保存页面")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "page-builder-save")
    public CommonResult<PageTemplate> save(@Valid @RequestBody SavePageRequest request, HttpServletRequest httpRequest) {
        // B18修复: 限制页面配置JSON大小，防止超大JSON导致数据库膨胀
        if (request.getSchema() != null && request.getSchema().length() > 500_000) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.VALIDATION_ERROR, "页面配置过大，请限制在500KB以内");
        }
        // 修复Bug#125: schema JSON XSS过滤
        // 方案: 解析JSON后递归遍历所有字符串值，对其中包含的HTML做Jsoup.clean过滤
        if (request.getSchema() != null && !request.getSchema().isEmpty()) {
            request.setSchema(sanitizeJsonString(request.getSchema()));
        }
        // 修复Bug#123: pageKey唯一性校验
        if (request.getPageKey() != null && !request.getPageKey().isEmpty()) {
            PageTemplate existing = pageTemplateService.getPublishedByKey(request.getPageKey(), schoolId(httpRequest));
            if (existing != null && !existing.getId().equals(request.getId())) {
                throw new com.feige.common.exception.BusinessException(
                        com.feige.common.result.ErrorCode.CONFLICT, "页面key已存在，请使用不同的key");
            }
        }
        Integer targetSchoolId = schoolId(httpRequest);
        PageTemplate existingForUpdate = null;
        if (request.getId() != null) {
            existingForUpdate = pageTemplateService.getPageById(request.getId(), targetSchoolId);
            if (existingForUpdate == null) {
                throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.NOT_FOUND, "页面不存在");
            }
            if (targetSchoolId == null) targetSchoolId = existingForUpdate.getSchoolId();
        }
        PageTemplate pageTemplate = new PageTemplate()
                .setId(request.getId())
                .setPageName(request.getPageName())
                .setPageKey(request.getPageKey())
                .setPageType(request.getPageType())
                .setSchoolId(targetSchoolId == null ? 0 : targetSchoolId)
                .setSchema(request.getSchema());
        PageTemplate saved = pageTemplateService.savePage(pageTemplate);
        return CommonResult.ok(saved);
    }

    /** Versioned draft write used by the editor. The legacy /save endpoint remains available for old clients. */
    @PostMapping("/draft")
    @Operation(summary = "保存页面草稿（版本化）")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 20, window = 60, name = "page-builder-draft")
    public CommonResult<PageTemplateDraftResult> saveDraft(@Valid @RequestBody SavePageRequest request,
                                                            HttpServletRequest httpRequest) {
        if (request.getSchema() != null && request.getSchema().length() > 500_000) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.VALIDATION_ERROR, "页面配置过大，请限制在500KB以内");
        }
        if (request.getSchema() != null && !request.getSchema().isEmpty()) {
            request.setSchema(sanitizeJsonString(request.getSchema()));
        }
        Integer schoolId = schoolId(httpRequest);
        PageTemplateDraftResult result = pageTemplateService.saveDraft(new PageTemplateDraftCommand(
                request.getId(), request.getPageName(), request.getPageKey(), request.getPageType(), schoolId,
                request.getSchema(), request.getExpectedVersion(), request.getClientMutationId(), actorId(httpRequest)));
        return CommonResult.ok(result);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除页面")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "page-builder-delete")
    public CommonResult<Void> delete(@PathVariable Long id, HttpServletRequest request) {
        pageTemplateService.deleteById(id, schoolId(request));
        return CommonResult.ok();
    }

    @PostMapping("/{id}/publish")
    @Operation(summary = "发布页面 — 发布后小程序即时生效")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "page-builder-publish")
    public CommonResult<Void> publish(@PathVariable Long id, HttpServletRequest request) {
        pageTemplateService.publish(id, schoolId(request));
        return CommonResult.ok();
    }

    /** Durable release endpoint. It writes a release outbox record and returns its id/state. */
    @PostMapping("/{id}/publish-version")
    @Operation(summary = "发布指定页面版本")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "page-builder-publish-version")
    public CommonResult<PageTemplateReleaseResult> publishVersion(@PathVariable Long id,
                                                                   @Valid @RequestBody(required = false) PublishPageRequest body,
                                                                   HttpServletRequest httpRequest) {
        Integer schoolId = schoolId(httpRequest);
        PublishPageRequest payload = body == null ? new PublishPageRequest() : body;
        PageTemplateReleaseResult result = pageTemplateService.publish(new PageTemplatePublishCommand(
                id, schoolId, payload.getExpectedVersion(), payload.getRevisionId(), payload.getReleaseId(),
                payload.getReleaseNote(), actorId(httpRequest)));
        return CommonResult.ok(result);
    }

    @GetMapping("/{id}/versions")
    @Operation(summary = "获取页面版本列表")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<PageResult<PageTemplateRevision>> versions(@PathVariable Long id,
                                                                    @RequestParam(defaultValue = "1") int page,
                                                                    @RequestParam(defaultValue = "20") int pageSize,
                                                                    HttpServletRequest httpRequest) {
        int safePage = Math.max(1, page);
        int safePageSize = Math.min(100, Math.max(1, pageSize));
        return CommonResult.ok(pageTemplateService.listVersions(id, safePage, safePageSize, schoolId(httpRequest)));
    }

    @GetMapping("/{id}/versions/{revisionId}")
    @Operation(summary = "获取页面版本详情")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<PageTemplateRevision> version(@PathVariable Long id, @PathVariable Long revisionId,
                                                       HttpServletRequest httpRequest) {
        return CommonResult.ok(pageTemplateService.getVersion(id, revisionId, schoolId(httpRequest)));
    }

    @PostMapping("/{id}/rollback")
    @Operation(summary = "回滚页面到指定版本")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "page-builder-rollback")
    public CommonResult<PageTemplateDraftResult> rollback(@PathVariable Long id,
                                                           @Valid @RequestBody RollbackPageRequest body,
                                                           HttpServletRequest httpRequest) {
        Integer schoolId = schoolId(httpRequest);
        return CommonResult.ok(pageTemplateService.rollback(new PageTemplateRollbackCommand(
                id, schoolId, body.getExpectedVersion(), body.getTargetRevisionId(), actorId(httpRequest))));
    }

    @GetMapping("/published/{pageKey}")
    @Operation(summary = "获取已发布的页面 — 供小程序端调用")
    public CommonResult<PageTemplate> getPublished(@PathVariable String pageKey, HttpServletRequest request) {
        PageTemplate page = pageTemplateService.getPublishedByKey(pageKey, schoolId(request));
        if (page == null) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.NOT_FOUND, "页面未发布或不存在");
        }
        return CommonResult.ok(page);
    }

    /**
     * 真机预览 schema（pm-editor P1-7）：返回当前草稿的 schema（无草稿修订时回退已发布版）。
     * 供小程序动态页以 debug 参数消费：pages/dynamic/index?key=<pageKey>&preview=1
     * （mini 侧消费另行实施）；发布链路零改动。
     */
    @GetMapping("/{id}/preview-schema")
    @Operation(summary = "获取真机预览 schema — 当前草稿（未保存则已发布版）")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 30, window = 60, name = "page-builder-preview-schema")
    public CommonResult<com.feige.service.domain.operation.service.PagePreviewSchema> previewSchema(
            @PathVariable Long id, HttpServletRequest request) {
        return CommonResult.ok(pageTemplateService.getPreviewSchema(id, schoolId(request)));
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
    public static class SavePageRequest {
        private Long id;
        @NotBlank(message = "页面名称不能为空")
        @Size(max = 100, message = "页面名称不能超过100字")
        private String pageName;
        @NotBlank(message = "页面key不能为空")
        @Size(max = 100, message = "页面key不能超过100字")
        private String pageKey;
        private Integer pageType;
        private String schema;
        private Integer expectedVersion;
        private String clientMutationId;
    }

    @Data
    public static class PublishPageRequest {
        private Integer expectedVersion;
        private Long revisionId;
        @Size(max = 100)
        private String releaseId;
        @Size(max = 500)
        private String releaseNote;
    }

    @Data
    public static class RollbackPageRequest {
        @jakarta.validation.constraints.NotNull
        private Long targetRevisionId;
        private Integer expectedVersion;
    }

    /**
     * 修复Bug#125: 递归清洗JSON中的字符串值，防止XSS
     * 解析JSON后遍历所有字符串值，用Jsoup.clean做HTML白名单过滤，不破坏JSON结构
     */
    @SuppressWarnings("unchecked")
    private String sanitizeJsonString(String json) {
        try {
            Object parsed = objectMapper.readValue(json, Object.class);
            Object sanitized = sanitizeObject(parsed);
            return objectMapper.writeValueAsString(sanitized);
        } catch (Exception e) {
            // Malformed schema must never be persisted. Regex cleanup cannot
            // preserve JSON structure and would make a broken draft publishable.
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR,
                    "页面配置JSON格式无效");
        }
    }

    @SuppressWarnings("unchecked")
    private Object sanitizeObject(Object obj) {
        if (obj instanceof String str) {
            // 对字符串值做HTML白名单过滤
            return Jsoup.clean(str, Safelist.relaxed());
        } else if (obj instanceof java.util.Map<?, ?> map) {
            java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
            for (var entry : map.entrySet()) {
                result.put(String.valueOf(entry.getKey()), sanitizeObject(entry.getValue()));
            }
            return result;
        } else if (obj instanceof java.util.List<?> list) {
            java.util.List<Object> result = new java.util.ArrayList<>();
            for (var item : list) {
                result.add(sanitizeObject(item));
            }
            return result;
        }
        return obj;
    }
}
