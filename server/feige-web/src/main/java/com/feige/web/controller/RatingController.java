package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.rating.entity.RatingCategory;
import com.feige.service.domain.rating.entity.RatingObject;
import com.feige.service.domain.social.entity.UserRating;
import com.feige.service.domain.rating.service.RatingService;
import com.feige.web.security.RateLimit;
import com.feige.web.util.RequestAttributes;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 评分系统控制器 — 迁移自旧系统 RatingController
 * 路径: /v1/rating
 *
 * 重构: Controller 不再直注 Mapper，全部经 RatingService 调用
 */
@Slf4j
@RestController
@RequestMapping("/v1/rating")
@RequiredArgsConstructor
@Tag(name = "评分系统", description = "评分分类/对象/用户评分")
public class RatingController {

    private final RatingService ratingService;

    // ========== 分类管理 ==========

    @Operation(summary = "获取分类列表")
    @GetMapping("/category/list")
    public CommonResult<List<RatingCategory>> getCategoryList(@RequestParam Integer schoolId, HttpServletRequest request) {
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        if (jwtSchoolId != null && schoolId != null && schoolId != toSchoolId(jwtSchoolId)) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        return CommonResult.ok(ratingService.getCategoryList(schoolId));
    }

    @Operation(summary = "创建分类")
    @PostMapping("/category/create")
    public CommonResult<RatingCategory> createCategory(@Valid @RequestBody RatingCategory category, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // 租户边界由 JWT 决定，不能信任客户端携带的 schoolId。
        category.setSchoolId(requireCurrentSchoolId(request));
        RatingCategory created = ratingService.createCategory(category, userId);
        return CommonResult.ok(created, "创建成功");
    }

    @Operation(summary = "删除分类")
    @DeleteMapping("/category/delete/{categoryId}")
    public CommonResult<Void> deleteCategory(@PathVariable Long categoryId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        boolean isAdmin = isAdmin(request);
        ratingService.deleteCategory(categoryId, userId, isAdmin);
        return CommonResult.ok(null, "删除成功");
    }

    // ========== 评分对象管理 ==========

    @Operation(summary = "获取评分对象列表")
    @GetMapping("/object/list")
    public CommonResult<Map<String, Object>> getObjectList(
            @RequestParam Integer schoolId,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageSize,
            HttpServletRequest request) {
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        if (jwtSchoolId != null && schoolId != null && schoolId != toSchoolId(jwtSchoolId)) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        // FIX-BUG-03修复: 支持服务端分页，兼容旧版无分页参数的调用
        if (page != null && pageSize != null) {
            Page<RatingObject> p = ratingService.getObjectListPage(schoolId, categoryId, keyword, page, pageSize);
            Map<String, Object> result = new HashMap<>();
            result.put("list", p.getRecords());
            result.put("total", p.getTotal());
            return CommonResult.ok(result);
        }
        // 无分页参数时返回全量列表（兼容旧版前端）
        List<RatingObject> list = ratingService.getObjectList(schoolId, categoryId, keyword);
        Map<String, Object> legacyResult = new HashMap<>();
        legacyResult.put("list", list);
        legacyResult.put("total", list.size());
        return CommonResult.ok(legacyResult);
    }

    @Operation(summary = "获取评分对象详情")
    @GetMapping("/object/{objectId}")
    public CommonResult<RatingObject> getObjectDetail(@PathVariable Long objectId) {
        return CommonResult.ok(ratingService.getObjectDetail(objectId));
    }

    @Operation(summary = "创建评分对象")
    @PostMapping("/object/create")
    public CommonResult<RatingObject> createObject(@Valid @RequestBody RatingObject obj, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // 租户边界由 JWT 决定，避免创建评分对象时跨校写入。
        obj.setSchoolId(requireCurrentSchoolId(request));
        RatingObject created = ratingService.createObject(obj, userId);
        return CommonResult.ok(created, "创建成功");
    }

    // ========== 用户评分 ==========

    @Operation(summary = "用户评分")
    @PostMapping("/score")
    @RateLimit(key = "user", limit = 10, window = 60, name = "rating-score")
    public CommonResult<UserRating> rate(@Valid @RequestBody UserRating rating, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        UserRating result = ratingService.rate(rating, userId);
        return CommonResult.ok(result, "评分成功");
    }

    @Operation(summary = "获取对象的用户评分列表")
    @GetMapping("/score/list")
    public CommonResult<List<UserRating>> getRatingList(@RequestParam Long objectId) {
        return CommonResult.ok(ratingService.getRatingList(objectId));
    }

    /**
     * V3-R2-3: 查询当前用户对某评分对象的已有评分 — 已评用户进详情页即展示"我的评分"
     * 并禁用重复提交，而非提交被拒后才看到通用错误。未评分返回 data=null。
     */
    @Operation(summary = "查询我对某对象的评分（未评分返回空）")
    @GetMapping("/object/{objectId}/my")
    public CommonResult<Map<String, Object>> getMyRating(@PathVariable Long objectId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        UserRating my = ratingService.getMyRating(objectId, userId);
        if (my == null) {
            return CommonResult.ok(null);
        }
        Map<String, Object> result = new HashMap<>();
        result.put("score", my.getScore());
        result.put("comment", my.getComment());
        return CommonResult.ok(result);
    }

    @Operation(summary = "评分点赞")
    @PostMapping("/score/{ratingId}/like")
    public CommonResult<Void> likeRating(@PathVariable Long ratingId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        ratingService.likeRating(ratingId, userId);
        return CommonResult.ok(null, "点赞成功");
    }

    // ============ 课程评价专属特性 ============

    @Operation(summary = "评分点踩(课程评价专属)")
    @PostMapping("/score/{ratingId}/dislike")
    @RateLimit(key = "user", limit = 20, window = 60, name = "rating-dislike")
    public CommonResult<Void> dislikeRating(@PathVariable Long ratingId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        ratingService.dislikeRating(ratingId, userId);
        return CommonResult.ok(null, "点踩成功");
    }

    @Operation(summary = "按课程名/老师名搜索评分对象")
    @GetMapping("/search")
    public CommonResult<List<RatingObject>> searchByCourseOrTeacher(
            @RequestParam String keyword,
            @RequestParam(required = false) Integer schoolId,
            HttpServletRequest request) {
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        if (jwtSchoolId != null && schoolId != null && schoolId != toSchoolId(jwtSchoolId)) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        return CommonResult.ok(ratingService.searchByCourseOrTeacher(keyword, schoolId));
    }

    /**
     * 检查当前用户是否为管理员
     */
    private boolean isAdmin(HttpServletRequest request) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities() != null &&
                auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    }

    private int toSchoolId(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                // fall through to a typed authorization error
            }
        }
        throw new com.feige.common.exception.BusinessException(
                com.feige.common.result.ErrorCode.FORBIDDEN, "invalid school context");
    }

    private Integer requireCurrentSchoolId(HttpServletRequest request) {
        Integer schoolId = RequestAttributes.schoolIdInt(request.getAttribute("schoolId"));
        if (schoolId == null || schoolId <= 0) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "无法获取学校信息，请重新登录");
        }
        return schoolId;
    }
}
