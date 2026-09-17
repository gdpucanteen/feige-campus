package com.feige.service;

import com.feige.service.domain.user.entity.Badge;
import com.feige.service.domain.user.entity.UserBadge;
import com.feige.service.domain.user.entity.UserLevel;
import com.feige.service.domain.user.mapper.BadgeMapper;
import com.feige.service.domain.user.mapper.UserBadgeMapper;
import com.feige.service.domain.user.mapper.UserLevelMapper;
import com.feige.service.domain.user.service.impl.UserLevelServiceImpl;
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
 * P2-11: 用户等级服务体系单元测试
 *
 * 覆盖核心业务逻辑:
 *  - initUserLevel: 初始化/重复初始化
 *  - getOrCreate: 存在时直接返回/不存在时自动创建
 *  - addGrowth: 成长值增加/等级升级/统计字段更新/勋章触发
 *  - getLevelTitle: 各等级头衔/越界回退
 *  - getUserLevelInfo: 等级信息/进度百分比/满级处理
 *  - getLevelConfigs: 全量等级配置
 *  - checkAndAwardBadges: 自动颁发勋章触发
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class UserLevelServiceUnitTest extends MybatisPlusTestBase {

    @Mock private UserLevelMapper userLevelMapper;
    @Mock private BadgeMapper badgeMapper;
    @Mock private UserBadgeMapper userBadgeMapper;
    @Mock private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;
    @Mock private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    private UserLevelServiceImpl userLevelService;

    @BeforeEach
    void setUp() {
        userLevelService = spy(new UserLevelServiceImpl(badgeMapper, userBadgeMapper, redisTemplate, objectMapper));
        ReflectionTestUtils.setField(userLevelService, "baseMapper", userLevelMapper);
    }

    // ==================== initUserLevel ====================

    @Test
    @DisplayName("initUserLevel: 新用户初始化等级为 Lv1")
    void testInitUserLevel_NewUser() {
        when(userLevelMapper.selectById(anyString())).thenReturn(null);
        when(userLevelMapper.insert(any(UserLevel.class))).thenReturn(1);

        userLevelService.initUserLevel("user-001");

        verify(userLevelMapper, times(1)).insert(argThat((UserLevel ul) ->
                ul.getUserId().equals("user-001") &&
                ul.getGrowthValue() == 0 &&
                ul.getLevel() == 1 &&
                ul.getTotalPosts() == 0 &&
                ul.getTotalComments() == 0 &&
                ul.getTotalLiked() == 0 &&
                ul.getTotalSigninDays() == 0));
    }

    @Test
    @DisplayName("initUserLevel: 已存在用户不重复初始化")
    void testInitUserLevel_AlreadyExists() {
        UserLevel existing = new UserLevel();
        existing.setUserId("user-002");
        existing.setLevel(5);
        when(userLevelMapper.selectById("user-002")).thenReturn(existing);

        userLevelService.initUserLevel("user-002");

        verify(userLevelMapper, never()).insert(any(UserLevel.class));
    }

    // ==================== getOrCreate ====================

    @Test
    @DisplayName("getOrCreate: 已有等级记录直接返回")
    void testGetOrCreate_Existing() {
        UserLevel level = new UserLevel().setUserId("u1").setGrowthValue(500).setLevel(3);
        when(userLevelMapper.selectById("u1")).thenReturn(level);

        UserLevel result = userLevelService.getOrCreate("u1");

        assertEquals("u1", result.getUserId());
        assertEquals(500, result.getGrowthValue());
        assertEquals(3, result.getLevel());
    }

    @Test
    @DisplayName("getOrCreate: 无记录时自动初始化")
    void testGetOrCreate_NewUser() {
        when(userLevelMapper.selectById("new-user"))
                .thenReturn(null)  // 第一次查询: 不存在
                .thenReturn(new UserLevel().setUserId("new-user").setGrowthValue(0).setLevel(1)); // 第二次: 初始化后

        UserLevel result = userLevelService.getOrCreate("new-user");

        assertNotNull(result);
        assertEquals("new-user", result.getUserId());
        assertEquals(1, result.getLevel());
    }

    // ==================== getLevelTitle ====================

    @Test
    @DisplayName("getLevelTitle: 1-10级头衔正确")
    void testGetLevelTitle_AllLevels() {
        String[] expected = {"萌新", "水客", "常客", "活跃", "铁杆", "资深", "元老", "传奇", "大佬", "校园之星"};
        for (int i = 1; i <= 10; i++) {
            assertEquals(expected[i - 1], userLevelService.getLevelTitle(i),
                    "Level " + i + " title mismatch");
        }
    }

    @Test
    @DisplayName("getLevelTitle: 越界值回退为萌新")
    void testGetLevelTitle_OutOfRange() {
        assertEquals("萌新", userLevelService.getLevelTitle(0));
        assertEquals("萌新", userLevelService.getLevelTitle(11));
        assertEquals("萌新", userLevelService.getLevelTitle(-1));
    }

    // ==================== getUserLevelInfo ====================

    @Test
    @DisplayName("getUserLevelInfo: Lv3用户进度百分比计算")
    void testGetUserLevelInfo_Level3() {
        UserLevel level = new UserLevel()
                .setUserId("u-info")
                .setGrowthValue(400)
                .setLevel(3)
                .setTotalPosts(20)
                .setTotalComments(50)
                .setTotalLiked(30)
                .setTotalSigninDays(10);
        when(userLevelMapper.selectById("u-info")).thenReturn(level);

        Map<String, Object> info = userLevelService.getUserLevelInfo("u-info");

        assertEquals("u-info", info.get("userId"));
        assertEquals(3, info.get("level"));
        assertEquals("常客", info.get("levelTitle"));
        assertEquals(400, info.get("growthValue"));
        assertEquals(20, info.get("totalPosts"));
        assertEquals(50, info.get("totalComments"));
        assertEquals(30, info.get("totalLiked"));
        assertEquals(10, info.get("totalSigninDays"));
        assertEquals(4, info.get("nextLevel"));
        assertEquals("活跃", info.get("nextLevelTitle"));
        assertEquals(600, info.get("nextLevelGrowth"));
        // growth=400, Lv3起点=300, Lv4起点=600, progress=(400-300)/(600-300)=33%
        assertEquals(33, info.get("progressPercent"));
    }

    @Test
    @DisplayName("getUserLevelInfo: 满级(Lv10)无下一等级")
    void testGetUserLevelInfo_MaxLevel() {
        UserLevel level = new UserLevel()
                .setUserId("u-max")
                .setGrowthValue(15000)
                .setLevel(10);
        when(userLevelMapper.selectById("u-max")).thenReturn(level);

        Map<String, Object> info = userLevelService.getUserLevelInfo("u-max");

        assertEquals(10, info.get("level"));
        assertEquals("校园之星", info.get("levelTitle"));
        assertNull(info.get("nextLevel"));
        assertEquals(100, info.get("progressPercent"));
    }

    // ==================== getLevelConfigs ====================

    @Test
    @DisplayName("getLevelConfigs: 返回10级完整配置")
    void testGetLevelConfigs() {
        List<Map<String, Object>> configs = userLevelService.getLevelConfigs();

        assertNotNull(configs);
        assertEquals(10, configs.size());

        // 验证第一级
        Map<String, Object> lv1 = configs.get(0);
        assertEquals(1, lv1.get("level"));
        assertEquals(0, lv1.get("minGrowth"));
        assertEquals("萌新", lv1.get("title"));

        // 验证最后一级
        Map<String, Object> lv10 = configs.get(9);
        assertEquals(10, lv10.get("level"));
        assertEquals(12000, lv10.get("minGrowth"));
        assertEquals("校园之星", lv10.get("title"));
    }

    // ==================== checkAndAwardBadges ====================

    @Test
    @DisplayName("checkAndAwardBadges: 发帖数满足条件时自动颁发勋章")
    void testCheckAndAwardBadges_PostCountMet() {
        UserLevel level = new UserLevel()
                .setUserId("u-badge")
                .setGrowthValue(100)
                .setLevel(2)
                .setTotalPosts(10)
                .setTotalComments(0)
                .setTotalLiked(0)
                .setTotalSigninDays(0);
        when(userLevelMapper.selectById("u-badge")).thenReturn(level);

        Badge activeBadge = new Badge();
        activeBadge.setId("badge-active");
        activeBadge.setName("活跃分子");
        activeBadge.setConditionType("post_count");
        activeBadge.setConditionValue(10);
        activeBadge.setState(0);

        // checkAndAwardBadges 调用 4 次 autoAwardByCondition, 只有 post_count 有满足的勋章
        when(badgeMapper.selectList(any())).thenReturn(List.of(activeBadge));
        when(userBadgeMapper.selectCount(any())).thenReturn(0L);
        when(userBadgeMapper.insert(any(UserBadge.class))).thenReturn(1);

        userLevelService.checkAndAwardBadges("u-badge");

        // 验证勋章被插入
        verify(userBadgeMapper, atLeastOnce()).insert(argThat((UserBadge ub) ->
                ub.getUserId().equals("u-badge") &&
                ub.getBadgeId().equals("badge-active")));
    }

    @Test
    @DisplayName("checkAndAwardBadges: 已有勋章不重复颁发")
    void testCheckAndAwardBadges_AlreadyAwarded() {
        UserLevel level = new UserLevel()
                .setUserId("u-dup")
                .setTotalPosts(10)
                .setTotalComments(0)
                .setTotalLiked(0)
                .setTotalSigninDays(0);
        when(userLevelMapper.selectById("u-dup")).thenReturn(level);

        Badge badge = new Badge();
        badge.setId("badge-1");
        badge.setConditionType("post_count");
        badge.setConditionValue(10);
        badge.setState(0);

        when(badgeMapper.selectList(any())).thenReturn(List.of(badge));
        when(userBadgeMapper.selectCount(any())).thenReturn(1L); // 已有

        userLevelService.checkAndAwardBadges("u-dup");

        verify(userBadgeMapper, never()).insert(any(UserBadge.class));
    }

    @Test
    @DisplayName("addGrowth updates stats and levels")
    void testAddGrowth_updatesStatsAndLevels() {
        UserLevel level = new UserLevel().setUserId("u-growth").setGrowthValue(0).setLevel(1)
                .setTotalPosts(0).setTotalComments(0).setTotalLiked(0).setTotalSigninDays(0);
        when(userLevelMapper.selectById("u-growth")).thenReturn(level);
        when(userLevelMapper.update(isNull(), any())).thenReturn(1);
        when(badgeMapper.selectList(any())).thenReturn(List.of());

        userLevelService.addGrowth("u-growth", 120, "post", 1);
        userLevelService.addGrowth("u-growth", 1, "comment", 1);
        userLevelService.addGrowth("u-growth", 1, "liked", 1);
        userLevelService.addGrowth("u-growth", 1, "signin", 1);
        userLevelService.addGrowth("u-growth", 1, "unknown", 1);

        verify(userLevelMapper, atLeast(5)).update(isNull(), any());
        verify(redisTemplate, atLeast(5)).delete("feige:level:info:u-growth");
        verify(badgeMapper, atLeast(4)).selectList(any());
    }

    @Test
    void testAddGrowthSkipsInvalidDeltaAndStopsWhenCasUpdateFails() {
        userLevelService.addGrowth("u", 0, null, 0);
        verifyNoInteractions(userLevelMapper, redisTemplate, badgeMapper);

        UserLevel level = new UserLevel().setUserId("u").setGrowthValue(10).setLevel(1);
        when(userLevelMapper.selectById("u")).thenReturn(level);
        when(userLevelMapper.update(isNull(), any())).thenReturn(0);
        userLevelService.addGrowth("u", 5, null, 0);
        verify(userLevelMapper).update(isNull(), any());
        verify(redisTemplate, never()).delete(anyString());
    }

    @Test
    void testLevelInfoAndConfigsUseCacheAndHandleSerializationFailures() throws Exception {
        org.springframework.data.redis.core.ValueOperations<String, String> values = mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(values.get("feige:level:info:cached")).thenReturn("{\"level\":2}");
        when(objectMapper.readValue(eq("{\"level\":2}"), eq(Map.class)))
                .thenReturn(Map.of("level", 2));
        assertEquals(2, userLevelService.getUserLevelInfo("cached").get("level"));

        when(values.get("feige:level:configs")).thenReturn("invalid");
        when(objectMapper.readValue(eq("invalid"), eq(List.class)))
                .thenThrow(new IllegalArgumentException("bad cache"));
        UserLevel level = new UserLevel().setUserId("fresh").setGrowthValue(10).setLevel(1)
                .setTotalPosts(0).setTotalComments(0).setTotalLiked(0).setTotalSigninDays(0);
        when(userLevelMapper.selectById("fresh")).thenReturn(level);
        when(objectMapper.writeValueAsString(any())).thenThrow(new IllegalStateException("serializer down"));
        assertEquals(10, userLevelService.getLevelConfigs().size());
        assertEquals(2, userLevelService.getUserLevelInfo("fresh").get("nextLevel"));
    }
}
