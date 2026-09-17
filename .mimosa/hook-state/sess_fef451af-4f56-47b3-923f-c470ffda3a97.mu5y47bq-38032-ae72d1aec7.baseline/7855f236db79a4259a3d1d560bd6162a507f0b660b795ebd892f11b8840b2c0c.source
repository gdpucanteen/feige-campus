package com.feige.web.controller.internal;

import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.common.api.dto.UserDTO;
import com.feige.common.security.JwtUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AuthInternalController：内部认证接口 全分支
 */
class AuthInternalControllerCoverage2Test {

    @Mock private UserService userService;
    @Mock private JwtUtils jwtUtils;

    private AuthInternalController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        controller = new AuthInternalController(userService, jwtUtils);
    }

    private User user(int scores) {
        User u = new User();
        u.setUserId("u1");
        u.setNickName("nick");
        u.setHeadimgUrl("avatar");
        u.setPhone("138");
        u.setSchoolId(1);
        u.setOpenId("open");
        u.setUserType(2);
        u.setUserState(1);
        u.setScores(scores);
        return u;
    }

    @Test
    void getUserById_andBatch() {
        assertNull(controller.getUserById("missing"));
        User u = user(0);
        when(userService.getById("u1")).thenReturn(u);
        UserDTO dto = controller.getUserById("u1");
        assertEquals("u1", dto.getId());
        assertEquals("nick", dto.getNickname());
        assertEquals("avatar", dto.getAvatar());
        assertEquals("138", dto.getPhone());
        assertEquals(1, dto.getSchoolId());
        when(userService.listByIds(List.of("u1"))).thenReturn(List.of(u));
        assertEquals(1, controller.batchGetUsers(List.of("u1")).size());
    }

    @Test
    void verifyToken() {
        assertFalse(controller.verifyToken(null));
        assertFalse(controller.verifyToken(""));
        doReturn(true).when(jwtUtils).isValid("good");
        assertTrue(controller.verifyToken("good"));
        doThrow(new RuntimeException("expired")).when(jwtUtils).isValid("bad");
        assertFalse(controller.verifyToken("bad"));
    }

    @Test
    void vipLevel() {
        when(userService.getById("u1")).thenReturn(user(0));
        assertEquals(0, controller.getVipLevel("u1"));
        when(userService.getById("u1")).thenReturn(user(1000));
        assertEquals(1, controller.getVipLevel("u1"));
        when(userService.getById("u1")).thenReturn(user(5000));
        assertEquals(2, controller.getVipLevel("u1"));
        when(userService.getById("u1")).thenReturn(user(10000));
        assertEquals(3, controller.getVipLevel("u1"));
        when(userService.getById("u1")).thenReturn(null);
        assertEquals(0, controller.getVipLevel("u1"));
    }
}
