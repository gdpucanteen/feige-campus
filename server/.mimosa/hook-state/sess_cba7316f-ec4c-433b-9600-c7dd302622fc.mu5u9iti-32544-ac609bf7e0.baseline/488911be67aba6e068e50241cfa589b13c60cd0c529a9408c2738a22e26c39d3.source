package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.service.PlateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 板块控制器 — 迁移自原始 PlateController
 * 原始路径: /plate/* → 新路径: /v1/plate/*
 */
@Slf4j
@RestController
@RequestMapping("/v1/plate")
@RequiredArgsConstructor
@Tag(name = "板块管理", description = "板块创建/查询/关注")
public class PlateController {

    private final PlateService plateService;
    // P2-16b: 版主展示
    private final com.feige.service.domain.content.service.PlateModeratorService plateModeratorService;

    @Operation(summary = "创建板块")
    @PostMapping("/create")
    public CommonResult<Plate> createPlate(@Valid @RequestBody Plate plate, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        plate.setUserId(userId);
        // Bug#32修复: schoolId从JWT令牌强制注入，防止客户端篡改跨校创建板块
        Object schoolIdObj = request.getAttribute("schoolId");
        if (schoolIdObj != null) {
            Integer currentSchoolId = RequestAttributes.schoolIdInt(schoolIdObj);
            if (currentSchoolId != null) plate.setSchoolId(currentSchoolId);
        }
        // P2: 自建板块审核流 — 管理员创建直接上线(0)，普通用户创建进入待审核(2)
        // 服务端强制覆盖，客户端不可伪造；save 前设置避免二次 update
        boolean isAdmin = isRequestAdmin();
        plate.setPlateState(isAdmin ? 0 : 2);
        Plate result = plateService.createPlate(plate);
        if (!isAdmin) {
            return CommonResult.ok(result, "板块创建成功，审核通过后上线");
        }
        return CommonResult.ok(result, "板块创建成功");
    }

    /** P2: 判断当前请求者是否管理员 */
    private boolean isRequestAdmin() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities() != null
                && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    }

    @Operation(summary = "获取板块列表")
    @GetMapping("/list")
    public CommonResult<List<Plate>> getPlateList(
            @RequestParam int schoolId,
            @RequestParam(defaultValue = "0") int cateId,
            HttpServletRequest request
    ) {
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        Integer currentSchoolId = RequestAttributes.schoolIdInt(jwtSchoolId);
        if (currentSchoolId != null && schoolId != currentSchoolId) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        List<Plate> plates = plateService.getPlateList(schoolId, cateId);
        // 收尾修复(r02 BUG-33): 回填当前用户 joined 字段（查 bbs_userplate）
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            plates.forEach(p -> p.setJoined(false));
        } else {
            var joinedIds = plateService.getJoinedPlateIds(userId,
                    plates.stream().map(Plate::getPlateId).collect(java.util.stream.Collectors.toSet()));
            plates.forEach(p -> p.setJoined(joinedIds.contains(p.getPlateId())));
        }
        return CommonResult.ok(plates);
    }

    @Operation(summary = "获取板块详情")
    @GetMapping("/{plateId}")
    public CommonResult<Plate> getPlateInfo(
            @PathVariable String plateId,
            HttpServletRequest request
    ) {
        Plate plate = plateService.getPlateInfo(plateId);
        if (plate == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "plate not found");
        }
        if (plate.getSchoolId() != null) {
            Object jwtSchoolId = request.getAttribute("schoolId");
            Integer currentSchoolId = RequestAttributes.schoolIdInt(jwtSchoolId);
            if (currentSchoolId != null && !plate.getSchoolId().equals(currentSchoolId)) {
                throw new com.feige.common.exception.BusinessException(
                        com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
            }
        }
        // 收尾修复(r02 BUG-33): 回填当前用户 joined 字段
        String userId = (String) request.getAttribute("userId");
        plate.setJoined(userId != null && plateService.isJoin(plateId, userId));
        // P2: 自建板块审核流 — 待审核(2)/已驳回(3)板块仅创建者与管理员可见
        if (plate.getPlateState() != 0
                && (userId == null || !userId.equals(plate.getUserId())) && !isRequestAdmin()) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "板块不存在");
        }
        return CommonResult.ok(plate);
    }

    @Operation(summary = "获取板块版主列表（公开，含创建者标记）")
    @GetMapping("/{plateId}/moderators")
    public CommonResult<List<Map<String, Object>>> getPlateModerators(@PathVariable String plateId) {
        // P2-16b: 板块详情页版主展示 — 仅返回公开字段
        return CommonResult.ok(plateModeratorService.listModerators(plateId));
    }

    @Operation(summary = "获取当前用户已加入的板块")
    @GetMapping("/my-plates")
    public CommonResult<List<Plate>> getMyPlates(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null || userId.isBlank()) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.UNAUTHORIZED, "请先登录");
        }
        return CommonResult.ok(plateService.getMyPlates(userId));
    }

    @Operation(summary = "关注/取消关注板块")
    @PostMapping("/{plateId}/join")
    public CommonResult<Boolean> toggleJoin(@PathVariable String plateId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        boolean joined = plateService.toggleJoin(plateId, userId);
        return CommonResult.ok(joined, joined ? "关注成功" : "取消关注");
    }

    @Operation(summary = "分页查询板块（管理后台）")
    @GetMapping("/page")
    public CommonResult<PageResult<Plate>> pagePlates(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) String keyword,
            HttpServletRequest request
    ) {
        // Bug#19修复: 管理后台接口增加管理员权限校验
        requireAdmin(request);
        var p = plateService.pagePlates(page, pageSize, schoolId, keyword);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "更新板块（管理后台）")
    @PutMapping("/{plateId}")
    public CommonResult<Plate> updatePlate(
            @PathVariable String plateId,
            @Valid @RequestBody Plate plate,
            HttpServletRequest request) {
        requireAdmin(request);
        plate.setPlateId(plateId);
        // schoolId从JWT强制注入，防止跨校篡改
        Object schoolIdObj = request.getAttribute("schoolId");
        if (schoolIdObj != null) {
            Integer currentSchoolId = RequestAttributes.schoolIdInt(schoolIdObj);
            if (currentSchoolId != null) plate.setSchoolId(currentSchoolId);
        }
        plateService.updateById(plate);
        return CommonResult.ok(plate, "板块更新成功");
    }

    @Operation(summary = "删除板块（管理后台）")
    @DeleteMapping("/{plateId}")
    public CommonResult<Void> deletePlate(
            @PathVariable String plateId,
            HttpServletRequest request) {
        requireAdmin(request);
        // 校验板块归属
        Plate plate = plateService.getPlateInfo(plateId);
        if (plate != null && plate.getSchoolId() != null) {
            Object jwtSchoolId = request.getAttribute("schoolId");
            Integer currentSchoolId = RequestAttributes.schoolIdInt(jwtSchoolId);
            if (currentSchoolId != null && !plate.getSchoolId().equals(currentSchoolId)) {
                throw new com.feige.common.exception.BusinessException(
                        com.feige.common.result.ErrorCode.FORBIDDEN, "无权删除其他学校的板块");
            }
        }
        plateService.removeById(plateId);
        return CommonResult.ok();
    }

    private void requireAdmin(HttpServletRequest request) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null ||
                auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.FORBIDDEN, "需要管理员权限");
        }
    }
}
