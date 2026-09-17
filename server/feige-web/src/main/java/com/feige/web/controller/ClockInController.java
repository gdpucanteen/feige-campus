package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.social.entity.ClockInActivity;
import com.feige.service.domain.social.entity.ClockInRecord;
import com.feige.service.domain.social.service.ClockInService;
import com.feige.web.security.RateLimit;
import com.feige.common.security.SecurityUtils;
import com.feige.web.util.RequestAttributes;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 打卡功能控制器
 *
 * 打卡支付云函数本地化:
 * 原系统: payClockIn 云函数 → cloud.cloudPay.unifiedOrder → payClockInSuccess 回调
 * 新系统: /v1/clock-in/pay → ClockInService → PaymentService → 微信支付
 *         支付成功回调 → PaymentServiceImpl.fulfillBusinessOrder(CLOCK_IN) → ClockInService.confirmClockIn
 */
@Slf4j
@RestController
@RequestMapping("/v1/clock-in")
@RequiredArgsConstructor
@Tag(name = "打卡", description = "打卡活动/打卡支付/打卡记录")
public class ClockInController {

    private final ClockInService clockInService;

    @Operation(summary = "创建打卡活动(管理员)")
    @PostMapping("/activity/create")
    public CommonResult<ClockInActivity> createActivity(
            @Valid @RequestBody ClockInActivity activity,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // 鉴权: 仅管理员可创建
        requireAdmin(request);
        activity.setSchoolId(requireCurrentSchoolId(request));
        return CommonResult.ok(clockInService.createActivity(activity, userId), "创建成功");
    }

    @Operation(summary = "更新打卡活动（管理员）")
    @PutMapping("/activity/{activityId}")
    public CommonResult<ClockInActivity> updateActivity(@PathVariable String activityId,
                                                          @Valid @RequestBody ClockInActivity activity,
                                                          HttpServletRequest request) {
        requireAdmin(request);
        ensureActivitySchool(activityId, request);
        return CommonResult.ok(clockInService.updateActivity(activityId, activity), "更新成功");
    }

    @Operation(summary = "删除打卡活动（管理员）")
    @DeleteMapping("/activity/{activityId}")
    public CommonResult<Void> deleteActivity(@PathVariable String activityId, HttpServletRequest request) {
        requireAdmin(request);
        ensureActivitySchool(activityId, request);
        if (!clockInService.deleteActivity(activityId)) {
            return CommonResult.fail(com.feige.common.result.ErrorCode.NOT_FOUND, "打卡活动不存在");
        }
        return CommonResult.ok(null, "删除成功");
    }

    @Operation(summary = "获取打卡活动列表")
    @GetMapping("/activity/list")
    public CommonResult<List<ClockInActivity>> getActivityList(
            @RequestParam(required = false) Integer schoolId,
            HttpServletRequest request) {
        Long currentSchool = SecurityUtils.getCurrentSchoolId();
        if (currentSchool != null) schoolId = currentSchool.intValue();
        if (schoolId == null) {
            return CommonResult.fail(com.feige.common.result.ErrorCode.VALIDATION_ERROR, "缺少学校信息");
        }
        return CommonResult.ok(clockInService.getActivityList(schoolId));
    }

    @Operation(summary = "获取打卡活动详情")
    @GetMapping("/activity/{activityId}")
    public CommonResult<ClockInActivity> getActivityDetail(@PathVariable String activityId) {
        ClockInActivity activity = clockInService.getActivityDetail(activityId);
        if (activity == null) {
            // DIM-B2修复: 原 GBK/UTF-8 mojibake 文案恢复为正确中文（与 deleteActivity 的 NOT_FOUND 文案对齐）
            return CommonResult.fail(com.feige.common.result.ErrorCode.NOT_FOUND, "打卡活动不存在");
        }
        Long currentSchool = SecurityUtils.getCurrentSchoolId();
        if (currentSchool != null && activity.getSchoolId() != null && activity.getSchoolId().intValue() != currentSchool.intValue()) {
            return CommonResult.fail(com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的活动");
        }
        return CommonResult.ok(activity);
    }

    @Operation(summary = "打卡支付(创建支付订单)")
    @PostMapping("/pay")
    @RateLimit(key = "user", limit = 3, window = 60, name = "clock-in-pay")
    public CommonResult<Map<String, Object>> payClockIn(
            @RequestParam String activityId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        String appId = (String) request.getAttribute("appId");
        ensureActivitySchool(activityId, request);
        // BUG-010: appId 为 null 时直接传给 PaymentService，由服务端处理默认值
        return CommonResult.ok(clockInService.payClockIn(userId, activityId, appId));
    }

    @Operation(summary = "检查今日是否已打卡")
    @GetMapping("/check-today")
    public CommonResult<Map<String, Object>> checkToday(
            @RequestParam String activityId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        ensureActivitySchool(activityId, request);
        boolean hasClocked = clockInService.hasClockedToday(userId, activityId);
        return CommonResult.ok(Map.of("hasClocked", hasClocked));
    }

    @Operation(summary = "获取我的打卡记录")
    @GetMapping("/my-records")
    public CommonResult<List<ClockInRecord>> getMyRecords(
            @RequestParam String activityId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        ensureActivitySchool(activityId, request);
        return CommonResult.ok(clockInService.getMyRecords(userId, activityId));
    }

    @Operation(summary = "获取活动所有打卡记录(管理员)")
    @GetMapping("/all-records")
    public CommonResult<Map<String, Object>> getAllRecords(
            @RequestParam String activityId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            HttpServletRequest request) {
        requireAdmin(request);
        ensureActivitySchool(activityId, request);
        return CommonResult.ok(clockInService.getAllRecords(activityId, page, pageSize));
    }

    private Integer requireCurrentSchoolId(HttpServletRequest request) {
        Integer schoolId = RequestAttributes.schoolIdInt(request.getAttribute("schoolId"));
        if (schoolId == null || schoolId <= 0) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "无法获取学校信息，请重新登录");
        }
        return schoolId;
    }

    private void ensureActivitySchool(String activityId, HttpServletRequest request) {
        ClockInActivity activity = clockInService.getActivityDetail(activityId);
        if (activity == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "打卡活动不存在");
        }
        Integer currentSchoolId = requireCurrentSchoolId(request);
        if (activity.getSchoolId() == null || !currentSchoolId.equals(activity.getSchoolId().intValue())) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的打卡活动");
        }
    }

    private void requireAdmin(HttpServletRequest request) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null ||
                auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.FORBIDDEN, "需要管理员权限");
        }
    }
}
