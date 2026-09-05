package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.Announcement;
import com.feige.service.domain.operation.service.AnnouncementService;
import com.feige.web.security.PublicApi;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 公告控制器 — ARCH-008: 独立公告表
 * 路径: /v1/announcement
 *
 * 管理端接口需要 ADMIN 权限
 * 公开接口（list published）无需登录
 */
@Slf4j
@RestController
@RequestMapping("/v1/announcement")
@RequiredArgsConstructor
@Tag(name = "公告管理", description = "公告CRUD/发布/下架")
public class AnnouncementController {

    private final AnnouncementService announcementService;

    // ============ 公开接口 ============

    @Operation(summary = "获取已发布公告列表(公开)")
    @GetMapping("/list")
    @PublicApi
    public CommonResult<PageResult<Announcement>> listPublished(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) Integer type,
            HttpServletRequest request
    ) {
        // schoolId 从 JWT 获取，未登录时使用参数
        Object jwtSchoolId = request.getAttribute("schoolId");
        if (jwtSchoolId != null) {
            schoolId = RequestAttributes.schoolIdInt(jwtSchoolId);
        }
        var p = announcementService.pagePublished(page, pageSize, schoolId, type);
        return CommonResult.ok(PageResult.from(p));
    }

    // ============ 管理端接口 ============

    @Operation(summary = "管理端公告列表(含草稿)")
    @GetMapping("/admin/list")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<PageResult<Announcement>> adminList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer type,
            @RequestParam(required = false) Integer state,
            HttpServletRequest request
    ) {
        var p = announcementService.pageAnnouncements(page, pageSize, type, state, jwtSchoolId(request));
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "创建公告(草稿)")
    @PostMapping("/create")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Announcement> create(@Valid @RequestBody AnnouncementRequest req, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Announcement announcement = new Announcement()
                .setTitle(req.getTitle())
                .setContent(req.getContent())
                .setType(req.getType())
                .setSchoolId(jwtSchoolId(request) != null ? jwtSchoolId(request) : 0)
                .setSortWeight(req.getSortWeight());
        return CommonResult.ok(announcementService.createAnnouncement(announcement, userId), "创建成功");
    }

    @Operation(summary = "更新公告")
    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> update(@PathVariable String id, @Valid @RequestBody AnnouncementRequest req, HttpServletRequest request) {
        Announcement announcement = new Announcement()
                .setTitle(req.getTitle())
                .setContent(req.getContent())
                .setType(req.getType())
                .setSchoolId(jwtSchoolId(request) != null ? jwtSchoolId(request) : 0)
                .setSortWeight(req.getSortWeight());
        announcementService.updateAnnouncement(id, announcement, jwtSchoolId(request));
        return CommonResult.ok();
    }

    @Operation(summary = "发布公告")
    @PostMapping("/{id}/publish")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> publish(@PathVariable String id, HttpServletRequest request) {
        announcementService.publish(id, jwtSchoolId(request));
        return CommonResult.ok(null, "发布成功");
    }

    @Operation(summary = "下架公告")
    @PostMapping("/{id}/unpublish")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> unpublish(@PathVariable String id, HttpServletRequest request) {
        announcementService.unpublish(id, jwtSchoolId(request));
        return CommonResult.ok(null, "已下架");
    }

    @Operation(summary = "删除公告")
    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> delete(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // BUG-236: 传递userId和isAdmin到Service层进行权限校验
        announcementService.deleteAnnouncement(id, userId, true, jwtSchoolId(request));
        return CommonResult.ok();
    }

    private Integer jwtSchoolId(HttpServletRequest request) {
        Object value = request.getAttribute("schoolId");
        return value instanceof Number number ? number.intValue() : null;
    }

    // ============ DTO ============

    @Data
    public static class AnnouncementRequest {
        @NotBlank(message = "标题不能为空")
        private String title;
        @NotBlank(message = "内容不能为空")
        private String content;
        private Integer type = 1; // 默认系统公告
        private Integer schoolId = 0; // 默认全局
        private Integer sortWeight = 0;
    }
}
