package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.social.entity.ScoreRecord;
import com.feige.service.domain.social.service.ScoreRecordService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("积分控制器测试")
class ScoreRecordControllerTest {

    @InjectMocks
    private ScoreRecordController scoreRecordController;

    @Mock
    private ScoreRecordService scoreRecordService;

    @Mock
    private HttpServletRequest request;

    @Test
    @DisplayName("正常场景 - 获取积分记录(默认分页)")
    void testRecords_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<ScoreRecord>(1, 10);
        when(scoreRecordService.pageScoreRecords(1, 10, "user001")).thenReturn(page);

        CommonResult<?> result = scoreRecordController.records(1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取积分记录(自定义分页)")
    void testRecords_customPage() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<ScoreRecord>(2, 50);
        when(scoreRecordService.pageScoreRecords(2, 50, "user001")).thenReturn(page);

        CommonResult<?> result = scoreRecordController.records(2, 50, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 查询余额")
    void testBalance_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(scoreRecordService.getUserScore("user001")).thenReturn(1000);

        CommonResult<Integer> result = scoreRecordController.balance(request);

        assertEquals(200, result.getCode());
        assertEquals(1000, result.getData());
    }

    @Test
    @DisplayName("边界条件 - 积分为0")
    void testBalance_zero() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(scoreRecordService.getUserScore("user001")).thenReturn(0);

        CommonResult<Integer> result = scoreRecordController.balance(request);

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData());
    }

    @Test
    @DisplayName("边界条件 - 积分记录为空")
    void testRecords_empty() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<ScoreRecord>(1, 10);
        page.setTotal(0);
        when(scoreRecordService.pageScoreRecords(1, 10, "user001")).thenReturn(page);

        CommonResult<?> result = scoreRecordController.records(1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - userId为null")
    void testBalance_userIdNull() {
        when(request.getAttribute("userId")).thenReturn(null);
        when(scoreRecordService.getUserScore(null)).thenReturn(0);

        CommonResult<Integer> result = scoreRecordController.balance(request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 第一页请求")
    void testRecords_firstPage() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<ScoreRecord>(1, 10);
        when(scoreRecordService.pageScoreRecords(1, 10, "user001")).thenReturn(page);

        CommonResult<?> result = scoreRecordController.records(1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 大分页请求")
    void testRecords_largePage() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<ScoreRecord>(1, 100);
        when(scoreRecordService.pageScoreRecords(1, 100, "user001")).thenReturn(page);

        CommonResult<?> result = scoreRecordController.records(1, 100, request);

        assertEquals(200, result.getCode());
    }
}
