package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.user.entity.Focus;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.FocusMapper;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.impl.FocusServiceImpl;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * FocusServiceImpl：follow/unfollow/isFollowing/列表/计数/互关 全分支
 */
class FocusServiceCoverage2Test extends MybatisPlusTestBase {

    @Mock private UserMapper userMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private MessageProducer messageProducer;
    @Mock private SetOperations<String, String> setOps;
    @Mock private ValueOperations<String, String> valueOps;
    // BUG-10修复: getMutualFollowIds 降级分支与 ensureFollowingCache 回填使用 lambda 查询，需要 baseMapper
    @Mock private com.feige.service.domain.user.mapper.FocusMapper focusMapper;

    private FocusServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = spy(new FocusServiceImpl(userMapper, redisTemplate, messageProducer));
        ReflectionTestUtils.setField(service, "baseMapper", focusMapper);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOps);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
        doReturn(true).when(service).save(any(Focus.class));
        doReturn(0L).when(service).count(any());
        doReturn(true).when(service).remove(any());
    }

    private Focus focus(String uid, String tid) {
        return new Focus().setUid(uid).setTid(tid);
    }

    @Test
    void follow_validationAndSelf() {
        assertThrows(BusinessException.class, () -> service.follow("", "t1"));
        assertThrows(BusinessException.class, () -> service.follow("u1", null));
        assertThrows(BusinessException.class, () -> service.follow("u1", "u1"));
        when(userMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.follow("u1", "missing"));
    }

    @Test
    void follow_alreadyFollowing_earlyReturn() {
        when(userMapper.selectById("t1")).thenReturn(new User().setUserId("t1"));
        doReturn(true).when(service).isFollowing("u1", "t1");
        service.follow("u1", "t1");
        verify(service, never()).save(any());
        verify(messageProducer, never()).sendNotification(any());
    }

    @Test
    void follow_success_notifyAndCache() {
        when(userMapper.selectById("t1")).thenReturn(new User().setUserId("t1"));
        doReturn(false).when(service).isFollowing("u1", "t1");
        // BUG-10修复: 计数缓存存在时 increment，不存在时以 DB count 初始化(set)。
        // 此处桩化为"缓存已存在"以保持 increment 语义
        when(redisTemplate.hasKey("feige:follow:count:u1")).thenReturn(true);
        when(redisTemplate.hasKey("feige:fans:count:t1")).thenReturn(true);
        service.follow("u1", "t1");
        verify(service).save(any(Focus.class));
        verify(setOps).add("feige:follow:u1", "t1");
        verify(setOps).add("feige:fans:t1", "u1");
        verify(valueOps).increment("feige:follow:count:u1");
        verify(redisTemplate, times(4)).expire(anyString(), any(Duration.class));
        verify(messageProducer).sendNotification(argThat((org.mockito.ArgumentMatcher<NotificationMessage>) m ->
                m.getType() == NotificationMessage.NotificationType.FOLLOW && "t1".equals(m.getToUserId())));
    }

    @Test
    void follow_duplicateKey_andCacheError() {
        when(userMapper.selectById("t1")).thenReturn(new User().setUserId("t1"));
        doReturn(false).when(service).isFollowing("u1", "t1");
        doThrow(new DuplicateKeyException("dup")).when(service).save(any(Focus.class));
        doThrow(new RuntimeException("redis down")).when(setOps).add(anyString(), anyString());
        service.follow("u1", "t1");
        verify(redisTemplate).delete("feige:follow:count:u1");
        verify(redisTemplate).delete("feige:fans:count:t1");
    }

    @Test
    void follow_notifyFailure_swallowed() {
        when(userMapper.selectById("t1")).thenReturn(new User().setUserId("t1"));
        doReturn(false).when(service).isFollowing("u1", "t1");
        doThrow(new RuntimeException("mq down")).when(messageProducer).sendNotification(any());
        service.follow("u1", "t1");
    }

    @Test
    void unfollow_branches() {
        assertThrows(BusinessException.class, () -> service.unfollow("", "t1"));
        doReturn(false).when(service).remove(any());
        service.unfollow("u1", "t1"); // 未删除 → 不更新缓存
        verify(redisTemplate, never()).delete(anyString());

        doReturn(true).when(service).remove(any());
        service.unfollow("u1", "t1");
        verify(setOps).remove("feige:follow:u1", "t1");
        verify(setOps).remove("feige:fans:t1", "u1");
    }

    @Test
    void isFollowing_branches() {
        when(redisTemplate.hasKey("feige:follow:u1")).thenReturn(true);
        when(setOps.isMember("feige:follow:u1", "t1")).thenReturn(true);
        assertTrue(service.isFollowing("u1", "t1"));
        when(setOps.isMember("feige:follow:u1", "t1")).thenReturn(false);
        assertFalse(service.isFollowing("u1", "t1"));
        // key 不存在 → DB 兜底
        when(redisTemplate.hasKey("feige:follow:u1")).thenReturn(false);
        doReturn(1L).when(service).count(any());
        assertTrue(service.isFollowing("u1", "t1"));
        // redis 异常 → DB 兜底
        when(redisTemplate.hasKey("feige:follow:u1")).thenThrow(new RuntimeException("boom"));
        doReturn(0L).when(service).count(any());
        assertFalse(service.isFollowing("u1", "t1"));
    }

    @Test
    void getFollowingList_withAndWithoutUsers() {
        Page<Focus> focusPage = new Page<>(1, 10, 2);
        focusPage.setRecords(Arrays.asList(focus("u1", "t1"), focus("u1", "t2")));
        doReturn(focusPage).when(service).page(any(Page.class), any());
        User u1 = new User().setUserId("t1").setPassword("p").setPhone("138");
        when(userMapper.selectByIds(anyList())).thenReturn(Collections.singletonList(u1));
        Page<User> result = service.getFollowingList("u1", 1, 10);
        assertEquals(1, result.getRecords().size());
        assertEquals("t1", result.getRecords().get(0).getUserId());
        assertNull(result.getRecords().get(0).getPassword());
        // 空记录
        Page<Focus> empty = new Page<>(1, 10, 0);
        empty.setRecords(Collections.emptyList());
        doReturn(empty).when(service).page(any(Page.class), any());
        assertEquals(0, service.getFollowingList("u1", 1, 10).getRecords().size());
    }

    @Test
    void getFollowerList_sameShape() {
        Page<Focus> focusPage = new Page<>(1, 10, 1);
        focusPage.setRecords(Collections.singletonList(focus("f1", "t1")));
        doReturn(focusPage).when(service).page(any(Page.class), any());
        User f1 = new User().setUserId("f1");
        when(userMapper.selectByIds(anyList())).thenReturn(Collections.singletonList(f1));
        Page<User> result = service.getFollowerList("t1", 1, 10);
        assertEquals(1, result.getRecords().size());
        assertEquals("f1", result.getRecords().get(0).getUserId());
    }

    @Test
    void counts_fromRedisAndDb() {
        when(valueOps.get("feige:follow:count:u1")).thenReturn("7");
        assertEquals(7, service.getFollowingCount("u1"));
        when(valueOps.get("feige:follow:count:u1")).thenReturn("-3");
        assertEquals(0, service.getFollowingCount("u1"));
        when(valueOps.get("feige:follow:count:u1")).thenReturn(null);
        doReturn(5L).when(service).count(any());
        assertEquals(5, service.getFollowingCount("u1"));
        when(valueOps.get("feige:follow:count:u1")).thenReturn("abc");
        assertEquals(5, service.getFollowingCount("u1"));

        when(valueOps.get("feige:fans:count:t1")).thenReturn("9");
        assertEquals(9, service.getFollowerCount("t1"));
        when(valueOps.get("feige:fans:count:t1")).thenReturn(null);
        doReturn(3L).when(service).count(any());
        assertEquals(3, service.getFollowerCount("t1"));
    }

    @Test
    void getMutualFollowIds_branches() {
        Set<String> mutual = new HashSet<>(Arrays.asList("u2", "u3"));
        when(setOps.intersect("feige:follow:u1", "feige:fans:u1")).thenReturn(mutual);
        assertEquals(2, service.getMutualFollowIds("u1").size());
        when(setOps.intersect("feige:follow:u1", "feige:fans:u1")).thenReturn(Collections.emptySet());
        assertEquals(0, service.getMutualFollowIds("u1").size());
        when(setOps.intersect("feige:follow:u1", "feige:fans:u1")).thenThrow(new RuntimeException("boom"));
        assertEquals(0, service.getMutualFollowIds("u1").size());
    }

    @Test
    void decrementCountIfPresent_branches() {
        when(redisTemplate.hasKey("feige:follow:count:u1")).thenReturn(false);
        // 通过私有方法反射
        ReflectionTestUtils.invokeMethod(service, "decrementCountIfPresent", "feige:follow:count:u1");
        verify(valueOps, never()).decrement(anyString());
        when(redisTemplate.hasKey("feige:follow:count:u1")).thenReturn(true);
        when(valueOps.decrement("feige:follow:count:u1")).thenReturn(2L);
        ReflectionTestUtils.invokeMethod(service, "decrementCountIfPresent", "feige:follow:count:u1");
        verify(redisTemplate).expire("feige:follow:count:u1", Duration.ofSeconds(3600));
        when(valueOps.decrement("feige:follow:count:u1")).thenReturn(-1L);
        ReflectionTestUtils.invokeMethod(service, "decrementCountIfPresent", "feige:follow:count:u1");
        verify(valueOps).set("feige:follow:count:u1", "0", Duration.ofSeconds(3600));
    }

    @Test
    void unfollow_redisError_swallowed() {
        doReturn(true).when(service).remove(any());
        doThrow(new RuntimeException("redis down")).when(setOps).remove(anyString(), anyString());
        service.unfollow("u1", "t1");
    }
}
