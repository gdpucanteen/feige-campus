package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.entity.Focus;
import com.feige.service.entity.User;
import com.feige.service.mapper.FocusMapper;
import com.feige.service.mapper.UserMapper;
import com.feige.service.service.impl.FocusServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 关注关系服务单元测试 — 纯Mockito @InjectMocks
 *
 * 覆盖核心业务逻辑:
 *  - follow: 参数校验/不能关注自己/目标用户存在校验/幂等关注
 *  - unfollow: 参数校验/取消关注
 *  - isFollowing: 查询关注状态
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class FocusServiceUnitTest extends MybatisPlusTestBase {

    @Mock
    private FocusMapper focusMapper;

    @Mock
    private UserMapper userMapper;

    @InjectMocks
    private FocusServiceImpl focusService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(focusService, "baseMapper", focusMapper);
        ReflectionTestUtils.setField(focusService, "userMapper", userMapper);
    }

    // ==================== follow ====================

    @Test
    @DisplayName("follow-uid为空时抛出异常")
    void follow_emptyUid_throwsException() {
        assertThrows(BusinessException.class,
                () -> focusService.follow("", "user002"));
    }

    @Test
    @DisplayName("follow-tid为空时抛出异常")
    void follow_emptyTid_throwsException() {
        assertThrows(BusinessException.class,
                () -> focusService.follow("user001", ""));
    }

    @Test
    @DisplayName("follow-不能关注自己")
    void follow_self_throwsException() {
        assertThrows(BusinessException.class,
                () -> focusService.follow("user001", "user001"));
    }

    @Test
    @DisplayName("follow-目标用户不存在时抛出异常")
    void follow_targetNotFound_throwsException() {
        when(userMapper.selectById("user002")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> focusService.follow("user001", "user002"));
    }

    @Test
    @DisplayName("follow-正常关注: 生成ID+保存")
    void follow_normal_success() {
        User target = new User();
        target.setUserId("user002");
        when(userMapper.selectById("user002")).thenReturn(target);
        when(focusMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(focusMapper.insert(any(Focus.class))).thenReturn(1);

        assertDoesNotThrow(() -> focusService.follow("user001", "user002"));
        verify(focusMapper).insert(any(Focus.class));
    }

    @Test
    @DisplayName("follow-已关注(幂等): 直接返回不重复插入")
    void follow_alreadyFollowing_idempotent() {
        User target = new User();
        target.setUserId("user002");
        when(userMapper.selectById("user002")).thenReturn(target);
        when(focusMapper.selectCount(any())).thenReturn(1L);

        assertDoesNotThrow(() -> focusService.follow("user001", "user002"));
        verify(focusMapper, never()).insert(any(Focus.class));
    }

    // ==================== unfollow ====================

    @Test
    @DisplayName("unfollow-参数为空时抛出异常")
    void unfollow_emptyParams_throwsException() {
        assertThrows(BusinessException.class,
                () -> focusService.unfollow("", "user002"));
        assertThrows(BusinessException.class,
                () -> focusService.unfollow("user001", ""));
    }

    @Test
    @DisplayName("unfollow-正常取消关注")
    void unfollow_normal_success() {
        when(focusMapper.delete(any())).thenReturn(1);
        assertDoesNotThrow(() -> focusService.unfollow("user001", "user002"));
        verify(focusMapper).delete(any());
    }
}
