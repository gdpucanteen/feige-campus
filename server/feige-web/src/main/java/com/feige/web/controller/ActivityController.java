package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.social.entity.ActivityOwner;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.social.entity.SignUpInfo;
import com.feige.service.domain.social.service.ActivityOwnerService;
import com.feige.service.domain.social.service.SignUpService;
import com.feige.web.dto.ActivityCreateDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

/**
 * 活动控制器 — 补齐第9章缺失核心功能
 *
 * 功能:
 *  1. 主办方管理（申请/查询/审核）
 *  2. 活动管理（创建/列表/详情）
 *  3. 报名管理（报名/取消/签到/列表）
 */
@Slf4j
@RestController
@RequestMapping("/v1/activity")
@RequiredArgsConstructor
@Tag(name = "活动报名", description = "主办方/活动/报名签到")
public class ActivityController {

    private final SignUpService signUpService;
    private final ActivityOwnerService activityOwnerService;

    // ==================== 主办方管理 ====================

    @Operation(summary = "申请成为主办方")
    @PostMapping("/owner/apply")
    public CommonResult<ActivityOwner> applyOwner(@Valid @RequestBody OwnerApplyRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        Long schoolId = SecurityUtils.getCurrentSchoolId();
        ActivityOwner owner = activityOwnerService.applyOwner(
                userId,
                req.getOwnerName(),
                req.getOwnerType(),
                req.getContactInfo(),
                schoolId != null ? schoolId.intValue() : null
        );
        return CommonResult.ok(owner, "申请已提交");
    }

    @Operation(summary = "获取我的主办方信息")
    @GetMapping("/owner/me")
    public CommonResult<ActivityOwner> getMyOwnerInfo() {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(activityOwnerService.getMyOwnerInfo(userId));
    }

    @Operation(summary = "获取主办方列表(公开)")
    @GetMapping("/owner/list")
    public CommonResult<Page<ActivityOwner>> getOwnerList(
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) Integer state,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return CommonResult.ok(activityOwnerService.pageOwners(page, pageSize, schoolId, state));
    }

    // ==================== 活动管理 ====================

    @Operation(summary = "创建活动(主办方)")
    @PostMapping
    public CommonResult<SignUpActivity> createActivity(@Valid @RequestBody ActivityCreateDTO dto) {
        String userId = SecurityUtils.getCurrentUserId();
        Long schoolId = SecurityUtils.getCurrentSchoolId();

        // 验证主办方资质
        ActivityOwner owner = activityOwnerService.getMyOwnerInfo(userId);
        if (owner == null || owner.getState() != 1) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "未认证主办方，无法创建活动");
        }

        // BUG-P1-15修复: 从 DTO 构造 SignUpActivity 实体，ownerId / schoolId / state 由服务端设置
        SignUpActivity activity = new SignUpActivity();
        activity.setTitle(dto.getTitle());
        activity.setContent(dto.getContent());
        activity.setImage(dto.getImage());
        activity.setKind(dto.getKind());
        activity.setAlumniOnly(dto.getAlumniOnly());
        activity.setLink(dto.getLink());
        activity.setDeposit(dto.getDeposit());
        activity.setQuota(dto.getQuota());
        activity.setDeadline(dto.getDeadline());
        activity.setOwnerId(userId);
        if (schoolId != null) {
            activity.setSchoolId(schoolId.intValue());
        }
        return CommonResult.ok(signUpService.createActivity(activity), "活动创建成功");
    }

    @Operation(summary = "获取活动列表(公开)")
    @GetMapping("/list")
    public CommonResult<Page<SignUpActivity>> getActivityList(
            @RequestParam(required = false) String ownerId,
            @RequestParam(defaultValue = "-1") int kind,
            @RequestParam(defaultValue = "-1") int state,
            @RequestParam(defaultValue = "-1") int schoolId,
            @RequestParam(defaultValue = "-1") int alumniOnly,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return CommonResult.ok(signUpService.getActivityList(ownerId, kind, state, schoolId, alumniOnly, page, pageSize));
    }

    @Operation(summary = "获取活动详情(公开)")
    @GetMapping("/{activityId}")
    public CommonResult<SignUpActivity> getActivityDetail(@PathVariable String activityId) {
        return CommonResult.ok(signUpService.getActivityDetail(activityId));
    }

    // ==================== 报名管理 ====================

    @Operation(summary = "报名活动")
    @PostMapping("/{activityId}/sign-up")
    public CommonResult<SignUpInfo> signUp(
            @PathVariable String activityId,
            @Valid @RequestBody SignUpRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        SignUpInfo info = signUpService.signUp(activityId, userId, req.getName(), req.getPhone(), req.getRemark());
        return CommonResult.ok(info, "报名成功");
    }

    @Operation(summary = "取消报名")
    @DeleteMapping("/{activityId}/sign-up")
    public CommonResult<Void> cancelSignUp(@PathVariable String activityId) {
        String userId = SecurityUtils.getCurrentUserId();
        signUpService.cancelSignUp(activityId, userId);
        return CommonResult.ok(null, "已取消报名");
    }

    @Operation(summary = "活动签到")
    @PostMapping("/{activityId}/check-in")
    public CommonResult<Void> checkIn(@PathVariable String activityId) {
        String userId = SecurityUtils.getCurrentUserId();
        signUpService.checkIn(activityId, userId);
        return CommonResult.ok(null, "签到成功");
    }

    @Operation(summary = "检查是否已报名")
    @GetMapping("/{activityId}/signed-up")
    public CommonResult<Boolean> hasSignedUp(@PathVariable String activityId) {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(signUpService.hasSignedUp(activityId, userId));
    }

    @Operation(summary = "获取活动报名列表(主办方)")
    @GetMapping("/{activityId}/participants")
    public CommonResult<Page<SignUpInfo>> getParticipants(
            @PathVariable String activityId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        String userId = SecurityUtils.getCurrentUserId();
        // 修复: 验证当前用户是该活动的主办方，防止泄露报名者手机号等敏感信息
        SignUpActivity activity = signUpService.getActivityDetail(activityId);
        if (!userId.equals(activity.getOwnerId()) && !SecurityUtils.isAdmin()) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "仅主办方可查看报名列表");
        }
        return CommonResult.ok(signUpService.getSignUpList(activityId, page, pageSize));
    }

    @Operation(summary = "获取我报名的活动")
    @GetMapping("/my")
    public CommonResult<Page<SignUpActivity>> getMyActivities(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(signUpService.getMyActivities(userId, page, pageSize));
    }

    // ==================== DTO ====================

    @Data
    public static class OwnerApplyRequest {
        @NotBlank private String ownerName;
        private int ownerType = 1; // 默认个人
        private String contactInfo;
    }

    @Data
    public static class SignUpRequest {
        @NotBlank private String name;
        private String phone;
        private String remark;
    }
}
