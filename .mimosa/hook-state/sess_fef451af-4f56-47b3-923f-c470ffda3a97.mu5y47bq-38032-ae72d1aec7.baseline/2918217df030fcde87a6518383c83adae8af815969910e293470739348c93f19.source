package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.social.entity.ActivityOwner;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.social.entity.SignUpInfo;
import com.feige.service.domain.social.service.ActivityOwnerService;
import com.feige.service.domain.social.service.SignUpService;
import com.feige.service.domain.user.service.PiiEncryptionService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ActivityController：主办方/活动/报名/签到/参与者脱敏 + currentSchoolId/ensureActivitySchool 全分支
 */
class ActivityControllerCoverage2Test {

    @Mock private SignUpService signUpService;
    @Mock private ActivityOwnerService activityOwnerService;
    @Mock private PiiEncryptionService piiEncryptionService;
    @Mock private HttpServletRequest request;

    private ActivityController controller;
    private SignUpActivity activity;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        controller = new ActivityController(signUpService, activityOwnerService, piiEncryptionService);
        when(request.getAttribute("userId")).thenReturn("u1");
        when(request.getAttribute("schoolId")).thenReturn(1);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        activity = new SignUpActivity();
        activity.setId("a1");
        activity.setOwnerId("u1");
        activity.setSchoolId(1);
        activity.setState(0);
        when(signUpService.getActivityDetail("a1")).thenReturn(activity);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    private ActivityController.OwnerApplyRequest ownerReq() {
        ActivityController.OwnerApplyRequest r = new ActivityController.OwnerApplyRequest();
        r.setOwnerName("n");
        r.setOwnerType(1);
        r.setContactInfo("c");
        return r;
    }

    @Test
    void applyOwner_withAndWithoutSchool() {
        ActivityOwner owner = new ActivityOwner();
        when(activityOwnerService.applyOwner("u1", "n", 1, "c", 1)).thenReturn(owner);
        assertSame(owner, controller.applyOwner(ownerReq()).getData());
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(activityOwnerService.applyOwner("u1", "n", 1, "c", null)).thenReturn(owner);
        controller.applyOwner(ownerReq());
        verify(activityOwnerService).applyOwner("u1", "n", 1, "c", null);
    }

    @Test
    void getMyOwnerInfo_and_getOwnerList() {
        ActivityOwner owner = new ActivityOwner();
        when(activityOwnerService.getMyOwnerInfo("u1")).thenReturn(owner);
        assertSame(owner, controller.getMyOwnerInfo().getData());

        Page<ActivityOwner> p = new Page<>(1, 20, 1);
        p.setRecords(List.of(owner));
        when(activityOwnerService.pageOwners(1, 20, 1, 2)).thenReturn(p);
        // DIM-A2: PageResult 单契约，list 解包
        assertEquals(1, controller.getOwnerList(null, 2, 1, 20).getData().getList().size());
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(activityOwnerService.pageOwners(1, 20, 5, null)).thenReturn(p);
        controller.getOwnerList(5, null, 1, 20);
    }

    @Test
    void createActivity_branches() {
        com.feige.web.dto.ActivityCreateDTO dto = new com.feige.web.dto.ActivityCreateDTO();
        dto.setTitle("t");
        dto.setContent("c");
        dto.setImage("i");
        dto.setKind(1);
        dto.setAlumniOnly(0);
        dto.setLink("l");
        dto.setDeposit(java.math.BigDecimal.ZERO);
        dto.setQuota(10);

        // 未认证主办方
        when(activityOwnerService.getMyOwnerInfo("u1")).thenReturn(null);
        assertEquals(ErrorCode.FORBIDDEN.getCode(), controller.createActivity(dto).getCode());
        ActivityOwner owner = new ActivityOwner();
        owner.setState(0);
        when(activityOwnerService.getMyOwnerInfo("u1")).thenReturn(owner);
        assertEquals(ErrorCode.FORBIDDEN.getCode(), controller.createActivity(dto).getCode());

        owner.setState(1);
        // deadline 为 null
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), controller.createActivity(dto).getCode());
        // deadline 在过去
        dto.setDeadline(LocalDateTime.now().minusHours(1));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), controller.createActivity(dto).getCode());
        // deadline 超 180 天
        dto.setDeadline(LocalDateTime.now().plusDays(200));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), controller.createActivity(dto).getCode());
        // 成功
        dto.setDeadline(LocalDateTime.now().plusDays(10));
        SignUpActivity created = new SignUpActivity();
        when(signUpService.createActivity(any())).thenReturn(created);
        assertSame(created, controller.createActivity(dto).getData());
        // schoolId null 分支
        when(request.getAttribute("schoolId")).thenReturn(null);
        controller.createActivity(dto);
    }

    @Test
    void getActivityList_andAdmin() {
        Page<SignUpActivity> p = new Page<>(1, 10, 1);
        p.setRecords(List.of(activity));
        when(request.getAttribute("schoolId")).thenReturn(3);
        when(signUpService.getActivityList("o", 1, 2, 3, 1, 1, 10)).thenReturn(p);
        assertEquals(1, controller.getActivityList("o", 1, 2, 0, 1, 1, 10).getData().getList().size());
        when(request.getAttribute("schoolId")).thenReturn(null);
        // state<0 → 转换为 0
        when(signUpService.getActivityList("o", 1, 0, 9, 1, 1, 10)).thenReturn(p);
        controller.getActivityList("o", 1, -1, 9, 1, 1, 10);

        when(request.getAttribute("schoolId")).thenReturn(4);
        when(signUpService.getActivityList("o", -1, -1, 4, -1, 1, 20)).thenReturn(p);
        controller.getAdminActivityList("o", -1, -1, -1, 1, 20);
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(signUpService.getActivityList("o", -1, -1, -1, -1, 1, 20)).thenReturn(p);
        controller.getAdminActivityList("o", -1, -1, -1, 1, 20);
    }

    @Test
    void getActivityDetail_branches() {
        assertSame(activity, controller.getActivityDetail("a1").getData());
        when(signUpService.getActivityDetail("a1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.getActivityDetail("a1"));
        when(signUpService.getActivityDetail("a1")).thenReturn(activity);
        // 跨校
        when(request.getAttribute("schoolId")).thenReturn(5);
        assertThrows(BusinessException.class, () -> controller.getActivityDetail("a1"));
        // schoolId null 放行
        when(request.getAttribute("schoolId")).thenReturn(null);
        controller.getActivityDetail("a1");
        // state==2 已取消
        activity.setState(2);
        assertThrows(BusinessException.class, () -> controller.getActivityDetail("a1"));
    }

    @Test
    void signUp_cancel_checkIn_hasSignedUp() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        ActivityController.SignUpRequest req = new ActivityController.SignUpRequest();
        req.setName("n");
        req.setPhone("138");
        req.setRemark("r");
        SignUpInfo info = new SignUpInfo();
        when(signUpService.signUp("a1", "u1", "n", "138", "r")).thenReturn(info);
        assertSame(info, controller.signUp("a1", req).getData());
        // ensureActivitySchool 跨校拒绝
        when(request.getAttribute("schoolId")).thenReturn(5);
        assertThrows(BusinessException.class, () -> controller.signUp("a1", req));
        // activity null 放行
        when(signUpService.getActivityDetail("a1")).thenReturn(null);
        when(request.getAttribute("schoolId")).thenReturn(1);
        controller.signUp("a1", req);

        controller.cancelSignUp("a1");
        verify(signUpService).cancelSignUp("a1", "u1");
        controller.checkIn("a1", null);
        verify(signUpService).checkIn("a1", "u1", null);
        when(signUpService.hasSignedUp("a1", "u1")).thenReturn(true);
        assertTrue(controller.hasSignedUp("a1").getData());
    }

    @Test
    void getParticipants_ownerAndAdmin() {
        SignUpInfo info = new SignUpInfo();
        info.setId("i1");
        info.setActivityId("a1");
        info.setUserId("u9");
        info.setName("n");
        info.setPhone("13800138000");
        info.setRemark("r");
        info.setState(1);
        Page<SignUpInfo> p = new Page<>(1, 20, 1);
        p.setRecords(List.of(info));
        when(signUpService.getSignUpList("a1", 1, 20)).thenReturn(p);
        when(piiEncryptionService.maskPhone("13800138000")).thenReturn("138****8000");
        // 主办方本人 — DIM-A2: PageResult 单契约，list 解包
        com.feige.common.result.PageResult<com.feige.web.controller.ActivityController.SignUpInfoVO> vo =
                controller.getParticipants("a1", 1, 20).getData();
        assertEquals("138****8000", vo.getList().get(0).getMaskedPhone());
        // 非主办方且非管理员 → 拒绝
        when(request.getAttribute("userId")).thenReturn("other");
        assertEquals(ErrorCode.FORBIDDEN.getCode(), controller.getParticipants("a1", 1, 20).getCode());
        // 管理员通过
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("other", null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        assertEquals(1, controller.getParticipants("a1", 1, 20).getData().getList().size());
    }

    @Test
    void getMyActivities() {
        Page<SignUpActivity> p = new Page<>(1, 20, 1);
        p.setRecords(List.of(activity));
        when(signUpService.getMyActivities("u1", 1, 20)).thenReturn(p);
        assertEquals(1, controller.getMyActivities(1, 20).getData().getList().size());
    }
}
