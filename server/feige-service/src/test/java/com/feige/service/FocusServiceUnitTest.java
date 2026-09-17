package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.user.entity.Focus;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.FocusMapper;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.impl.FocusServiceImpl;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.SetOperations;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import org.springframework.dao.DuplicateKeyException;

/**
 * 关注关系服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - follow: 参数校验/不能关注自己/目标用户存在校验/幂等关注/并发DuplicateKey
 *  - unfollow: 参数校验/取消关注
 *  - isFollowing: 查询关注状态
 *  - getFollowingList: 关注列表+敏感信息脱敏
 *  - getFollowerList: 粉丝列表+敏感信息脱敏
 *  - getFollowingCount / getFollowerCount
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class FocusServiceUnitTest extends MybatisPlusTestBase {

    @Mock private FocusMapper focusMapper;
    @Mock private UserMapper userMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private SetOperations<String, String> setOperations;
    @Mock private com.feige.service.mq.MessageProducer messageProducer;

    private FocusServiceImpl focusService;

    @BeforeEach
    void setUp() {
        focusService = spy(new FocusServiceImpl(userMapper, redisTemplate, messageProducer));
        ReflectionTestUtils.setField(focusService, "baseMapper", focusMapper);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        lenient().when(focusMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
    }

    // ==================== follow ====================

    @Nested
    @DisplayName("follow 关注用户")
    class FollowTests {

        @Test
        @DisplayName("uid为空时抛出异常")
        void emptyUid_throwsException() {
            assertThrows(BusinessException.class,
                    () -> focusService.follow("", "user002"));
        }

        @Test
        @DisplayName("tid为空时抛出异常")
        void emptyTid_throwsException() {
            assertThrows(BusinessException.class,
                    () -> focusService.follow("user001", ""));
        }

        @Test
        @DisplayName("不能关注自己")
        void selfFollow_throwsException() {
            assertThrows(BusinessException.class,
                    () -> focusService.follow("user001", "user001"));
        }

        @Test
        @DisplayName("目标用户不存在时抛出USER_NOT_FOUND")
        void targetNotFound_throwsException() {
            when(userMapper.selectById("user002")).thenReturn(null);
            assertThrows(BusinessException.class,
                    () -> focusService.follow("user001", "user002"));
        }

        @Test
        @DisplayName("正常关注: 生成ID+保存")
        void normalFollow_success() {
            User target = new User();
            target.setUserId("user002");
            when(userMapper.selectById("user002")).thenReturn(target);
            doReturn(false).when(focusService).isFollowing("user001", "user002");
            when(focusMapper.insert(any(Focus.class))).thenReturn(1);

            focusService.follow("user001", "user002");

            verify(focusMapper).insert(any(Focus.class));
        }

        @Test
        @DisplayName("已关注(幂等): 直接返回不重复插入")
        void alreadyFollowing_idempotent() {
            User target = new User();
            target.setUserId("user002");
            when(userMapper.selectById("user002")).thenReturn(target);
            doReturn(true).when(focusService).isFollowing("user001", "user002");

            focusService.follow("user001", "user002");

            verify(focusMapper, never()).insert(any(Focus.class));
        }
    }

    // ==================== unfollow ====================

    @Nested
    @DisplayName("unfollow 取消关注")
    class UnfollowTests {

        @Test
        @DisplayName("uid为空时抛出异常")
        void emptyUid_throwsException() {
            assertThrows(BusinessException.class,
                    () -> focusService.unfollow("", "user002"));
        }

        @Test
        @DisplayName("tid为空时抛出异常")
        void emptyTid_throwsException() {
            assertThrows(BusinessException.class,
                    () -> focusService.unfollow("user001", ""));
        }

        @Test
        @DisplayName("正常取消关注")
        void normalUnfollow_success() {
            doReturn(true).when(focusService).remove(any(Wrapper.class));

            focusService.unfollow("user001", "user002");

            verify(focusService).remove(any(Wrapper.class));
        }
    }

    // ==================== isFollowing ====================

    @Test
    @DisplayName("isFollowing: count>0时返回true")
    void isFollowing_true() {
        doReturn(1L).when(focusService).count(any(Wrapper.class));

        assertTrue(focusService.isFollowing("user001", "user002"));
    }

    @Test
    @DisplayName("isFollowing: count=0时返回false")
    void isFollowing_false() {
        doReturn(0L).when(focusService).count(any(Wrapper.class));

        assertFalse(focusService.isFollowing("user001", "user002"));
    }

    // ==================== getFollowingList ====================

    @Nested
    @DisplayName("getFollowingList 关注列表")
    class GetFollowingListTests {

        @Test
        @DisplayName("有关注记录: 查询用户信息+敏感信息脱敏+保持顺序")
        void withFollowing_success() {
            Focus f1 = new Focus();
            f1.setTid("user002");
            Focus f2 = new Focus();
            f2.setTid("user003");

            Page<Focus> focusPage = new Page<>(1, 10, 2);
            focusPage.setRecords(List.of(f1, f2));

            doReturn(focusPage).when(focusService).page(any(), any(Wrapper.class));

            User u2 = new User();
            u2.setUserId("user002");
            u2.setNickName("用户2");
            u2.setPassword("secret");
            u2.setPhone("13800138000");
            User u3 = new User();
            u3.setUserId("user003");
            u3.setNickName("用户3");
            u3.setPassword("secret");
            u3.setIdCardUrl("https://example.com/id.jpg");

            when(userMapper.selectByIds(List.of("user002", "user003"))).thenReturn(List.of(u2, u3));

            Page<User> result = focusService.getFollowingList("user001", 1, 10);

            assertNotNull(result);
            assertEquals(2, result.getRecords().size());
            // 保持关注记录的顺序
            assertEquals("user002", result.getRecords().get(0).getUserId());
            assertEquals("user003", result.getRecords().get(1).getUserId());
            // 敏感信息被清除
            assertNull(result.getRecords().get(0).getPassword());
            assertNull(result.getRecords().get(0).getPhone());
            assertNull(result.getRecords().get(1).getPassword());
            assertNull(result.getRecords().get(1).getIdCardUrl());
        }

        @Test
        @DisplayName("无关注记录: 返回空列表")
        void noFollowing_emptyList() {
            Page<Focus> emptyPage = new Page<>(1, 10, 0);
            emptyPage.setRecords(java.util.Collections.emptyList());

            doReturn(emptyPage).when(focusService).page(any(), any(Wrapper.class));

            Page<User> result = focusService.getFollowingList("user001", 1, 10);

            assertNotNull(result);
            assertTrue(result.getRecords().isEmpty());
        }
    }

    // ==================== getFollowerList ====================

    @Nested
    @DisplayName("getFollowerList 粉丝列表")
    class GetFollowerListTests {

        @Test
        @DisplayName("有粉丝记录: 查询用户信息+敏感信息脱敏")
        void withFollowers_success() {
            Focus f1 = new Focus();
            f1.setUid("user002");

            Page<Focus> focusPage = new Page<>(1, 10, 1);
            focusPage.setRecords(List.of(f1));

            doReturn(focusPage).when(focusService).page(any(), any(Wrapper.class));

            User u2 = new User();
            u2.setUserId("user002");
            u2.setNickName("粉丝1");
            u2.setPassword("secret");
            u2.setPhone("13900139000");

            when(userMapper.selectByIds(List.of("user002"))).thenReturn(List.of(u2));

            Page<User> result = focusService.getFollowerList("user001", 1, 10);

            assertNotNull(result);
            assertEquals(1, result.getRecords().size());
            assertEquals("user002", result.getRecords().get(0).getUserId());
            assertNull(result.getRecords().get(0).getPassword());
            assertNull(result.getRecords().get(0).getPhone());
        }

        @Test
        @DisplayName("无粉丝记录: 返回空列表")
        void noFollowers_emptyList() {
            Page<Focus> emptyPage = new Page<>(1, 10, 0);
            emptyPage.setRecords(java.util.Collections.emptyList());

            doReturn(emptyPage).when(focusService).page(any(), any(Wrapper.class));

            Page<User> result = focusService.getFollowerList("user001", 1, 10);

            assertTrue(result.getRecords().isEmpty());
        }
    }

    // ==================== getFollowingCount / getFollowerCount ====================

    @Test
    @DisplayName("getFollowingCount: 返回关注数")
    void getFollowingCount_success() {
        doReturn(5L).when(focusService).count(any(Wrapper.class));

        assertEquals(5L, focusService.getFollowingCount("user001"));
    }

    @Test
    @DisplayName("getFollowerCount: 返回粉丝数")
    void getFollowerCount_success() {
        doReturn(10L).when(focusService).count(any(Wrapper.class));

        assertEquals(10L, focusService.getFollowerCount("user001"));
    }

    @Test
    void cachedCounts_neverExposeNegativeValues() {
        when(redisTemplate.opsForValue().get("feige:follow:count:user001")).thenReturn("-1");

        assertEquals(0L, focusService.getFollowingCount("user001"));

        when(redisTemplate.opsForValue().get("feige:fans:count:user001")).thenReturn("-2");
        assertEquals(0L, focusService.getFollowerCount("user001"));
    }

    @Test
    void redisHitAndMutualFollowIntersectionAvoidDatabaseFallback() {
        when(redisTemplate.hasKey("feige:follow:user001")).thenReturn(true);
        when(setOperations.isMember("feige:follow:user001", "user002")).thenReturn(true);
        assertTrue(focusService.isFollowing("user001", "user002"));

        when(setOperations.intersect("feige:follow:user001", "feige:fans:user001"))
                .thenReturn(java.util.Set.of("mutual-1", "mutual-2"));
        assertEquals(java.util.Set.of("mutual-1", "mutual-2"), focusService.getMutualFollowIds("user001"));
        verify(focusService, never()).count(any());
    }

    @Test
    void followUpdatesRedisAndToleratesNotificationFailure() {
        User target = new User().setUserId("user002");
        when(userMapper.selectById("user002")).thenReturn(target);
        doReturn(false).when(focusService).isFollowing("user001", "user002");
        when(focusMapper.insert(any(Focus.class))).thenReturn(1);
        doThrow(new IllegalStateException("mq down")).when(messageProducer).sendNotification(any());
        // BUG-10修复: 计数缓存存在时 increment，不存在时以 DB count 初始化(set)。
        // 桩化"缓存已存在"以保持 increment 语义
        when(redisTemplate.hasKey("feige:follow:count:user001")).thenReturn(true);
        when(redisTemplate.hasKey("feige:fans:count:user002")).thenReturn(true);

        focusService.follow("user001", "user002");

        verify(setOperations).add("feige:follow:user001", "user002");
        verify(setOperations).add("feige:fans:user002", "user001");
        verify(valueOperations).increment("feige:follow:count:user001");
        verify(redisTemplate).expire(eq("feige:follow:user001"), any(java.time.Duration.class));
    }

    @Test
    void duplicateFollowInvalidatesCountCachesAndUnfollowClampsNegativeCounts() {
        when(userMapper.selectById("user002")).thenReturn(new User().setUserId("user002"));
        doReturn(false).when(focusService).isFollowing("user001", "user002");
        doThrow(new DuplicateKeyException("duplicate")).when(focusMapper).insert(any(Focus.class));

        focusService.follow("user001", "user002");
        verify(redisTemplate).delete("feige:follow:count:user001");
        verify(redisTemplate).delete("feige:fans:count:user002");

        doReturn(true).when(focusService).remove(any());
        when(redisTemplate.hasKey("feige:follow:count:user001")).thenReturn(true);
        when(redisTemplate.hasKey("feige:fans:count:user002")).thenReturn(true);
        when(redisTemplate.opsForValue().decrement(anyString())).thenReturn(-1L);
        focusService.unfollow("user001", "user002");
        verify(valueOperations, atLeastOnce()).set(anyString(), eq("0"), any(java.time.Duration.class));
    }

    @Test
    void cacheFailuresFallBackToDatabaseAndMutualFailureReturnsEmptySet() {
        when(redisTemplate.hasKey(anyString())).thenThrow(new IllegalStateException("redis down"));
        doReturn(1L).when(focusService).count(any());
        assertTrue(focusService.isFollowing("user001", "user002"));

        when(setOperations.intersect(anyString(), anyString()))
                .thenThrow(new IllegalStateException("redis down"));
        assertTrue(focusService.getMutualFollowIds("user001").isEmpty());
    }
}
