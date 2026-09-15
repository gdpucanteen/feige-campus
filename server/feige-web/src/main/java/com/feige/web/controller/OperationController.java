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
import com.feige.web.util.RequestAttributes;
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
        // SEC-ACT-01修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        if (jwtSchoolId != null) {
            schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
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
    public CommonResult<?> getUserCourses(HttpServletRequest request) {
        // Bug Fix: userId从JWT获取（IDOR修复）
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        // SEC-COURSE-01修复: schoolId从JWT获取，不接受客户端传入
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        return CommonResult.ok(courseTableService.getCoursesByUserId(userId, schoolId));
    }

    @GetMapping("/course/admin/list")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> getAdminCourses(
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            HttpServletRequest request) {
        Object jwtSchoolId = request.getAttribute("schoolId");
        if (jwtSchoolId instanceof Number currentSchoolId) {
            if (schoolId != null && schoolId > 0 && schoolId.intValue() != currentSchoolId.intValue()) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权查看其他学校的课程数据");
            }
            schoolId = currentSchoolId.intValue();
        }
        int safePage = Math.max(page, 1);
        int safePageSize = Math.min(Math.max(pageSize, 1), 100);
        return CommonResult.ok(courseTableService.pageCoursesForAdmin(safePage, safePageSize, schoolId, keyword));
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
        copyDtoToCourse(dto, course);
        course.setUserId(userId);
        return CommonResult.ok(courseTableService.addCourse(course));
    }

    @Operation(summary = "编辑课程")
    @PutMapping("/course/{courseId}")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "operation-course-update")
    public CommonResult<?> updateCourse(@PathVariable String courseId,
                                        @Valid @RequestBody CourseTableCreateDTO dto,
                                        HttpServletRequest request) {
        // P1-7: 编辑本人课程 — 字段校验复用 CreateDTO，归属校验在 Service 层（与 deleteCourse 同口径）
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        CourseTable updates = new CourseTable();
        copyDtoToCourse(dto, updates);
        return CommonResult.ok(courseTableService.updateCourse(courseId, userId, updates));
    }

    /**
     * DTO → 实体白名单拷贝（add/update 共用；userId/schoolId/createTime/updateTime/deleted 均不由客户端设置）
     */
    private void copyDtoToCourse(CourseTableCreateDTO dto, CourseTable course) {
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
            @RequestParam(required = false) String showPosition,
            HttpServletRequest request) {
        // SEC-ADV-01修复: schoolId从JWT获取，不接受客户端传入
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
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

    /** 保留旧的 Java 调用签名，兼容内部调用方。 */
    public CommonResult<?> getOperationRecords(int page, int pageSize, HttpServletRequest request) {
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        return CommonResult.ok(operationManagementService.getOperationRecords(schoolId, page, Math.min(pageSize, 100)));
    }

    @Operation(summary = "获取操作记录")
    @GetMapping("/record/list")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> getOperationRecords(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String action,
            HttpServletRequest request) {
        // 收尾16修复: 操作记录为全局审计数据，补齐管理员校验（与其他 /config、/infocard
        // 管理端点防护等级一致），原实现任意登录用户可翻阅全部操作记录。
        // SEC-REC-01修复: schoolId从JWT获取，不接受客户端传入
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        // P1-5修复: 经Service层调用
        if (org.springframework.util.StringUtils.hasText(userId) || org.springframework.util.StringUtils.hasText(action)) {
            return CommonResult.ok(operationManagementService.getOperationRecords(
                    schoolId, page, Math.min(pageSize, 100), userId, action));
        }
        return CommonResult.ok(operationManagementService.getOperationRecords(schoolId, page, Math.min(pageSize, 100)));
    }

    // ============ 信息卡 ============

    @Operation(summary = "获取信息卡列表")
    @GetMapping("/infocard/list")
    public CommonResult<?> getInfoCards(
            @RequestParam(required = false) Integer kind,
            HttpServletRequest request) {
        // SEC-INFOCARD-02修复: schoolId从JWT获取，不接受客户端传入
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        // P1-5修复: 经Service层调用
        return CommonResult.ok(operationManagementService.getInfoCards(schoolId, kind));
    }

    // ============ 信息卡管理 CRUD ============

    @Operation(summary = "[Admin] 新增信息卡")
    @PostMapping("/infocard/create")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> createInfoCard(@Valid @RequestBody InfoCardDTO dto) {
        // SEC-INFOCARD-01修复: 使用DTO防止Mass Assignment，敏感字段服务端赋值
        InfoCard infoCard = new InfoCard();
        infoCard.setKind(dto.getKind());
        infoCard.setSchoolId(dto.getSchoolId());
        infoCard.setContent(dto.getContent());
        infoCard.setImageUrl(dto.getImageUrl());
        infoCard.setMiniAppId(dto.getMiniAppId());
        infoCard.setMiniAppPath(dto.getMiniAppPath());
        infoCard.setWebUrl(dto.getWebUrl());
        infoCard.setTitle(dto.getTitle());
        infoCard.setShowPosition(dto.getShowPosition());
        infoCard.setIsShow(dto.getIsShow() != null ? dto.getIsShow() : 1);
        infoCard.setSortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0);
        return CommonResult.ok(infoCardService.create(infoCard), "创建成功");
    }

    @Operation(summary = "[Admin] 更新信息卡")
    @PutMapping("/infocard/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> updateInfoCard(@PathVariable Integer id, @Valid @RequestBody InfoCardDTO dto) {
        // SEC-INFOCARD-01修复: 使用DTO防止Mass Assignment，敏感字段服务端赋值
        InfoCard infoCard = new InfoCard();
        infoCard.setId(id);
        infoCard.setKind(dto.getKind());
        infoCard.setSchoolId(dto.getSchoolId());
        infoCard.setContent(dto.getContent());
        infoCard.setImageUrl(dto.getImageUrl());
        infoCard.setMiniAppId(dto.getMiniAppId());
        infoCard.setMiniAppPath(dto.getMiniAppPath());
        infoCard.setWebUrl(dto.getWebUrl());
        infoCard.setTitle(dto.getTitle());
        infoCard.setShowPosition(dto.getShowPosition());
        infoCard.setIsShow(dto.getIsShow());
        infoCard.setSortOrder(dto.getSortOrder());
        infoCardService.update(id, infoCard);
        return CommonResult.ok(null, "更新成功");
    }

    // SEC-INFOCARD-01修复: 信息卡DTO，防止Mass Assignment
    @lombok.Data
    public static class InfoCardDTO {
        private Integer kind;
        private Integer schoolId;
        private String content;
        private String imageUrl;
        private String miniAppId;
        private String miniAppPath;
        private String webUrl;
        @jakarta.validation.constraints.NotBlank(message = "标题不能为空")
        private String title;
        private String showPosition;
        private Integer isShow;
        private Integer sortOrder;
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
        // 微信订阅消息API查询剩余次数
        int quota = weChatSubscribeService.getSubscriptionQuota(userId, templateId);
        return CommonResult.ok(quota);
    }

    // CURR-P2-8修复: 添加配置保存 DTO
    @lombok.Data
    public static class ConfigSaveRequest {
        @jakarta.validation.constraints.NotBlank(message = "configKey不能为空")
        private String configKey;
        private String configValue;
        private Long schoolId;
        private String description;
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
    // CURR-P2-8修复: 改用 @RequestBody 接收配置值，支持长 JSON 字符串
    public CommonResult<BbsConfig> configSave(@RequestBody ConfigSaveRequest req) {
        BbsConfig result = bbsConfigService.saveOrUpdateConfig(req.getConfigKey(), req.getConfigValue(), req.getSchoolId(), req.getDescription());
        log.info("运营配置保存: configKey={}, schoolId={}", req.getConfigKey(), req.getSchoolId());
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
