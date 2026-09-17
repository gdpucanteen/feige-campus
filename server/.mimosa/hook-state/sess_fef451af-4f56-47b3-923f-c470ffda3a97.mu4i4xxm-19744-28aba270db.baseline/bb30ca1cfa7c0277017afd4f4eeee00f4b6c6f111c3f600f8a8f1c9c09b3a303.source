package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.user.service.SignService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("签到打卡控制器测试")
class SignControllerTest {

    @InjectMocks
    private SignController signController;

    @Mock
    private SignService signService;

    @Mock
    private HttpServletRequest request;

    @Test
    @DisplayName("正常场景 - 每日签到成功")
    void testDailySign_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(signService.dailySign("user001"))
                .thenReturn(Map.of("streak", 3, "score", 10));

        CommonResult<Map<String, Object>> result = signController.dailySign(request);

        assertEquals(200, result.getCode());
        assertEquals(3, result.getData().get("streak"));
        assertEquals(10, result.getData().get("score"));
    }

    @Test
    @DisplayName("正常场景 - 获取签到状态")
    void testStatus_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(signService.getSignStatus("user001"))
                .thenReturn(Map.of("signedToday", true, "totalDays", 30));

        CommonResult<Map<String, Object>> result = signController.status(request);

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("signedToday"));
    }

    @Test
    @DisplayName("正常场景 - 获取签到历史(默认分页)")
    void testRecords_defaultPage() {
        when(request.getAttribute("userId")).thenReturn("user001");
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<com.feige.service.domain.user.entity.Sign> page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10);
        when(signService.pageSignRecords(1, 10, "user001")).thenReturn(page);

        CommonResult<?> result = signController.records(1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取签到历史(自定义分页)")
    void testRecords_customPage() {
        when(request.getAttribute("userId")).thenReturn("user001");
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<com.feige.service.domain.user.entity.Sign> page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(2, 20);
        when(signService.pageSignRecords(2, 20, "user001")).thenReturn(page);

        CommonResult<?> result = signController.records(2, 20, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 签到服务返回空结果")
    void testDailySign_emptyResult() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(signService.dailySign("user001")).thenReturn(Map.of());

        CommonResult<Map<String, Object>> result = signController.dailySign(request);

        assertEquals(200, result.getCode());
        assertTrue(result.getData().isEmpty());
    }

    @Test
    @DisplayName("边界条件 - 签到状态返回未签到")
    void testStatus_notSigned() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(signService.getSignStatus("user001"))
                .thenReturn(Map.of("signedToday", false, "totalDays", 0));

        CommonResult<Map<String, Object>> result = signController.status(request);

        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("signedToday"));
    }

    @Test
    @DisplayName("边界条件 - 签到历史为空")
    void testRecords_emptyHistory() {
        when(request.getAttribute("userId")).thenReturn("user001");
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<com.feige.service.domain.user.entity.Sign> page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10);
        page.setTotal(0);
        when(signService.pageSignRecords(1, 10, "user001")).thenReturn(page);

        CommonResult<?> result = signController.records(1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - userId为null时签到")
    void testDailySign_userIdNull() {
        when(request.getAttribute("userId")).thenReturn(null);
        when(signService.dailySign(null)).thenReturn(Map.of("streak", 0));

        CommonResult<Map<String, Object>> result = signController.dailySign(request);

        assertEquals(200, result.getCode());
    }
}
