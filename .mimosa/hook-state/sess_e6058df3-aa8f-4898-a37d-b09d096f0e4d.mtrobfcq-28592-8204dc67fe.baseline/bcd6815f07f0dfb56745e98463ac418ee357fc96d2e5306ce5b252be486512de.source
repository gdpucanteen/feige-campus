package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.social.service.SocialFeatureService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("社交功能控制器测试")
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
class SocialFeatureControllerTest {

    @Mock private SocialFeatureService socialFeatureService;
    @InjectMocks private SocialFeatureController controller;

    @Test
    @DisplayName("七日情侣报名-正常应成功")
    void testSevenDaySignup_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(socialFeatureService.sevenDaySignup("user001", 1, "batch001", "男", "本科"))
                .thenReturn(Map.of("success", true));
        CommonResult<Map<String, Object>> result = controller.sevenDaySignup("batch001", "男", "本科", request);
        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("success"));
    }

    @Test
    @DisplayName("七日情侣报名-schoolId为null应传null")
    void testSevenDaySignup_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(socialFeatureService.sevenDaySignup("user001", null, "batch001", "女", "硕士"))
                .thenReturn(Map.of("success", true));
        CommonResult<Map<String, Object>> result = controller.sevenDaySignup("batch001", "女", "硕士", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("七日情侣获取报名信息-正常应返回数据")
    void testSevenDayGetUserInfo_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(socialFeatureService.sevenDayGetUserInfo("user001", 1, "batch001"))
                .thenReturn(Map.of("state", "matched"));
        CommonResult<Map<String, Object>> result = controller.sevenDayGetUserInfo("batch001", request);
        assertEquals(200, result.getCode());
        assertEquals("matched", result.getData().get("state"));
    }

    @Test
    @DisplayName("七日情侣心动某人-正常应成功")
    void testSevenDayLikePerson_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(socialFeatureService.sevenDayLikePerson("user001", 1, "batch001", "user002", 1))
                .thenReturn(Map.of("liked", true));
        CommonResult<Map<String, Object>> result = controller.sevenDayLikePerson("batch001", "user002", 1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("七日情侣判断心动匹配-正常应返回结果")
    void testSevenDayJudgeLikeState_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(socialFeatureService.sevenDayJudgeLikeState("user001", 1, "batch001", "user002"))
                .thenReturn(Map.of("matched", true));
        CommonResult<Map<String, Object>> result = controller.sevenDayJudgeLikeState("batch001", "user002", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("七日情侣退出心动广场-正常应成功")
    void testSevenDayQuitSquare_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        doNothing().when(socialFeatureService).sevenDayQuitSquare("user001", 1, "batch001");
        CommonResult<Void> result = controller.sevenDayQuitSquare("batch001", request);
        assertEquals(200, result.getCode());
        assertEquals("已退出心动广场", result.getMessage());
    }

    @Test
    @DisplayName("七日情侣我心动的用户列表-正常应返回列表")
    void testSevenDayGetMyLikes_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(socialFeatureService.sevenDayGetMyLikes("user001", 1, "batch001"))
                .thenReturn(java.util.List.of(Map.of("userId", "user002")));
        CommonResult<?> result = controller.sevenDayGetMyLikes("batch001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("七日情侣心动我的用户列表-正常应返回列表")
    void testSevenDayGetWhoLikesMe_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(socialFeatureService.sevenDayGetWhoLikesMe("user001", 1, "batch001"))
                .thenReturn(java.util.List.of(Map.of("userId", "user003")));
        CommonResult<?> result = controller.sevenDayGetWhoLikesMe("batch001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("邀请码抽奖获取信息-正常应返回数据")
    void testInviteLotteryGetInfo_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(socialFeatureService.inviteLotteryGetInfo("user001", 1))
                .thenReturn(Map.of("inviteCode", "ABC123"));
        CommonResult<Map<String, Object>> result = controller.inviteLotteryGetInfo(request);
        assertEquals(200, result.getCode());
        assertEquals("ABC123", result.getData().get("inviteCode"));
    }

    @Test
    @DisplayName("邀请码输入-正常应成功")
    void testInviteLotteryEnterCode_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(socialFeatureService.inviteLotteryEnterCode("user001", 1, "ABC123"))
                .thenReturn(Map.of("success", true));
        CommonResult<Map<String, Object>> result = controller.inviteLotteryEnterCode("ABC123", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("邀请码抽奖开奖-正常应返回结果")
    void testInviteCodeDraw_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(socialFeatureService.inviteLotteryDraw("user001", 1))
                .thenReturn(Map.of("winner", "user001"));
        CommonResult<Map<String, Object>> result = controller.inviteCodeDraw(request);
        assertEquals(200, result.getCode());
    }

    // ========== 补充schoolId为null的分支测试 ==========

    @Test
    @DisplayName("七日情侣获取报名信息-schoolId为null应传null")
    void testSevenDayGetUserInfo_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(socialFeatureService.sevenDayGetUserInfo("user001", null, "batch001"))
                .thenReturn(Map.of("state", "none"));
        CommonResult<Map<String, Object>> result = controller.sevenDayGetUserInfo("batch001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("七日情侣心动某人-schoolId为null应传null")
    void testSevenDayLikePerson_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(socialFeatureService.sevenDayLikePerson("user001", null, "batch001", "user002", 1))
                .thenReturn(Map.of("liked", true));
        CommonResult<Map<String, Object>> result = controller.sevenDayLikePerson("batch001", "user002", 1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("七日情侣判断心动匹配-schoolId为null应传null")
    void testSevenDayJudgeLikeState_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(socialFeatureService.sevenDayJudgeLikeState("user001", null, "batch001", "user002"))
                .thenReturn(Map.of("matched", false));
        CommonResult<Map<String, Object>> result = controller.sevenDayJudgeLikeState("batch001", "user002", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("七日情侣退出心动广场-schoolId为null应传null")
    void testSevenDayQuitSquare_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        doNothing().when(socialFeatureService).sevenDayQuitSquare("user001", null, "batch001");
        CommonResult<Void> result = controller.sevenDayQuitSquare("batch001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("七日情侣我心动的用户列表-schoolId为null应传null")
    void testSevenDayGetMyLikes_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(socialFeatureService.sevenDayGetMyLikes("user001", null, "batch001"))
                .thenReturn(java.util.List.of());
        CommonResult<?> result = controller.sevenDayGetMyLikes("batch001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("七日情侣心动我的用户列表-schoolId为null应传null")
    void testSevenDayGetWhoLikesMe_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(socialFeatureService.sevenDayGetWhoLikesMe("user001", null, "batch001"))
                .thenReturn(java.util.List.of());
        CommonResult<?> result = controller.sevenDayGetWhoLikesMe("batch001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("邀请码抽奖获取信息-schoolId为null应传null")
    void testInviteLotteryGetInfo_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(socialFeatureService.inviteLotteryGetInfo("user001", null))
                .thenReturn(Map.of("inviteCode", "ABC123"));
        CommonResult<Map<String, Object>> result = controller.inviteLotteryGetInfo(request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("邀请码输入-schoolId为null应传null")
    void testInviteLotteryEnterCode_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(socialFeatureService.inviteLotteryEnterCode("user001", null, "ABC123"))
                .thenReturn(Map.of("success", true));
        CommonResult<Map<String, Object>> result = controller.inviteLotteryEnterCode("ABC123", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("邀请码抽奖开奖-schoolId为null应传null")
    void testInviteCodeDraw_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(socialFeatureService.inviteLotteryDraw("user001", null))
                .thenReturn(Map.of("winner", "user001"));
        CommonResult<Map<String, Object>> result = controller.inviteCodeDraw(request);
        assertEquals(200, result.getCode());
    }
}
