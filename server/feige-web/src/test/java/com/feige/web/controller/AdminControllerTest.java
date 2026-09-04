package com.feige.web.controller;

import com.feige.common.constant.CommonConstants;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理后台API控制器测试")
class AdminControllerTest {

    @InjectMocks
    private AdminController adminController;

    @Mock
    private ContentService contentService;

    @Mock
    private UserService userService;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOps;

    @Mock
    private HyperLogLogOperations<String, String> hllOps;

    @Mock
    private ListOperations<String, String> listOps;

    @Mock
    private ObjectMapper objectMapper;

    @Test
    @DisplayName("正常场景 - 平台概览统计")
    void testDashboard_success() {
        when(userService.count()).thenReturn(100L);
        when(contentService.count()).thenReturn(500L);
        when(contentService.count(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(12L);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("ws:online_count")).thenReturn("15");
        when(redisTemplate.opsForHyperLogLog()).thenReturn(hllOps);
        when(hllOps.size(anyString())).thenReturn(50L);
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.size(anyString())).thenReturn(10L);

        CommonResult<Map<String, Object>> result = adminController.dashboard();

        assertEquals(200, result.getCode());
        assertEquals(100L, result.getData().get("userCount"));
        assertEquals(500L, result.getData().get("contentCount"));
        assertEquals(12L, result.getData().get("todayContentCount"));
    }

    @Test
    @DisplayName("边界条件 - Redis不可用时统计降级")
    void testDashboard_redisError_graceful() {
        when(userService.count()).thenReturn(10L);
        when(contentService.count()).thenReturn(50L);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("ws:online_count")).thenThrow(new RuntimeException("Redis不可用"));
        when(redisTemplate.opsForHyperLogLog()).thenThrow(new RuntimeException("Redis不可用"));
        when(redisTemplate.opsForList()).thenThrow(new RuntimeException("Redis不可用"));

        CommonResult<Map<String, Object>> result = adminController.dashboard();

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 批量审核内容(通过)")
    void testReviewContent_approve() {
        when(objectMapper.convertValue(any(), any(TypeReference.class))).thenReturn(List.of("c1", "c2"));
        when(objectMapper.convertValue(any(), eq(Integer.class))).thenReturn(0);
        when(contentService.updateById(any())).thenReturn(true);
        when(redisTemplate.delete(any(String.class))).thenReturn(true);

        Map<String, Object> payload = new HashMap<>();
        payload.put("contentIds", List.of("c1", "c2"));
        payload.put("state", 0);

        CommonResult<Void> result = adminController.reviewContent(payload);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 批量审核参数错误")
    void testReviewContent_invalidParams() {
        when(objectMapper.convertValue(any(), any(TypeReference.class))).thenReturn(List.of());
        when(objectMapper.convertValue(any(), eq(Integer.class))).thenReturn(null);

        Map<String, Object> payload = new HashMap<>();
        payload.put("contentIds", List.of());
        payload.put("state", null);

        CommonResult<Void> result = adminController.reviewContent(payload);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 用户封禁")
    void testUpdateUserState_ban() {
        when(userService.updateById(any())).thenReturn(true);
        when(redisTemplate.delete(any(String.class))).thenReturn(true);

        CommonResult<Void> result = adminController.updateUserState("user001", 2);

        assertEquals(200, result.getCode());
        verify(redisTemplate).delete(CommonConstants.REFRESH_TOKEN_KEY + "user001");
    }

    @Test
    @DisplayName("正常场景 - 用户解禁")
    void testUpdateUserState_unban() {
        when(userService.updateById(any())).thenReturn(true);
        when(redisTemplate.delete(any(String.class))).thenReturn(true);

        CommonResult<Void> result = adminController.updateUserState("user001", 0);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取待审核内容列表")
    void testPendingContent_success() {
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 20);
        when(contentService.page(any(), any())).thenReturn(page);

        CommonResult<Object> result = adminController.pendingContent(1, 20);

        assertEquals(200, result.getCode());
    }

    // ==================== 补全分支测试 ====================

    @Test
    @DisplayName("正常场景 - dashboard在线数为null")
    void testDashboard_onlineNull() {
        when(userService.count()).thenReturn(100L);
        when(contentService.count()).thenReturn(500L);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("ws:online_count")).thenReturn(null);
        when(redisTemplate.opsForHyperLogLog()).thenReturn(hllOps);
        when(hllOps.size(anyString())).thenReturn(null);
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.size(anyString())).thenReturn(null);

        CommonResult<Map<String, Object>> result = adminController.dashboard();

        assertEquals(200, result.getCode());
        assertEquals(0, (int) result.getData().get("onlineCount"));
        assertEquals(0L, (long) result.getData().get("todayActiveUsers"));
        assertEquals(0L, (long) result.getData().get("todayEventCount"));
    }

    @Test
    @DisplayName("异常场景 - dashboard总异常应返回空Map")
    void testDashboard_outerException() {
        when(userService.count()).thenThrow(new RuntimeException("DB不可用"));

        CommonResult<Map<String, Object>> result = adminController.dashboard();

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("异常场景 - 批量审核内容失败")
    void testReviewContent_exception() {
        when(objectMapper.convertValue(any(), any(TypeReference.class))).thenReturn(List.of("c1"));
        when(objectMapper.convertValue(any(), eq(Integer.class))).thenReturn(0);
        when(contentService.updateById(any())).thenThrow(new RuntimeException("DB不可用"));

        Map<String, Object> payload = new HashMap<>();
        payload.put("contentIds", List.of("c1"));
        payload.put("state", 0);

        CommonResult<Void> result = adminController.reviewContent(payload);

        assertEquals(500, result.getCode());
    }

    @Test
    @DisplayName("异常场景 - 用户封禁操作失败")
    void testUpdateUserState_exception() {
        when(userService.updateById(any())).thenThrow(new RuntimeException("DB不可用"));

        CommonResult<Void> result = adminController.updateUserState("user001", 2);

        assertEquals(500, result.getCode());
    }

    @Test
    @DisplayName("异常场景 - 获取待审核内容列表失败")
    void testPendingContent_exception() {
        when(contentService.page(any(), any())).thenThrow(new RuntimeException("DB不可用"));

        CommonResult<Object> result = adminController.pendingContent(1, 20);

        assertEquals(500, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 用户禁言")
    void testUpdateUserState_silence() {
        when(userService.updateById(any())).thenReturn(true);
        when(redisTemplate.delete(any(String.class))).thenReturn(true);

        CommonResult<Void> result = adminController.updateUserState("user001", 1);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 批量审核contentIds为null")
    void testReviewContent_contentIdsNull() {
        when(objectMapper.convertValue(any(), any(TypeReference.class))).thenReturn(null);
        when(objectMapper.convertValue(any(), eq(Integer.class))).thenReturn(0);

        Map<String, Object> payload = new HashMap<>();
        payload.put("contentIds", null);
        payload.put("state", 0);

        CommonResult<Void> result = adminController.reviewContent(payload);

        assertEquals(400, result.getCode());
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("边界条件 - dashboard在线数非数字时降级为0")
    void testDashboard_onlineNotNumber() {
        when(userService.count()).thenReturn(100L);
        when(contentService.count()).thenReturn(500L);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("ws:online_count")).thenReturn("abc"); // 非数字
        when(redisTemplate.opsForHyperLogLog()).thenReturn(hllOps);
        when(hllOps.size(anyString())).thenReturn(50L);
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.size(anyString())).thenReturn(10L);

        CommonResult<Map<String, Object>> result = adminController.dashboard();

        assertEquals(200, result.getCode());
        assertEquals(0, (int) result.getData().get("onlineCount"));
    }

    @Test
    @DisplayName("参数校验 - 批量审核state为null但contentIds非空")
    void testReviewContent_stateNull() {
        when(objectMapper.convertValue(any(), any(TypeReference.class))).thenReturn(List.of("c1"));
        when(objectMapper.convertValue(any(), eq(Integer.class))).thenReturn(null);

        Map<String, Object> payload = new HashMap<>();
        payload.put("contentIds", List.of("c1"));
        payload.put("state", null);

        CommonResult<Void> result = adminController.reviewContent(payload);

        assertEquals(400, result.getCode());
    }
}
