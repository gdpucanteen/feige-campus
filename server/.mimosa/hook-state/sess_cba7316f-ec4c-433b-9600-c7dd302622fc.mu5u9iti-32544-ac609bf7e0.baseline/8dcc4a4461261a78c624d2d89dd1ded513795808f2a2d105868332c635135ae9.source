package com.feige.web.controller.internal;

import com.feige.common.api.dto.UserDTO;
import com.feige.common.security.JwtUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Auth内部API控制器测试")
class AuthInternalControllerTest {

    @InjectMocks
    private AuthInternalController authInternalController;

    @Mock
    private UserService userService;

    @Mock
    private JwtUtils jwtUtils;

    @Test
    @DisplayName("正常场景 - 根据userId获取用户")
    void testGetUserById_success() {
        User user = new User();
        user.setUserId("user001");
        user.setNickName("张三");
        user.setHeadimgUrl("http://avatar.jpg");
        user.setPhone("13800138000");
        user.setSchoolId(1);
        user.setOpenId("openid001");
        user.setUserType(0);
        user.setUserState(0);
        when(userService.getById("user001")).thenReturn(user);

        UserDTO dto = authInternalController.getUserById("user001");

        assertNotNull(dto);
        assertEquals("user001", dto.getId());
        assertEquals("张三", dto.getNickname());
        assertEquals("http://avatar.jpg", dto.getAvatar());
        assertEquals("13800138000", dto.getPhone());
        assertEquals(1, dto.getSchoolId());
        assertEquals("openid001", dto.getOpenId());
        assertEquals(0, dto.getStatus());
    }

    @Test
    @DisplayName("边界条件 - 用户不存在返回null")
    void testGetUserById_notFound_returnsNull() {
        when(userService.getById("user999")).thenReturn(null);

        UserDTO dto = authInternalController.getUserById("user999");

        assertNull(dto);
    }

    @Test
    @DisplayName("正常场景 - 批量获取用户")
    void testBatchGetUsers_success() {
        User u1 = new User();
        u1.setUserId("u1");
        u1.setNickName("张三");
        User u2 = new User();
        u2.setUserId("u2");
        u2.setNickName("李四");
        when(userService.listByIds(List.of("u1", "u2"))).thenReturn(List.of(u1, u2));

        List<UserDTO> dtos = authInternalController.batchGetUsers(List.of("u1", "u2"));

        assertEquals(2, dtos.size());
    }

    @Test
    @DisplayName("正常场景 - 批量获取用户(部分不存在)")
    void testBatchGetUsers_partialNotFound() {
        User u1 = new User();
        u1.setUserId("u1");
        u1.setNickName("张三");
        when(userService.listByIds(List.of("u1", "u999"))).thenReturn(List.of(u1));

        List<UserDTO> dtos = authInternalController.batchGetUsers(List.of("u1", "u999"));

        assertEquals(1, dtos.size());
    }

    @Test
    @DisplayName("正常场景 - 验证Token(非空)")
    void testVerifyToken_notEmpty() {
        when(jwtUtils.isValid("validToken")).thenReturn(true);
        Boolean result = authInternalController.verifyToken("validToken");

        assertTrue(result);
    }

    @Test
    @DisplayName("边界条件 - 验证Token(空)")
    void testVerifyToken_empty() {
        Boolean result = authInternalController.verifyToken("");

        assertFalse(result);
    }

    @Test
    @DisplayName("边界条件 - 验证Token(null)")
    void testVerifyToken_null() {
        Boolean result = authInternalController.verifyToken(null);

        assertFalse(result);
    }

    @Test
    @DisplayName("正常场景 - 获取VIP等级(等级3)")
    void testGetVipLevel_level3() {
        User user = new User();
        user.setScores(10000);
        when(userService.getById("user001")).thenReturn(user);

        Integer level = authInternalController.getVipLevel("user001");

        assertEquals(3, level);
    }

    @Test
    @DisplayName("正常场景 - 获取VIP等级(等级2)")
    void testGetVipLevel_level2() {
        User user = new User();
        user.setScores(5000);
        when(userService.getById("user001")).thenReturn(user);

        Integer level = authInternalController.getVipLevel("user001");

        assertEquals(2, level);
    }

    @Test
    @DisplayName("正常场景 - 获取VIP等级(等级1)")
    void testGetVipLevel_level1() {
        User user = new User();
        user.setScores(1000);
        when(userService.getById("user001")).thenReturn(user);

        Integer level = authInternalController.getVipLevel("user001");

        assertEquals(1, level);
    }

    @Test
    @DisplayName("边界条件 - 获取VIP等级(等级0)")
    void testGetVipLevel_level0() {
        User user = new User();
        user.setScores(500);
        when(userService.getById("user001")).thenReturn(user);

        Integer level = authInternalController.getVipLevel("user001");

        assertEquals(0, level);
    }

    @Test
    @DisplayName("边界条件 - 获取VIP等级(用户不存在)")
    void testGetVipLevel_userNotFound() {
        when(userService.getById("user999")).thenReturn(null);

        Integer level = authInternalController.getVipLevel("user999");

        assertEquals(0, level);
    }
}
