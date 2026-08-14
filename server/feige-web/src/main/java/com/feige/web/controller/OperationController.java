package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.BbsConfig;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.course.entity.CourseTable;
import com.feige.service.domain.operation.entity.Advertisement;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.course.service.CourseTableService;
import com.feige.service.domain.operation.service.OperationManagementService;
import com.feige.service.domain.social.service.SignUpService;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import com.feige.service.domain.user.entity.InfoCard;
import com.feige.service.domain.user.service.InfoCardService;
import com.feige.web.dto.ActivityCreateDTO;
import com.feige.web.dto.CourseTableCreateDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 运营管理控制器（合并版）
 * 迁移旧系统: SignUpController + CourseTableController + AdvertisementController
 *            + OperationRecordController + InfoCardController + SubscriptionCountController
 */
@Slf4j
@RestController
@RequestMapping("/v1/operation")
@RequiredArgsConstructor
@Tag(name = "运营管理", description = "报名/课表/广告/操作记录/信息卡/订阅/配置管理")
public class OperationController {

    private final SignUpService signUpService;
    private final CourseTableService courseTableService;
    private final OperationManagementService operationManagementService;
    private final WeChatSubscribeService weChatSubscribeService;
    private final BbsConfigService bbsConfigService;
    private final InfoCardService infoCardService;

    // ============ 报名活动 ============

    @Operation(summary = "创建报名活动")
    @PostMapping("/signup/create")
    @com.feige.web.security.RateLimit(key = "user", limit = 5, window = 300, name = "operation-signup-create")
    public CommonResult<?> createActivity(@Valid @RequestBody ActivityCreateDTO dto, HttpServletRequest request) {
        // Bug Fix: ownerId从JWT获取，不接受客户端传入
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        // BUG-P1-15修复: 从 DTO 构造 SignUpActivity 实体，state / currentCount 由服务端设置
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
        return CommonResult.ok(signUpService.createActivity(activity));
    }

    @Operation(summary = "活动列表")
    @GetMapping("/signup/list")
    public CommonResult<?> getActivityList(
            @RequestParam(required = false) String ownerId,
            @RequestParam(defaultValue = "-1") int kind,
            @RequestParam(defaultValue = "-1") int state,
            @RequestParam(defaultValue = "-1") int schoolId,
            @RequestParam(defaultValue = "-1") int alumniOnly,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request) {
        // 修复: ownerId从JWT获取，不接受客户端传入
        String userId = (String) request.getAttribute("userId");
        if (userId != null && ownerId == null) {
            ownerId = userId;
        }
        return CommonResult.ok(signUpService.getActivityList(ownerId, kind, state, schoolId, alumniOnly, page, Math.min(pageSize, 100)));
    }

    @Operation(summary = "活动详情")
    @GetMapping("/signup/{activityId}")
    public CommonResult<?> getActivityDetail(@PathVariable String activityId) {
        return CommonResult.ok(signUpService.getActivityDetail(activityId));
    }

    @Operation(summary = "删除报名活动")
    @DeleteMapping("/signup/{activityId}")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "operation-signup-delete")
    public CommonResult<?> deleteActivity(@PathVariable String activityId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        SignUpActivity activity = signUpService.getById(activityId);
        if (activity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "活动不存在");
        }
        // 校验归属: 活动创建者或管理员可删除
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        boolean isAdmin = auth != null && auth.getAuthorities() != null &&
                auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin && !userId.equals(activity.getOwnerId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权删除此活动");
        }
        signUpService.removeById(activityId);
        return CommonResult.ok(null, "删除成功");
    }

    // ============ 课程表 ============

    @Operation(summary = "获取用户课程列表")
    @GetMapping("/course/list")
    public CommonResult<?> getUserCourses(
            @RequestParam int schoolId,
            HttpServletRequest request) {
        // Bug Fix: userId从JWT获取（IDOR修复）
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return CommonResult.ok(courseTableService.getCoursesByUserId(userId, schoolId));
    }

    @Operation(summary = "添加课程")
    @PostMapping("/course/add")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "operation-course-add")
    public CommonResult<?> addCourse(@Valid @RequestBody CourseTableCreateDTO dto, HttpServletRequest request) {
        // Bug Fix: userId从JWT获取
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        // BUG-P1-15修复: 从 DTO 构造 CourseTable 实体，userId 由服务端设置
        CourseTable course = new CourseTable();
        course.setCourseName(dto.getCourseName());
        course.setCourseCode(dto.getCourseCode());
        course.setTeacherName(dto.getTeacherName());
        course.setCredits(dto.getCredits());
        course.setCourseType(dto.getCourseType());
        course.setCourseColor(dto.getCourseColor());
        course.setRemark(dto.getRemark());
        course.setWeekDay(dto.getWeekDay());
        course.setSectionStart(dto.getSectionStart());
        course.setSectionEnd(dto.getSectionEnd());
        course.setStartWeek(dto.getStartWeek());
        course.setEndWeek(dto.getEndWeek());
        course.setLocation(dto.getLocation());
        course.setUserId(userId);
        return CommonResult.ok(courseTableService.addCourse(course));
    }

    @Operation(summary = "删除课程")
    @DeleteMapping("/course/{courseId}")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "operation-course-delete")
    public CommonResult<?> deleteCourse(@PathVariable String courseId, HttpServletRequest request) {
        // 修复: IDOR — 校验课程归属
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return CommonResult.ok(courseTableService.deleteCourse(courseId, userId));
    }

    // ============ 广告 ============
    // 使用Advertisement实体直接查询

    @Operation(summary = "获取广告列表")
    @GetMapping("/adv/list")
    @com.feige.web.security.RateLimit(key = "user", limit = 30, window = 60, name = "adv-list")
    public CommonResult<?> getAdvList(
            @RequestParam int schoolId,
            @RequestParam(required = false) String showPosition) {
        // P1-5修复: 经Service层调用，不再直注Mapper
        return CommonResult.ok(operationManagementService.getAdvList(schoolId, showPosition));
    }

    @Operation(summary = "获取广告详情")
    @GetMapping("/adv/{advId}")
    @com.feige.web.security.RateLimit(key = "user", limit = 30, window = 60, name = "adv-detail")
    public CommonResult<?> getAdvDetail(@PathVariable String advId) {
        // 校验advId格式，防止注入异常
        if (advId == null || advId.trim().isEmpty() || advId.length() > 64) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "广告ID格式不合法");
        }
        Advertisement adv = operationManagementService.getAdvById(advId);
        if (adv == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "广告不存在");
        }
        return CommonResult.ok(adv);
    }

    // ============ 操作记录 ============

    @Operation(summary = "获取操作记录")
    @GetMapping("/record/list")
    public CommonResult<?> getOperationRecords(
            @RequestParam int schoolId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        // P1-5修复: 经Service层调用
        return CommonResult.ok(operationManagementService.getOperationRecords(schoolId, page, Math.min(pageSize, 100)));
    }

    // ============ 信息卡 ============

    @Operation(summary = "获取信息卡列表")
    @GetMapping("/infocard/list")
    public CommonResult<?> getInfoCards(
            @RequestParam int schoolId,
            @RequestParam(required = false) Integer kind) {
        // P1-5修复: 经Service层调用
        return CommonResult.ok(operationManagementService.getInfoCards(schoolId, kind));
    }

    // ============ 信息卡管理 CRUD ============

    @Operation(summary = "[Admin] 新增信息卡")
    @PostMapping("/infocard/create")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> createInfoCard(@RequestBody InfoCard infoCard) {
        return CommonResult.ok(infoCardService.create(infoCard), "创建成功");
    }

    @Operation(summary = "[Admin] 更新信息卡")
    @PutMapping("/infocard/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> updateInfoCard(@PathVariable Integer id, @RequestBody InfoCard infoCard) {
        infoCardService.update(id, infoCard);
        return CommonResult.ok(null, "更新成功");
    }

    @Operation(summary = "[Admin] 删除信息卡")
    @DeleteMapping("/infocard/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> deleteInfoCard(@PathVariable Integer id) {
        infoCardService.delete(id);
        return CommonResult.ok(null, "删除成功");
    }

    // ============ 订阅消息 ============

    @Operation(summary = "获取订阅消息剩余次数")
    @GetMapping("/subscription/count")
    public CommonResult<?> getSubscriptionCount(
            @RequestParam String templateId,
            HttpServletRequest request) {
        // Bug Fix: userId从JWT获取（IDOR修复）
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        // INFRA-060/TODO-001修复: 接入微信订阅消息API查询剩余次数
        int quota = weChatSubscribeService.getSubscriptionQuota(userId, templateId);
        return CommonResult.ok(quota);
    }

    // ============ T4.7: 运营配置 CRUD（admin 鉴权） ============

    @Operation(summary = "[Admin] 配置列表")
    @GetMapping("/config/list")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<List<BbsConfig>> configList(
            @RequestParam(required = false) Long schoolId) {
        return CommonResult.ok(bbsConfigService.getConfigsBySchool(schoolId));
    }

    @Operation(summary = "[Admin] 配置详情")
    @GetMapping("/config/{configKey}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<BbsConfig> configDetail(
            @PathVariable String configKey,
            @RequestParam(required = false) Long schoolId) {
        BbsConfig config = bbsConfigService.getConfig(configKey, schoolId);
        if (config == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "配置项不存在");
        }
        return CommonResult.ok(config);
    }

    @Operation(summary = "[Admin] 保存/更新配置")
    @PostMapping("/config/save")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "operation-config-save")
    public CommonResult<BbsConfig> configSave(
            @RequestParam String configKey,
            @RequestParam String configValue,
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) String description) {
        BbsConfig result = bbsConfigService.saveOrUpdateConfig(configKey, configValue, schoolId, description);
        log.info("运营配置保存: configKey={}, schoolId={}, operator={}",
                configKey, schoolId, org.springframework.security.core.context.SecurityContextHolder
                        .getContext().getAuthentication());
        return CommonResult.ok(result, "配置保存成功");
    }

    @Operation(summary = "[Admin] 删除配置")
    @DeleteMapping("/config/{configKey}")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "operation-config-delete")
    public CommonResult<Void> configDelete(
            @PathVariable String configKey,
            @RequestParam(required = false) Long schoolId) {
        BbsConfig config = bbsConfigService.getConfig(configKey, schoolId);
        if (config != null) {
            bbsConfigService.removeById(config.getId());
            log.info("运营配置删除: configKey={}, schoolId={}", configKey, schoolId);
        }
        return CommonResult.ok(null, "配置已删除");
    }
}
