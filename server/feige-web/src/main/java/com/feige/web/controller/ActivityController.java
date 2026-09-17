package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.social.entity.ActivityOwner;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.social.entity.SignUpInfo;
import com.feige.service.domain.social.service.ActivityOwnerService;
import com.feige.service.domain.social.service.SignUpService;
import com.feige.service.domain.user.service.PiiEncryptionService;
import com.feige.web.dto.ActivityCreateDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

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
    private final PiiEncryptionService piiEncryptionService;

    // ==================== 主办方管理 ====================

    @Operation(summary = "申请成为主办方")
    @PostMapping("/owner/apply")
    @com.feige.web.security.RateLimit(key = "user", limit = 3, window = 300, name = "activity-owner-apply")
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
    public CommonResult<PageResult<ActivityOwner>> getOwnerList(
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) Integer state,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        Integer currentSchool = currentSchoolId();
        if (currentSchool != null) schoolId = currentSchool;
        return CommonResult.ok(toPageResult(activityOwnerService.pageOwners(page, pageSize, schoolId, state)));
    }

    // ==================== 活动管理 ====================

    @Operation(summary = "创建活动(主办方)")
    @PostMapping
    @com.feige.web.security.RateLimit(key = "user", limit = 5, window = 300, name = "activity-create")
    public CommonResult<SignUpActivity> createActivity(@Valid @RequestBody ActivityCreateDTO dto) {
        String userId = SecurityUtils.getCurrentUserId();
        Long schoolId = SecurityUtils.getCurrentSchoolId();

        // 验证主办方资质
        ActivityOwner owner = activityOwnerService.getMyOwnerInfo(userId);
        if (owner == null || owner.getState() != 1) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "未认证主办方，无法创建活动");
        }

        // B11修复: 校验活动时间合法性
        if (dto.getDeadline() == null) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "活动截止时间不能为空");
        }
        if (dto.getDeadline().isBefore(LocalDateTime.now())) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "活动截止时间不能早于当前时间");
        }
        // 校验截止时间不能设置过远（最多180天后），防止异常数据
        if (dto.getDeadline().isAfter(LocalDateTime.now().plusDays(180))) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "活动截止时间不能超过180天");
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
    public CommonResult<PageResult<SignUpActivity>> getActivityList(
            @RequestParam(required = false) String ownerId,
            @RequestParam(defaultValue = "-1") int kind,
            @RequestParam(defaultValue = "-1") int state,
            @RequestParam(defaultValue = "-1") int schoolId,
            @RequestParam(defaultValue = "-1") int alumniOnly,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        Integer currentSchool = currentSchoolId();
        if (currentSchool != null) schoolId = currentSchool;
        // Public endpoint defaults to the service's signup-open state.
        if (state < 0) state = 0;
        return CommonResult.ok(toPageResult(signUpService.getActivityList(ownerId, kind, state, schoolId, alumniOnly, page, pageSize)));
    }

    @GetMapping("/admin/list")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<PageResult<SignUpActivity>> getAdminActivityList(
            @RequestParam(required = false) String ownerId,
            @RequestParam(defaultValue = "-1") int kind,
            @RequestParam(defaultValue = "-1") int state,
            @RequestParam(defaultValue = "-1") int alumniOnly,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        Integer schoolId = currentSchoolId();
        return CommonResult.ok(toPageResult(signUpService.getActivityList(ownerId, kind, state,
                schoolId == null ? -1 : schoolId, alumniOnly, page, pageSize)));
    }

    @Operation(summary = "获取活动详情(公开)")
    @GetMapping("/{activityId}")
    public CommonResult<SignUpActivity> getActivityDetail(@PathVariable String activityId) {
        SignUpActivity activity = signUpService.getActivityDetail(activityId);
        if (activity == null) throw new com.feige.common.exception.BusinessException(ErrorCode.NOT_FOUND, "活动不存在");
        Integer currentSchool = currentSchoolId();
        if (currentSchool != null && activity.getSchoolId() > 0
                && activity.getSchoolId() != currentSchool) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.FORBIDDEN, "无权访问其他学校的活动");
        }
        if (activity.getState() == 2) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.NOT_FOUND, "活动不存在或已取消");
        }
        return CommonResult.ok(activity);
    }

    @Operation(summary = "关闭活动(组织者或管理员)")
    @PostMapping("/{activityId}/close")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "activity-close")
    public CommonResult<Void> closeActivity(@PathVariable String activityId) {
        String userId = SecurityUtils.getCurrentUserId();
        // DIMC-05: 鉴权=活动创建者本人或管理员（与 verify/participants 端点同口径）；
        // 关闭动作服务层 CAS（仅报名中 state=0 可置已结束 state=1），并发重复关闭抛 CONFLICT
        SignUpActivity activity = signUpService.getActivityDetail(activityId);
        if (!userId.equals(activity.getOwnerId()) && !SecurityUtils.isAdmin()) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "仅组织者或管理员可关闭活动");
        }
        signUpService.closeActivity(activityId, userId);
        return CommonResult.ok(null, "活动已关闭");
    }

    // ==================== 报名管理 ====================

    @Operation(summary = "报名活动")
    @PostMapping("/{activityId}/sign-up")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "activity-signup")
    public CommonResult<SignUpInfo> signUp(
            @PathVariable String activityId,
            @Valid @RequestBody SignUpRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        ensureActivitySchool(activityId);
        SignUpInfo info = signUpService.signUp(activityId, userId, req.getName(), req.getPhone(), req.getRemark());
        return CommonResult.ok(info, "报名成功");
    }

    @Operation(summary = "取消报名")
    @DeleteMapping("/{activityId}/sign-up")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "activity-cancel-signup")
    public CommonResult<Void> cancelSignUp(@PathVariable String activityId) {
        String userId = SecurityUtils.getCurrentUserId();
        ensureActivitySchool(activityId);
        signUpService.cancelSignUp(activityId, userId);
        return CommonResult.ok(null, "已取消报名");
    }

    @Operation(summary = "活动签到")
    @PostMapping("/{activityId}/check-in")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "activity-checkin")
    public CommonResult<Void> checkIn(@PathVariable String activityId,
                                      @RequestBody(required = false) CheckInRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        ensureActivitySchool(activityId);
        // A-4/B12修复: 服务层 atomicCheckIn 使用 CAS 原子条件 UPDATE 防止重复签到
        // P0-7改造: 报名记录已签发核销码的活动，必须携带正确 verifyCode 才能签到
        // （防止用户提前自签）；存量无码记录 verifyCode 传空保持原行为
        signUpService.checkIn(activityId, userId, req == null ? null : req.getVerifyCode());
        return CommonResult.ok(null, "签到成功");
    }

    @Operation(summary = "查询我的报名记录(含签到码，仅本人可见)")
    @GetMapping("/{activityId}/my-signup")
    public CommonResult<SignUpInfo> getMySignUp(@PathVariable String activityId) {
        String userId = SecurityUtils.getCurrentUserId();
        ensureActivitySchool(activityId);
        // P0-7: 存量报名记录无核销码时服务层懒生成回写；未报名返回 null
        return CommonResult.ok(signUpService.getMySignUp(activityId, userId));
    }

    @Operation(summary = "组织者按核销码核销签到")
    @PostMapping("/{activityId}/verify")
    @com.feige.web.security.RateLimit(key = "user", limit = 30, window = 60, name = "activity-verify")
    public CommonResult<VerifyResultVO> verifyByCode(@PathVariable String activityId,
                                                     @Valid @RequestBody VerifyRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        // P0-7: 鉴权=活动创建者本人或管理员（与 participants 端点同口径）
        SignUpActivity activity = signUpService.getActivityDetail(activityId);
        if (!userId.equals(activity.getOwnerId()) && !SecurityUtils.isAdmin()) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "仅主办方可核销签到");
        }
        SignUpInfo info = signUpService.verifyByCode(activityId, req.getCode());
        VerifyResultVO vo = new VerifyResultVO();
        vo.setUserId(info.getUserId());
        vo.setName(info.getName());
        vo.setCheckedInTime(info.getCheckedInTime());
        vo.setCheckedInCount(signUpService.countCheckedIn(activityId));
        return CommonResult.ok(vo, "核销成功");
    }

    @Operation(summary = "检查是否已报名")
    @GetMapping("/{activityId}/signed-up")
    public CommonResult<Boolean> hasSignedUp(@PathVariable String activityId) {
        String userId = SecurityUtils.getCurrentUserId();
        ensureActivitySchool(activityId);
        return CommonResult.ok(signUpService.hasSignedUp(activityId, userId));
    }

    @Operation(summary = "获取活动报名列表(主办方)")
    @GetMapping("/{activityId}/participants")
    public CommonResult<PageResult<SignUpInfoVO>> getParticipants(
            @PathVariable String activityId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        String userId = SecurityUtils.getCurrentUserId();
        // S8修复: 验证当前用户是该活动的主办方或管理员，防止泄露报名者手机号等敏感信息
        SignUpActivity activity = signUpService.getActivityDetail(activityId);
        if (!userId.equals(activity.getOwnerId()) && !SecurityUtils.isAdmin()) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "仅主办方可查看报名列表");
        }
        // A-5/S8修复: 手机号脱敏 — 主办方可查看脱敏后的手机号(如 138****8000)用于联系报名者
        // SignUpInfo.phone 字段有 @JsonIgnore，不会直接序列化到 JSON
        // 这里通过 VO 返回脱敏后的 maskedPhone 字段
        Page<SignUpInfo> infoPage = signUpService.getSignUpList(activityId, page, pageSize);
        List<SignUpInfoVO> voList = infoPage.getRecords().stream()
                .map(info -> {
                    SignUpInfoVO vo = new SignUpInfoVO();
                    vo.setId(info.getId());
                    vo.setActivityId(info.getActivityId());
                    vo.setUserId(info.getUserId());
                    vo.setName(info.getName());
                    vo.setMaskedPhone(piiEncryptionService.maskPhone(info.getPhone()));
                    vo.setRemark(info.getRemark());
                    vo.setState(info.getState());
                    vo.setCreateTime(info.getCreateTime());
                    vo.setUpdateTime(info.getUpdateTime());
                    return vo;
                })
                .collect(Collectors.toList());
        Page<SignUpInfoVO> voPage = new Page<>(infoPage.getCurrent(), infoPage.getSize(), infoPage.getTotal());
        voPage.setRecords(voList);
        return CommonResult.ok(toPageResult(voPage));
    }

    @Operation(summary = "获取我报名的活动")
    @GetMapping("/my")
    public CommonResult<PageResult<SignUpActivity>> getMyActivities(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(toPageResult(signUpService.getMyActivities(userId, page, pageSize)));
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

    /** P0-7: 签到请求 — verifyCode 可选（报名记录有核销码时必填，服务层校验） */
    @Data
    public static class CheckInRequest {
        private String verifyCode;
    }

    /** P0-7: 组织者按码核销请求 */
    @Data
    public static class VerifyRequest {
        @jakarta.validation.constraints.NotBlank
        private String code;
    }

    /** P0-7: 核销结果VO — 核销成功后展示被核销人与活动已核销人数 */
    @Data
    public static class VerifyResultVO {
        private String userId;
        private String name;
        private LocalDateTime checkedInTime;
        private Long checkedInCount;
    }

    /**
     * 报名信息VO — A-5/S8修复: 手机号脱敏
     * 主办方/管理员查看报名列表时，返回脱敏后的手机号(如 138****8000)
     * 原始手机号不暴露在 API 响应中
     */
    @Data
    public static class SignUpInfoVO {
        private String id;
        private String activityId;
        private String userId;
        private String name;
        /** 脱敏后的手机号，如 138****8000 */
        private String maskedPhone;
        private String remark;
        private Integer state;
        private LocalDateTime createTime;
        private LocalDateTime updateTime;
    }

    private Integer currentSchoolId() {
        Long schoolId = SecurityUtils.getCurrentSchoolId();
        return schoolId == null ? null : schoolId.intValue();
    }

    private void ensureActivitySchool(String activityId) {
        Integer schoolId = currentSchoolId();
        if (schoolId == null) return;
        SignUpActivity activity = signUpService.getActivityDetail(activityId);
        if (activity != null && activity.getSchoolId() > 0 && activity.getSchoolId() != schoolId) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.FORBIDDEN, "无权访问其他学校的活动");
        }
    }

    /**
     * DIM-A2修复: 统一分页返回 PageResult（list/total/page/pageSize/hasMore），
     * 移除 CompatPage 双写（records+list、current+page、size+pageSize、hasMore+pages 同时序列化导致 payload 翻倍）。
     * 前端评估: mini 仅读 res.list；admin 读 data?.list || data?.records（list 优先）——两端均无需改动。
     */
    private static <T> PageResult<T> toPageResult(Page<T> source) {
        return PageResult.from(source);
    }
}
