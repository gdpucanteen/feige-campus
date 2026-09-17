package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.operation.entity.Remind;
import com.feige.service.domain.operation.service.RemindService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("通知/提醒控制器测试")
class RemindControllerTest {

    @InjectMocks
    private RemindController remindController;

    @Mock
    private RemindService remindService;

    @Mock
    private HttpServletRequest request;

    @Test
    @DisplayName("正常场景 - 获取通知列表(默认分页)")
    void testPage_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Remind>(1, 10);
        when(remindService.pageReminds(1, 10, "user001")).thenReturn(page);

        CommonResult<?> result = remindController.page(1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 标记已读")
    void testMarkAsRead_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(remindService).markAsRead("remind001", "user001");

        CommonResult<Void> result = remindController.markAsRead("remind001", request);

        assertEquals(200, result.getCode());
        verify(remindService).markAsRead("remind001", "user001");
    }

    @Test
    @DisplayName("正常场景 - 全部标记已读")
    void testMarkAllAsRead_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(remindService).markAllAsRead("user001");

        CommonResult<Void> result = remindController.markAllAsRead(request);

        assertEquals(200, result.getCode());
        verify(remindService).markAllAsRead("user001");
    }

    @Test
    @DisplayName("正常场景 - 按类型查询通知")
    void testPageByType_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Remind>(1, 10);
        when(remindService.pageRemindsByType(1, 1, 10, "user001")).thenReturn(page);

        CommonResult<?> result = remindController.pageByType(1, 1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取未读数量")
    void testUnreadCount_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(remindService.getUnreadCount("user001")).thenReturn(5);

        CommonResult<Integer> result = remindController.unreadCount(request);

        assertEquals(200, result.getCode());
        assertEquals(5, result.getData());
    }

    @Test
    @DisplayName("正常场景 - 删除通知")
    void testDeleteRemind_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(remindService).deleteRemind("remind001", "user001");

        CommonResult<Void> result = remindController.deleteRemind("remind001", request);

        assertEquals(200, result.getCode());
        verify(remindService).deleteRemind("remind001", "user001");
    }

    @Test
    @DisplayName("正常场景 - 批量删除通知")
    void testBatchDeleteReminds_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(remindService).batchDeleteReminds(List.of("r1", "r2"), "user001");

        CommonResult<Void> result = remindController.batchDeleteReminds(List.of("r1", "r2"), request);

        assertEquals(200, result.getCode());
        verify(remindService).batchDeleteReminds(List.of("r1", "r2"), "user001");
    }

    @Test
    @DisplayName("边界条件 - 未读数量为0")
    void testUnreadCount_zero() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(remindService.getUnreadCount("user001")).thenReturn(0);

        CommonResult<Integer> result = remindController.unreadCount(request);

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData());
    }
}
