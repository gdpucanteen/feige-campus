package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.user.entity.Badge;
import com.feige.service.domain.user.entity.UserBadge;
import com.feige.service.domain.user.mapper.BadgeMapper;
import com.feige.service.domain.user.mapper.UserBadgeMapper;
import com.feige.service.domain.user.service.impl.BadgeServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * P2-12: 勋章服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - getEnabledBadges: 获取启用勋章
 *  - getUserBadges: 获取用户已获得勋章/空列表
 *  - awardBadge: 正常颁发/勋章不存在/重复颁发
 *  - revokeBadge: 正常撤销/未拥有
 *  - autoAwardBadges: 满足条件自动颁发/已有不重复
 *  - getUserBadgeDetail: 已获得+未获得列表
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class BadgeServiceUnitTest extends MybatisPlusTestBase {

    @Mock private BadgeMapper badgeMapper;
    @Mock private UserBadgeMapper userBadgeMapper;

    private BadgeServiceImpl badgeService;

    @BeforeEach
    void setUp() {
        badgeService = spy(new BadgeServiceImpl(userBadgeMapper));
        ReflectionTestUtils.setField(badgeService, "baseMapper", badgeMapper);
    }

    // ==================== getEnabledBadges ====================

    @Test
    @DisplayName("getEnabledBadges: 返回启用且按排序的勋章列表")
    void testGetEnabledBadges() {
        Badge b1 = new Badge().setId("b1").setName("新人").setState(0).setSortOrder(1);
        Badge b2 = new Badge().setId("b2").setName("活跃").setState(0).setSortOrder(2);
        when(badgeMapper.selectList(any())).thenReturn(List.of(b1, b2));

        List<Badge> result = badgeService.getEnabledBadges();

        assertEquals(2, result.size());
        assertEquals("b1", result.get(0).getId());
        assertEquals("b2", result.get(1).getId());
    }

    // ==================== getUserBadges ====================

    @Test
    @DisplayName("getUserBadges: 返回用户已获得勋章")
    void testGetUserBadges_HasBadges() {
        UserBadge ub = new UserBadge().setUserId("u1").setBadgeId("badge-1");
        when(userBadgeMapper.selectList(any())).thenReturn(List.of(ub));

        Badge badge = new Badge().setId("badge-1").setName("新人报道").setSortOrder(1);
        when(badgeMapper.selectList(any())).thenReturn(List.of(badge));

        List<Badge> result = badgeService.getUserBadges("u1");

        assertEquals(1, result.size());
        assertEquals("badge-1", result.get(0).getId());
    }

    @Test
    @DisplayName("getUserBadges: 用户无勋章返回空列表")
    void testGetUserBadges_NoBadges() {
        when(userBadgeMapper.selectList(any())).thenReturn(Collections.emptyList());

        List<Badge> result = badgeService.getUserBadges("u-no-badge");

        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    // ==================== awardBadge ====================

    @Test
    @DisplayName("awardBadge: 正常颁发勋章")
    void testAwardBadge_Success() {
        Badge badge = new Badge().setId("b-1").setName("活动勋章").setState(0);
        when(badgeMapper.selectById("b-1")).thenReturn(badge);
        when(userBadgeMapper.selectCount(any())).thenReturn(0L);
        when(userBadgeMapper.insert(any(UserBadge.class))).thenReturn(1);

        badgeService.awardBadge("u-award", "b-1", "admin-001");

        verify(userBadgeMapper, times(1)).insert(argThat((UserBadge ub) ->
                ub.getUserId().equals("u-award") &&
                ub.getBadgeId().equals("b-1") &&
                "admin-001".equals(ub.getAwardedBy())));
    }

    @Test
    @DisplayName("awardBadge: 勋章不存在抛异常")
    void testAwardBadge_NotFound() {
        when(badgeMapper.selectById("non-existent")).thenReturn(null);

        assertThrows(BusinessException.class, () ->
                badgeService.awardBadge("u1", "non-existent", "admin"));
    }

    @Test
    @DisplayName("awardBadge: 重复颁发抛异常")
    void testAwardBadge_Duplicate() {
        Badge badge = new Badge().setId("b-dup").setName("测试").setState(0);
        when(badgeMapper.selectById("b-dup")).thenReturn(badge);
        when(userBadgeMapper.selectCount(any())).thenReturn(1L);

        assertThrows(BusinessException.class, () ->
                badgeService.awardBadge("u1", "b-dup", "admin"));
    }

    // ==================== revokeBadge ====================

    @Test
    @DisplayName("revokeBadge: 正常撤销勋章")
    void testRevokeBadge_Success() {
        when(userBadgeMapper.delete(any())).thenReturn(1);

        assertDoesNotThrow(() -> badgeService.revokeBadge("u1", "b-1"));
    }

    @Test
    @DisplayName("revokeBadge: 未拥有勋章抛异常")
    void testRevokeBadge_NotOwned() {
        when(userBadgeMapper.delete(any())).thenReturn(0);

        assertThrows(BusinessException.class, () ->
                badgeService.revokeBadge("u1", "b-not-owned"));
    }

    // ==================== autoAwardBadges ====================

    @Test
    @DisplayName("autoAwardBadges: 满足条件自动颁发")
    void testAutoAwardBadges_MetCondition() {
        Badge badge = new Badge().setId("b-auto").setName("活跃分子")
                .setConditionType("post_count").setConditionValue(10).setState(0);
        when(badgeMapper.selectList(any())).thenReturn(List.of(badge));
        when(userBadgeMapper.selectCount(any())).thenReturn(0L);

        badgeService.autoAwardBadges("u-auto", "post_count", 10);

        verify(userBadgeMapper, times(1)).insert(argThat((UserBadge ub) ->
                ub.getUserId().equals("u-auto") &&
                ub.getBadgeId().equals("b-auto")));
    }

    @Test
    @DisplayName("autoAwardBadges: 已有勋章不重复颁发")
    void testAutoAwardBadges_AlreadyHas() {
        Badge badge = new Badge().setId("b-dup2").setName("活跃")
                .setConditionType("post_count").setConditionValue(10).setState(0);
        when(badgeMapper.selectList(any())).thenReturn(List.of(badge));
        when(userBadgeMapper.selectCount(any())).thenReturn(1L);

        badgeService.autoAwardBadges("u1", "post_count", 10);

        verify(userBadgeMapper, never()).insert(any(UserBadge.class));
    }

    // ==================== getUserBadgeDetail ====================

    @Test
    @DisplayName("getUserBadgeDetail: 返回已获得+未获得列表")
    void testGetUserBadgeDetail() {
        // 用户已有勋章
        UserBadge ub = new UserBadge().setUserId("u-detail").setBadgeId("b-earned");
        when(userBadgeMapper.selectList(any())).thenReturn(List.of(ub));

        Badge earned = new Badge().setId("b-earned").setName("新人").setCategory("newcomer").setSortOrder(1);
        Badge unearned = new Badge().setId("b-unearned").setName("活跃").setCategory("active")
                .setConditionType("post_count").setConditionValue(10).setSortOrder(2);

        // 第一次 selectList: 用户勋章ID → 返回已获得
        // 第二次 selectList: 启用勋章 → 返回全部
        when(badgeMapper.selectList(any()))
                .thenReturn(List.of(earned))      // getUserBadges 内部
                .thenReturn(List.of(earned, unearned)); // getEnabledBadges 内部

        Map<String, Object> result = badgeService.getUserBadgeDetail("u-detail");

        assertNotNull(result);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> earnedList = (List<Map<String, Object>>) result.get("earned");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> unearnedList = (List<Map<String, Object>>) result.get("unearned");

        assertEquals(1, earnedList.size());
        assertEquals("b-earned", earnedList.get(0).get("id"));
        assertEquals(true, earnedList.get(0).get("earned"));

        assertEquals(1, unearnedList.size());
        assertEquals("b-unearned", unearnedList.get(0).get("id"));
        assertEquals(false, unearnedList.get(0).get("earned"));

        assertEquals(1, result.get("totalEarned"));
        assertEquals(2, result.get("totalAvailable"));
    }
}
