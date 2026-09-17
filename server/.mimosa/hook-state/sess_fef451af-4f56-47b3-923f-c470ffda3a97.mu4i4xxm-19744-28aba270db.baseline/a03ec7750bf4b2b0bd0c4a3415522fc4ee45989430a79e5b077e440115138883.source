package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.enums.ContentState;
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
    // P2: 板块审批 — 可缺省依赖（单元测试无需注入）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.content.service.PlateService plateService;

    @Operation(summary = "帖子列表(管理)")
    @GetMapping
    public CommonResult<PageResult<Content>> getContents(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer state) {
        // 管理后台可以查看所有状态的帖子；传入 state 时按状态过滤（如审核页查待审核）
        Page<Content> p = contentService.pageContents(page, pageSize, null, null, keyword, "createTime", state);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "更新帖子状态")
    @PutMapping("/{contentId}/state")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-update-content-state")
    public CommonResult<Void> updateContentState(
            @PathVariable String contentId,
            @RequestParam int state) {
        // 修复Bug#45: Admin端也应校验state合法值
        if (state != ContentState.NORMAL.getCode()
                && state != ContentState.FOLDED.getCode()
                && state != ContentState.PENDING_REVIEW.getCode()
                && state != ContentState.TAKEN_DOWN.getCode()) {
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

    // P1-6: 置顶/取消置顶
    @Operation(summary = "置顶/取消置顶帖子")
    @PutMapping("/{contentId}/top")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-toggle-top")
    public CommonResult<Void> toggleTop(
            @PathVariable String contentId,
            @RequestParam boolean isTop) {
        contentService.toggleTop(contentId, isTop);
        return CommonResult.ok();
    }

    // P1-6: 加精/取消加精
    @Operation(summary = "加精/取消加精帖子")
    @PutMapping("/{contentId}/special")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-toggle-special")
    public CommonResult<Void> toggleSpecial(
            @PathVariable String contentId,
            @RequestParam boolean isSpecial) {
        contentService.toggleSpecial(contentId, isSpecial);
        return CommonResult.ok();
    }

    @Operation(summary = "删除帖子(admin)")
    @DeleteMapping("/{contentId}")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-delete-content")
    public CommonResult<Void> deleteContent(
            @PathVariable String contentId,
            HttpServletRequest request) {
        // P2: 管理端删除 — 类级 ADMIN 鉴权已满足 deleteContentByModerator 的信任前提
        String operatorId = (String) request.getAttribute("userId");
        contentService.deleteContentByModerator(contentId, operatorId);
        return CommonResult.ok();
    }

    @Operation(summary = "板块审批(通过/驳回自建板块)")
    @PutMapping("/plates/{plateId}/state")
    @com.feige.web.security.RateLimit(key = "user", limit = 20, window = 60, name = "admin-plate-state")
    public CommonResult<Void> updatePlateState(
            @PathVariable String plateId,
            @RequestParam int state) {
        // P2: 自建板块审核流 — state 仅允许 0(通过上线)/3(驳回)；用户端列表仅展示 0
        if (state != 0 && state != 3) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "非法的板块审批状态");
        }
        if (plateService == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.SYSTEM_ERROR, "板块服务不可用");
        }
        plateService.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<com.feige.service.domain.content.entity.Plate>()
                .eq(com.feige.service.domain.content.entity.Plate::getPlateId, plateId)
                .set(com.feige.service.domain.content.entity.Plate::getPlateState, state)
                .set(com.feige.service.domain.content.entity.Plate::getUpdateTime, java.time.LocalDateTime.now()));
        return CommonResult.ok();
    }

    // P1-6: 获取置顶帖子列表
    @Operation(summary = "获取置顶帖子列表")
    @GetMapping("/top")
    public CommonResult<java.util.List<Content>> getTopContents(
            @RequestParam(defaultValue = "0") int schoolId,
            @RequestParam(required = false) String plateId) {
        return CommonResult.ok(contentService.getTopContents(schoolId, plateId));
    }
}
