package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.social.entity.ActivityOwner;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.social.entity.SignUpInfo;
import com.feige.service.domain.social.service.ActivityOwnerService;
import com.feige.service.domain.social.service.SignUpService;
import com.feige.service.domain.user.service.PiiEncryptionService;
import com.feige.web.controller.ActivityController.OwnerApplyRequest;
import com.feige.web.controller.ActivityController.SignUpRequest;
import com.feige.web.dto.ActivityCreateDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("活动控制器测试")
class ActivityControllerTest {

    @Mock private SignUpService signUpService;
    @Mock private ActivityOwnerService activityOwnerService;
    @Mock private PiiEncryptionService piiEncryptionService;
    @InjectMocks private ActivityController controller;

    @Test
    @DisplayName("申请主办方-正常应成功")
    void testApplyOwner_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);
            ActivityOwner owner = new ActivityOwner();
            owner.setUserId("user001");
            when(activityOwnerService.applyOwner(eq("user001"), anyString(), anyInt(), anyString(), anyInt()))
                    .thenReturn(owner);
            OwnerApplyRequest req = new OwnerApplyRequest();
            req.setOwnerName("测试社团");
            req.setOwnerType(1);
            req.setContactInfo("12345678");
            CommonResult<ActivityOwner> result = controller.applyOwner(req);
            assertEquals(200, result.getCode());
            assertEquals("申请已提交", result.getMessage());
        }
    }

    @Test
    @DisplayName("申请主办方-schoolId为null应传null")
    void testApplyOwner_schoolIdNull() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(null);
            ActivityOwner owner = new ActivityOwner();
            when(activityOwnerService.applyOwner(eq("user001"), anyString(), anyInt(), anyString(), isNull()))
                    .thenReturn(owner);
            OwnerApplyRequest req = new OwnerApplyRequest();
            req.setOwnerName("个人主办");
            req.setOwnerType(1);
            req.setContactInfo("email@test.com");
            CommonResult<ActivityOwner> result = controller.applyOwner(req);
            assertEquals(200, result.getCode());
        }
    }

    @Test
    @DisplayName("获取我的主办方信息-存在应返回数据")
    void testGetMyOwnerInfo_found() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ActivityOwner owner = new ActivityOwner();
            owner.setState(1);
            when(activityOwnerService.getMyOwnerInfo("user001")).thenReturn(owner);
            CommonResult<ActivityOwner> result = controller.getMyOwnerInfo();
            assertEquals(200, result.getCode());
            assertNotNull(result.getData());
        }
    }

    @Test
    @DisplayName("获取我的主办方信息-不存在应返回null")
    void testGetMyOwnerInfo_notFound() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user002");
            when(activityOwnerService.getMyOwnerInfo("user002")).thenReturn(null);
            CommonResult<ActivityOwner> result = controller.getMyOwnerInfo();
            assertEquals(200, result.getCode());
            assertNull(result.getData());
        }
    }

    @Test
    @DisplayName("获取主办方列表-正常应返回分页数据")
    void testGetOwnerList_success() {
        Page<ActivityOwner> page = new Page<>(1, 20);
        page.setRecords(List.of(new ActivityOwner()));
        page.setTotal(1);
        when(activityOwnerService.pageOwners(1, 20, null, null)).thenReturn(page);
        CommonResult<PageResult<ActivityOwner>> result = controller.getOwnerList(null, null, 1, 20);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
        assertEquals(1, result.getData().getList().size());
        assertFalse(result.getData().isHasMore());
    }

    @Test
    @DisplayName("DIM-A2修复 - 分页响应为PageResult单契约，不再双写records/current/size重复键")
    void testPagedResponse_pageResultShapeOnly() throws Exception {
        Page<ActivityOwner> page = new Page<>(1, 20);
        page.setRecords(List.of(new ActivityOwner()));
        page.setTotal(1);
        when(activityOwnerService.pageOwners(1, 20, null, null)).thenReturn(page);
        CommonResult<PageResult<ActivityOwner>> result = controller.getOwnerList(null, null, 1, 20);

        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        String json = mapper.writeValueAsString(result.getData());
        // PageResult 单契约字段齐全
        assertTrue(json.contains("\"list\""));
        assertTrue(json.contains("\"total\""));
        assertTrue(json.contains("\"page\""));
        assertTrue(json.contains("\"pageSize\""));
        assertTrue(json.contains("\"hasMore\""));
        // CompatPage 双写键不再出现（payload 减半）
        assertFalse(json.contains("\"records\""));
        assertFalse(json.contains("\"current\""));
        assertFalse(json.contains("\"pages\""));
    }

    @Test
    @DisplayName("创建活动-非主办方应被拒绝")
    void testCreateActivity_notOwner_forbidden() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);
            when(activityOwnerService.getMyOwnerInfo("user001")).thenReturn(null);
            ActivityCreateDTO dto = new ActivityCreateDTO();
            dto.setTitle("测试活动");
            dto.setDeadline(LocalDateTime.now().plusDays(7));
            CommonResult<SignUpActivity> result = controller.createActivity(dto);
            assertEquals(403, result.getCode());
            assertTrue(result.getMessage().contains("未认证主办方"));
        }
    }

    @Test
    @DisplayName("创建活动-主办方未审核应被拒绝")
    void testCreateActivity_ownerNotApproved_forbidden() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);
            ActivityOwner owner = new ActivityOwner();
            owner.setState(0);
            when(activityOwnerService.getMyOwnerInfo("user001")).thenReturn(owner);
            ActivityCreateDTO dto = new ActivityCreateDTO();
            dto.setTitle("测试活动");
            dto.setDeadline(LocalDateTime.now().plusDays(7));
            CommonResult<SignUpActivity> result = controller.createActivity(dto);
            assertEquals(403, result.getCode());
        }
    }

    @Test
    @DisplayName("创建活动-截止时间为空应返回校验失败")
    void testCreateActivity_deadlineNull() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);
            ActivityOwner owner = new ActivityOwner();
            owner.setState(1);
            when(activityOwnerService.getMyOwnerInfo("user001")).thenReturn(owner);
            ActivityCreateDTO dto = new ActivityCreateDTO();
            dto.setTitle("测试活动");
            dto.setDeadline(null);
            CommonResult<SignUpActivity> result = controller.createActivity(dto);
            assertEquals(80001, result.getCode());
            assertTrue(result.getMessage().contains("截止时间不能为空"));
        }
    }

    @Test
    @DisplayName("创建活动-截止时间早于当前应返回校验失败")
    void testCreateActivity_deadlinePast() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);
            ActivityOwner owner = new ActivityOwner();
            owner.setState(1);
            when(activityOwnerService.getMyOwnerInfo("user001")).thenReturn(owner);
            ActivityCreateDTO dto = new ActivityCreateDTO();
            dto.setTitle("测试活动");
            dto.setDeadline(LocalDateTime.now().minusDays(1));
            CommonResult<SignUpActivity> result = controller.createActivity(dto);
            assertEquals(80001, result.getCode());
            assertTrue(result.getMessage().contains("不能早于当前时间"));
        }
    }

    @Test
    @DisplayName("创建活动-截止时间超180天应返回校验失败")
    void testCreateActivity_deadlineTooFar() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);
            ActivityOwner owner = new ActivityOwner();
            owner.setState(1);
            when(activityOwnerService.getMyOwnerInfo("user001")).thenReturn(owner);
            ActivityCreateDTO dto = new ActivityCreateDTO();
            dto.setTitle("测试活动");
            dto.setDeadline(LocalDateTime.now().plusDays(200));
            CommonResult<SignUpActivity> result = controller.createActivity(dto);
            assertEquals(80001, result.getCode());
            assertTrue(result.getMessage().contains("不能超过180天"));
        }
    }

    @Test
    @DisplayName("创建活动-正常应成功")
    void testCreateActivity_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);
            ActivityOwner owner = new ActivityOwner();
            owner.setState(1);
            when(activityOwnerService.getMyOwnerInfo("user001")).thenReturn(owner);
            SignUpActivity created = new SignUpActivity();
            created.setId("act001");
            when(signUpService.createActivity(any(SignUpActivity.class))).thenReturn(created);
            ActivityCreateDTO dto = new ActivityCreateDTO();
            dto.setTitle("测试活动");
            dto.setDeadline(LocalDateTime.now().plusDays(7));
            dto.setQuota(100);
            CommonResult<SignUpActivity> result = controller.createActivity(dto);
            assertEquals(200, result.getCode());
            assertEquals("活动创建成功", result.getMessage());
        }
    }

    @Test
    @DisplayName("获取活动列表-正常应返回分页数据")
    void testGetActivityList_success() {
        Page<SignUpActivity> page = new Page<>(1, 20);
        page.setRecords(List.of(new SignUpActivity()));
        page.setTotal(1);
        when(signUpService.getActivityList(null, -1, 0, -1, -1, 1, 20)).thenReturn(page);
        CommonResult<PageResult<SignUpActivity>> result = controller.getActivityList(null, -1, -1, -1, -1, 1, 20);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
        assertEquals(1, result.getData().getList().size());
        assertEquals(20, result.getData().getPageSize());
    }

    @Test
    @DisplayName("获取活动详情-正常应返回数据")
    void testGetActivityDetail_success() {
        SignUpActivity activity = new SignUpActivity();
        activity.setId("act001");
        when(signUpService.getActivityDetail("act001")).thenReturn(activity);
        CommonResult<SignUpActivity> result = controller.getActivityDetail("act001");
        assertEquals(200, result.getCode());
        assertEquals("act001", result.getData().getId());
    }

    @Test
    @DisplayName("报名活动-正常应成功")
    void testSignUp_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            SignUpInfo info = new SignUpInfo();
            info.setId("signup001");
            when(signUpService.signUp(eq("act001"), eq("user001"), anyString(), anyString(), anyString()))
                    .thenReturn(info);
            SignUpRequest req = new SignUpRequest();
            req.setName("张三");
            req.setPhone("13800138000");
            req.setRemark("备注");
            CommonResult<SignUpInfo> result = controller.signUp("act001", req);
            assertEquals(200, result.getCode());
            assertEquals("报名成功", result.getMessage());
        }
    }

    @Test
    @DisplayName("取消报名-正常应成功")
    void testCancelSignUp_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            doNothing().when(signUpService).cancelSignUp("act001", "user001");
            CommonResult<Void> result = controller.cancelSignUp("act001");
            assertEquals(200, result.getCode());
            assertEquals("已取消报名", result.getMessage());
        }
    }

    @Test
    @DisplayName("活动签到-正常应成功")
    void testCheckIn_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            doNothing().when(signUpService).checkIn("act001", "user001", null);
            CommonResult<Void> result = controller.checkIn("act001", null);
            assertEquals(200, result.getCode());
            assertEquals("签到成功", result.getMessage());
        }
    }

    @Test
    @DisplayName("检查是否已报名-已报名应返回true")
    void testHasSignedUp_true() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(signUpService.hasSignedUp("act001", "user001")).thenReturn(true);
            CommonResult<Boolean> result = controller.hasSignedUp("act001");
            assertEquals(200, result.getCode());
            assertTrue(result.getData());
        }
    }

    @Test
    @DisplayName("检查是否已报名-未报名应返回false")
    void testHasSignedUp_false() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(signUpService.hasSignedUp("act001", "user001")).thenReturn(false);
            CommonResult<Boolean> result = controller.hasSignedUp("act001");
            assertEquals(200, result.getCode());
            assertFalse(result.getData());
        }
    }

    @Test
    @DisplayName("获取报名列表-非主办方应被拒绝")
    void testGetParticipants_notOwner_forbidden() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user002");
            ms.when(SecurityUtils::isAdmin).thenReturn(false);
            SignUpActivity activity = new SignUpActivity();
            activity.setOwnerId("user001");
            when(signUpService.getActivityDetail("act001")).thenReturn(activity);
            CommonResult<?> result = controller.getParticipants("act001", 1, 20);
            assertEquals(403, result.getCode());
            assertTrue(result.getMessage().contains("仅主办方可查看"));
        }
    }

    @Test
    @DisplayName("获取报名列表-主办方应返回脱敏数据")
    void testGetParticipants_owner_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::isAdmin).thenReturn(false);
            SignUpActivity activity = new SignUpActivity();
            activity.setOwnerId("user001");
            when(signUpService.getActivityDetail("act001")).thenReturn(activity);
            Page<SignUpInfo> infoPage = new Page<>(1, 20);
            SignUpInfo info = new SignUpInfo();
            info.setId("si001");
            info.setPhone("13800138000");
            infoPage.setRecords(List.of(info));
            infoPage.setTotal(1);
            when(signUpService.getSignUpList("act001", 1, 20)).thenReturn(infoPage);
            when(piiEncryptionService.maskPhone("13800138000")).thenReturn("138****8000");
            CommonResult<PageResult<ActivityController.SignUpInfoVO>> result = controller.getParticipants("act001", 1, 20);
            assertEquals(200, result.getCode());
            assertNotNull(result.getData());
            // DIM-A2: PageResult 单契约 — 通过 list 解包，脱敏手机号透出
            assertEquals(1, result.getData().getList().size());
            assertEquals("138****8000", result.getData().getList().get(0).getMaskedPhone());
        }
    }

    @Test
    @DisplayName("获取我报名的活动-正常应返回分页数据")
    void testGetMyActivities_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            Page<SignUpActivity> page = new Page<>(1, 20);
            page.setRecords(List.of(new SignUpActivity()));
            page.setTotal(1);
            when(signUpService.getMyActivities("user001", 1, 20)).thenReturn(page);
            CommonResult<PageResult<SignUpActivity>> result = controller.getMyActivities(1, 20);
            assertEquals(200, result.getCode());
            assertEquals(1, result.getData().getTotal());
            assertEquals(1, result.getData().getList().size());
        }
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("创建活动-schoolId为null时应正常创建")
    void testCreateActivity_schoolIdNull() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(null);
            ActivityOwner owner = new ActivityOwner();
            owner.setState(1);
            when(activityOwnerService.getMyOwnerInfo("user001")).thenReturn(owner);
            SignUpActivity created = new SignUpActivity();
            created.setId("act001");
            when(signUpService.createActivity(any(SignUpActivity.class))).thenReturn(created);
            ActivityCreateDTO dto = new ActivityCreateDTO();
            dto.setTitle("测试活动");
            dto.setDeadline(LocalDateTime.now().plusDays(7));
            dto.setQuota(100);
            CommonResult<SignUpActivity> result = controller.createActivity(dto);
            assertEquals(200, result.getCode());
            assertEquals("活动创建成功", result.getMessage());
        }
    }

    @Test
    @DisplayName("获取报名列表-管理员应可查看")
    void testGetParticipants_admin_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("admin001");
            ms.when(SecurityUtils::isAdmin).thenReturn(true);
            SignUpActivity activity = new SignUpActivity();
            activity.setOwnerId("user001"); // 不同用户
            when(signUpService.getActivityDetail("act001")).thenReturn(activity);
            Page<SignUpInfo> infoPage = new Page<>(1, 20);
            SignUpInfo info = new SignUpInfo();
            info.setId("si001");
            info.setPhone("13800138000");
            infoPage.setRecords(List.of(info));
            infoPage.setTotal(1);
            when(signUpService.getSignUpList("act001", 1, 20)).thenReturn(infoPage);
            when(piiEncryptionService.maskPhone("13800138000")).thenReturn("138****8000");
            CommonResult<PageResult<ActivityController.SignUpInfoVO>> result = controller.getParticipants("act001", 1, 20);
            assertEquals(200, result.getCode());
            assertNotNull(result.getData());
            assertEquals(1, result.getData().getList().size());
        }
    }
}
