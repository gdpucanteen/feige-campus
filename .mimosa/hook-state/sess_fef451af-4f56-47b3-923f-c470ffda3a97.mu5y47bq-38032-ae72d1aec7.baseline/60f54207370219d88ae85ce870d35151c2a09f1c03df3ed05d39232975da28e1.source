package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.entity.BbsConfig;
import com.feige.service.domain.course.entity.CourseTable;
import com.feige.service.domain.operation.entity.Advertisement;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.course.service.CourseTableService;
import com.feige.service.domain.operation.service.OperationManagementService;
import com.feige.service.domain.social.service.SignUpService;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import com.feige.service.domain.user.entity.InfoCard;
import com.feige.service.domain.user.service.InfoCardService;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.web.dto.ActivityCreateDTO;
import com.feige.web.dto.CourseTableCreateDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.*;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("运营管理控制器测试")
class OperationControllerTest {

    @InjectMocks
    private OperationController operationController;

    @Mock
    private SignUpService signUpService;
    @Mock
    private CourseTableService courseTableService;
    @Mock
    private OperationManagementService operationManagementService;
    @Mock
    private WeChatSubscribeService weChatSubscribeService;
    @Mock
    private BbsConfigService bbsConfigService;
    @Mock
    private InfoCardService infoCardService;
    @Mock
    private HttpServletRequest request;

    private void setAdminContext() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "admin", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ==================== 报名活动 ====================

    @Test
    @DisplayName("正常场景 - 创建报名活动")
    void testCreateActivity_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(signUpService.createActivity(any())).thenReturn(new SignUpActivity());

        ActivityCreateDTO dto = new ActivityCreateDTO();
        dto.setTitle("活动");

        CommonResult<?> result = operationController.createActivity(dto, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("权限校验 - 未登录创建活动抛出UNAUTHORIZED")
    void testCreateActivity_notAuthenticated() {
        when(request.getAttribute("userId")).thenReturn(null);

        ActivityCreateDTO dto = new ActivityCreateDTO();
        dto.setTitle("活动");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> operationController.createActivity(dto, request));
        assertEquals(401, ex.getCode());
    }

    @Test
    @DisplayName("正常场景 - 活动列表(ownerId从JWT获取)")
    void testGetActivityList_ownerIdFromJwt() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(signUpService.getActivityList(any(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt()))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());

        CommonResult<?> result = operationController.getActivityList(null, -1, -1, -1, -1, 1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 活动列表(ownerId由参数传入)")
    void testGetActivityList_ownerIdFromParam() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(signUpService.getActivityList(eq("otherUser"), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt()))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());

        CommonResult<?> result = operationController.getActivityList("otherUser", -1, -1, -1, -1, 1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 活动列表(userId为null时ownerId不覆盖)")
    void testGetActivityList_userIdNull() {
        when(request.getAttribute("userId")).thenReturn(null);
        when(signUpService.getActivityList(isNull(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt()))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());

        CommonResult<?> result = operationController.getActivityList(null, -1, -1, -1, -1, 1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    void testGetActivityList_clampsPageSizeAndUsesJwtSchool() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(9L);
        when(signUpService.getActivityList(eq("user001"), eq(-1), eq(-1), eq(9), eq(-1), eq(1), eq(100)))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());
        CommonResult<?> result = operationController.getActivityList(null, -1, -1, -1, -1, 1, 1000, request);
        assertEquals(200, result.getCode());
        verify(signUpService).getActivityList("user001", -1, -1, 9, -1, 1, 100);
    }

    @Test
    @DisplayName("正常场景 - 活动详情")
    void testGetActivityDetail_success() {
        when(signUpService.getActivityDetail("act001")).thenReturn(new SignUpActivity());

        CommonResult<?> result = operationController.getActivityDetail("act001");

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 管理员删除活动")
    void testDeleteActivity_admin_success() {
        setAdminContext();
        when(request.getAttribute("userId")).thenReturn("admin001");
        SignUpActivity activity = new SignUpActivity();
        activity.setOwnerId("admin001");
        when(signUpService.getById("act001")).thenReturn(activity);

        CommonResult<?> result = operationController.deleteActivity("act001", request);

        assertEquals(200, result.getCode());
        verify(signUpService).removeById("act001");
    }

    @Test
    @DisplayName("正常场景 - 活动创建者删除自己的活动")
    void testDeleteActivity_owner_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        SignUpActivity activity = new SignUpActivity();
        activity.setOwnerId("user001");
        when(signUpService.getById("act001")).thenReturn(activity);

        CommonResult<?> result = operationController.deleteActivity("act001", request);

        assertEquals(200, result.getCode());
        verify(signUpService).removeById("act001");
    }

    @Test
    @DisplayName("权限校验 - 未登录删除活动抛出UNAUTHORIZED")
    void testDeleteActivity_notAuthenticated() {
        when(request.getAttribute("userId")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> operationController.deleteActivity("act001", request));
        assertEquals(401, ex.getCode());
    }

    @Test
    @DisplayName("边界条件 - 活动不存在抛出NOT_FOUND")
    void testDeleteActivity_notFound() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(signUpService.getById("act999")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> operationController.deleteActivity("act999", request));
        assertEquals(404, ex.getCode());
    }

    @Test
    @DisplayName("权限校验 - 非创建者非管理员删除活动抛出FORBIDDEN")
    void testDeleteActivity_forbidden() {
        when(request.getAttribute("userId")).thenReturn("user001");
        SignUpActivity activity = new SignUpActivity();
        activity.setOwnerId("otherUser");
        when(signUpService.getById("act001")).thenReturn(activity);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> operationController.deleteActivity("act001", request));
        assertEquals(403, ex.getCode());
    }

    // ==================== 课程表 ====================

    @Test
    @DisplayName("正常场景 - 获取用户课程列表")
    void testGetUserCourses_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(courseTableService.getCoursesByUserId("user001", 1))
                .thenReturn(List.of(new CourseTable()));

        CommonResult<?> result = operationController.getUserCourses(request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("权限校验 - 未登录获取课程抛出UNAUTHORIZED")
    void testGetUserCourses_notAuthenticated() {
        when(request.getAttribute("userId")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> operationController.getUserCourses(request));
        assertEquals(401, ex.getCode());
    }

    @Test
    void testGetAdminCourses_clampsBoundsWithoutJwtSchool() {
        when(courseTableService.pageCoursesForAdmin(1, 100, 3, "math")).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());
        CommonResult<?> result = operationController.getAdminCourses(3, "math", 0, 1000, request);
        assertEquals(200, result.getCode());
        verify(courseTableService).pageCoursesForAdmin(1, 100, 3, "math");
    }

    @Test
    void testGetAdminCourses_rejectsCrossSchoolRequest() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> operationController.getAdminCourses(2, null, 1, 20, request));
        assertEquals(403, ex.getCode());
        verifyNoInteractions(courseTableService);
    }

    @Test
    @DisplayName("正常场景 - 添加课程")
    void testAddCourse_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(courseTableService.addCourse(any())).thenReturn(new CourseTable());

        CourseTableCreateDTO dto = new CourseTableCreateDTO();
        dto.setCourseName("数学");

        CommonResult<?> result = operationController.addCourse(dto, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("权限校验 - 未登录添加课程抛出UNAUTHORIZED")
    void testAddCourse_notAuthenticated() {
        when(request.getAttribute("userId")).thenReturn(null);

        CourseTableCreateDTO dto = new CourseTableCreateDTO();
        dto.setCourseName("数学");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> operationController.addCourse(dto, request));
        assertEquals(401, ex.getCode());
    }

    @Test
    @DisplayName("正常场景 - 删除课程")
    void testDeleteCourse_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(courseTableService.deleteCourse("c1", "user001")).thenReturn(true);

        CommonResult<?> result = operationController.deleteCourse("c1", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 编辑课程(P1-7): DTO白名单拷贝后交由Service归属校验")
    void testUpdateCourse_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(courseTableService.updateCourse(eq("c1"), eq("user001"), any(CourseTable.class)))
                .thenReturn(new CourseTable());

        CourseTableCreateDTO dto = new CourseTableCreateDTO();
        dto.setCourseName("数学(改)");

        CommonResult<?> result = operationController.updateCourse("c1", dto, request);

        assertEquals(200, result.getCode());
        verify(courseTableService).updateCourse(eq("c1"), eq("user001"), argThat(c ->
                "数学(改)".equals(c.getCourseName())));
    }

    @Test
    @DisplayName("权限校验 - 未登录编辑课程抛出UNAUTHORIZED")
    void testUpdateCourse_notAuthenticated() {
        when(request.getAttribute("userId")).thenReturn(null);

        CourseTableCreateDTO dto = new CourseTableCreateDTO();
        dto.setCourseName("数学(改)");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> operationController.updateCourse("c1", dto, request));
        assertEquals(401, ex.getCode());
        verifyNoInteractions(courseTableService);
    }

    @Test
    @DisplayName("权限校验 - 未登录删除课程抛出UNAUTHORIZED")
    void testDeleteCourse_notAuthenticated() {
        when(request.getAttribute("userId")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> operationController.deleteCourse("c1", request));
        assertEquals(401, ex.getCode());
    }

    // ==================== 广告 ====================

    @Test
    @DisplayName("正常场景 - 获取广告列表")
    void testGetAdvList_success() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(operationManagementService.getAdvList(1, null)).thenReturn(List.of(new Advertisement()));

        CommonResult<?> result = operationController.getAdvList(null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取广告详情")
    void testGetAdvDetail_success() {
        Advertisement adv = new Advertisement();
        when(operationManagementService.getAdvById("adv001")).thenReturn(adv);

        CommonResult<?> result = operationController.getAdvDetail("adv001");

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 广告不存在")
    void testGetAdvDetail_notFound_throwsException() {
        when(operationManagementService.getAdvById("adv999")).thenReturn(null);

        assertThrows(BusinessException.class, () -> operationController.getAdvDetail("adv999"));
    }

    @Test
    @DisplayName("参数校验 - 广告ID格式不合法(空)")
    void testGetAdvDetail_invalidId_empty() {
        assertThrows(BusinessException.class, () -> operationController.getAdvDetail(""));
    }

    @Test
    @DisplayName("参数校验 - 广告ID格式不合法(过长)")
    void testGetAdvDetail_invalidId_tooLong() {
        assertThrows(BusinessException.class, () -> operationController.getAdvDetail("a".repeat(65)));
    }

    // ==================== 操作记录 ====================

    @Test
    @DisplayName("正常场景 - 获取操作记录")
    void testGetOperationRecords_success() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(operationManagementService.getOperationRecords(eq(1), eq(1), eq(10)))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());

        CommonResult<?> result = operationController.getOperationRecords(1, 10, request);

        assertEquals(200, result.getCode());
    }

    // ==================== 信息卡 ====================

    @Test
    @DisplayName("正常场景 - 获取信息卡列表")
    void testGetInfoCards_success() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(operationManagementService.getInfoCards(1, null)).thenReturn(List.of(new InfoCard()));

        CommonResult<?> result = operationController.getInfoCards(null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - [Admin]新增信息卡")
    void testCreateInfoCard_success() {
        InfoCard infoCard = new InfoCard();
        when(infoCardService.create(any(InfoCard.class))).thenReturn(infoCard);
        OperationController.InfoCardDTO dto = new OperationController.InfoCardDTO();
        dto.setTitle("信息卡");

        CommonResult<?> result = operationController.createInfoCard(dto);

        assertEquals(200, result.getCode());
        assertEquals("创建成功", result.getMessage());
    }

    @Test
    @DisplayName("正常场景 - [Admin]更新信息卡")
    void testUpdateInfoCard_success() {
        doNothing().when(infoCardService).update(eq(1), any(InfoCard.class));
        OperationController.InfoCardDTO dto = new OperationController.InfoCardDTO();
        dto.setTitle("信息卡");

        CommonResult<?> result = operationController.updateInfoCard(1, dto);

        assertEquals(200, result.getCode());
        assertEquals("更新成功", result.getMessage());
    }

    @Test
    @DisplayName("正常场景 - [Admin]删除信息卡")
    void testDeleteInfoCard_success() {
        doNothing().when(infoCardService).delete(1);

        CommonResult<?> result = operationController.deleteInfoCard(1);

        assertEquals(200, result.getCode());
        assertEquals("删除成功", result.getMessage());
    }

    // ==================== 订阅消息 ====================

    @Test
    @DisplayName("正常场景 - 获取订阅消息剩余次数")
    void testGetSubscriptionCount_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(weChatSubscribeService.getSubscriptionQuota("user001", "tpl001")).thenReturn(5);

        CommonResult<?> result = operationController.getSubscriptionCount("tpl001", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("权限校验 - 未登录获取订阅次数抛出UNAUTHORIZED")
    void testGetSubscriptionCount_notAuthenticated() {
        when(request.getAttribute("userId")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> operationController.getSubscriptionCount("tpl001", request));
        assertEquals(401, ex.getCode());
    }

    // ==================== 运营配置 CRUD ====================

    @Test
    @DisplayName("正常场景 - [Admin]配置列表")
    void testConfigList_success() {
        when(bbsConfigService.getConfigsBySchool(null)).thenReturn(List.of(new BbsConfig()));

        CommonResult<?> result = operationController.configList(null);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - [Admin]配置列表(带schoolId)")
    void testConfigList_withSchoolId() {
        when(bbsConfigService.getConfigsBySchool(1L)).thenReturn(List.of(new BbsConfig()));

        CommonResult<?> result = operationController.configList(1L);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - [Admin]配置详情")
    void testConfigDetail_success() {
        BbsConfig config = new BbsConfig();
        when(bbsConfigService.getConfig("key1", null)).thenReturn(config);

        CommonResult<?> result = operationController.configDetail("key1", null);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - [Admin]配置不存在抛出NOT_FOUND")
    void testConfigDetail_notFound() {
        when(bbsConfigService.getConfig("key999", null)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> operationController.configDetail("key999", null));
        assertEquals(404, ex.getCode());
    }

    @Test
    @DisplayName("正常场景 - [Admin]保存/更新配置")
    void testConfigSave_success() {
        setAdminContext();
        BbsConfig config = new BbsConfig();
        when(bbsConfigService.saveOrUpdateConfig(eq("key1"), eq("value1"), isNull(), isNull())).thenReturn(config);

        OperationController.ConfigSaveRequest req = new OperationController.ConfigSaveRequest();
        req.setConfigKey("key1");
        req.setConfigValue("value1");
        req.setSchoolId(null);
        req.setDescription(null);
        CommonResult<?> result = operationController.configSave(req);

        assertEquals(200, result.getCode());
        assertEquals("配置保存成功", result.getMessage());
    }

    @Test
    @DisplayName("正常场景 - [Admin]删除配置(存在)")
    void testConfigDelete_exists() {
        BbsConfig config = new BbsConfig();
        config.setId("1");
        when(bbsConfigService.getConfig("key1", null)).thenReturn(config);

        CommonResult<Void> result = operationController.configDelete("key1", null);

        assertEquals(200, result.getCode());
        assertEquals("配置已删除", result.getMessage());
        verify(bbsConfigService).removeById("1");
    }

    @Test
    @DisplayName("正常场景 - [Admin]删除配置(不存在)")
    void testConfigDelete_notExists() {
        when(bbsConfigService.getConfig("key999", null)).thenReturn(null);

        CommonResult<Void> result = operationController.configDelete("key999", null);

        assertEquals(200, result.getCode());
        assertEquals("配置已删除", result.getMessage());
        verify(bbsConfigService, never()).removeById(any());
    }
}
