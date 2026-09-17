package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.web.security.JwtBlacklistService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * AdminUserController 单元测试
 * 覆盖: 用户列表分页查询 + 封禁/解封用户(含状态校验/CAS/JWT黑名单)
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("管理后台-用户管理控制器测试")
class AdminUserControllerTest extends AdminTestBase {

    @Mock
    private UserService userService;

    @Mock
    private JwtBlacklistService jwtBlacklistService;

    @InjectMocks
    private AdminUserController controller;

    // ==================== getUsers ====================

    @Test
    @DisplayName("用户列表-正常分页查询应返回数据")
    void testGetUsers_success() {
        Page<User> page = new Page<>(1, 10);
        page.setRecords(List.of(new User()));
        page.setTotal(1);
        when(userService.pageUsers(1, 10, null, null, 0)).thenReturn(page);

        CommonResult<PageResult<User>> result = controller.getUsers(1, 10, null, null);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("用户列表-带keyword关键字查询")
    void testGetUsers_withKeyword() {
        Page<User> page = new Page<>(1, 10);
        page.setRecords(List.of(new User()));
        page.setTotal(1);
        when(userService.pageUsers(1, 10, "张三", null, 0)).thenReturn(page);

        CommonResult<PageResult<User>> result = controller.getUsers(1, 10, "张三", null);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("用户列表-带state状态筛选查询")
    void testGetUsers_withState() {
        Page<User> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(userService.pageUsers(1, 10, null, 2, 0)).thenReturn(page);

        CommonResult<PageResult<User>> result = controller.getUsers(1, 10, null, 2);

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }

    @Test
    @DisplayName("用户列表-空结果集应返回空页")
    void testGetUsers_emptyResult() {
        Page<User> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(userService.pageUsers(anyInt(), anyInt(), any(), any(), any())).thenReturn(page);

        CommonResult<PageResult<User>> result = controller.getUsers(1, 10, null, null);

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
        assertTrue(result.getData().getList().isEmpty());
    }

    // ==================== updateUserState ====================

    @Test
    @DisplayName("封禁用户-state=2应成功并吊销JWT Token")
    void testUpdateUserState_ban_success() {
        User user = new User();
        user.setUserId("user001");
        user.setUserState(0);
        when(userService.getById("user001")).thenReturn(user);
        doReturn(true).when(userService).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));

        CommonResult<Void> result = controller.updateUserState("user001", 2);

        assertEquals(200, result.getCode());
        verify(jwtBlacklistService, times(1)).blacklistUser("user001");
    }

    @Test
    @DisplayName("解封用户-state=0应成功且不吊销Token")
    void testUpdateUserState_unban_success() {
        User user = new User();
        user.setUserId("user001");
        user.setUserState(2);
        when(userService.getById("user001")).thenReturn(user);
        doReturn(true).when(userService).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));

        CommonResult<Void> result = controller.updateUserState("user001", 0);

        assertEquals(200, result.getCode());
        verify(jwtBlacklistService, never()).blacklistUser(anyString());
    }

    @Test
    @DisplayName("更新用户状态-无效state值应抛出参数校验异常")
    void testUpdateUserState_invalidState_throwException() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.updateUserState("user001", 1));

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("无效的用户状态值"));
        verify(userService, never()).getById(anyString());
        verify(userService, never()).update(any(LambdaUpdateWrapper.class));
    }

    @Test
    @DisplayName("更新用户状态-无效state负值应抛出异常")
    void testUpdateUserState_negativeState_throwException() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.updateUserState("user001", -1));

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        verify(userService, never()).getById(anyString());
    }

    @Test
    @DisplayName("更新用户状态-用户不存在应抛出NOT_FOUND异常")
    void testUpdateUserState_userNotFound_throwException() {
        when(userService.getById("nonexistent")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.updateUserState("nonexistent", 2));

        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("用户不存在"));
        verify(userService, never()).update(any(LambdaUpdateWrapper.class));
        verify(jwtBlacklistService, never()).blacklistUser(anyString());
    }

    @Test
    @DisplayName("封禁用户-用户不存在不应调用JWT黑名单")
    void testUpdateUserState_banUserNotFound_noBlacklistCall() {
        when(userService.getById("ghost")).thenReturn(null);

        assertThrows(BusinessException.class,
                () -> controller.updateUserState("ghost", 2));

        verify(jwtBlacklistService, never()).blacklistUser(anyString());
    }

    @Test
    @DisplayName("更新用户状态-state=3无效值应抛出异常")
    void testUpdateUserState_stateThree_throwException() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.updateUserState("user001", 3));

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
    }
}
