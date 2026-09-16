package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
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
import org.mockito.ArgumentCaptor;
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

    // ==================== DIMC-08: 负向递减（增删对称） ====================

    /** 执行一次 addGrowth 并捕获 UPDATE 的 SET 子句文本 */
    @SuppressWarnings("unchecked")
    private String addGrowthAndCaptureSetSql(String userId, int growthDelta, String statType, int statDelta) {
        UserLevel level = new UserLevel().setUserId(userId).setGrowthValue(50).setLevel(2)
                .setTotalPosts(3).setTotalComments(2).setTotalLiked(8).setTotalSigninDays(5);
        when(userLevelMapper.selectById(userId)).thenReturn(level);
        when(userLevelMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(badgeMapper.selectList(any())).thenReturn(List.of());

        userLevelService.addGrowth(userId, growthDelta, statType, statDelta);

        ArgumentCaptor<Wrapper<UserLevel>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(userLevelMapper, atLeastOnce()).update(isNull(), captor.capture());
        return ((LambdaUpdateWrapper<UserLevel>) captor.getValue()).getSqlSet();
    }

    @Test
    @DisplayName("DIMC-08: 负向增量递减 — 删帖 addGrowth(-5,'post',-1) 生成对称递减SQL且带GREATEST(0,...)地板")
    void negativeDelta_decrementsSymmetrically() {
        String setSql = addGrowthAndCaptureSetSql("u-revoke", -5, "post", -1);

        assertTrue(setSql.contains("GREATEST(0, growth_value + -5)"), "成长值负向递减必须带不为负地板");
        assertTrue(setSql.contains("GREATEST(0, total_posts + -1)"), "删帖必须对称递减 total_posts");
    }

    @Test
    @DisplayName("DIMC-08: 取消被赞 addGrowth(0,'liked',-1) — 仅递减 total_liked")
    void negativeStatDelta_onlyDecrementsTargetStat() {
        String setSql = addGrowthAndCaptureSetSql("u-unlike", 0, "liked", -1);

        assertTrue(setSql.contains("GREATEST(0, total_liked + -1)"));
        assertFalse(setSql.contains("growth_value"), "growthDelta=0 时不得触碰成长值");
        assertFalse(setSql.contains("total_posts"), "不得误伤其他统计列");
    }

    @Test
    @DisplayName("DIMC-08: 正向增量保持既有口径且带地板（发帖 addGrowth(5,'post',1)）")
    void positiveDelta_stillWorksWithFloor() {
        String setSql = addGrowthAndCaptureSetSql("u-publish", 5, "post", 1);

        assertTrue(setSql.contains("GREATEST(0, growth_value + 5)"));
        assertTrue(setSql.contains("GREATEST(0, total_posts + 1)"));
    }

    @Test
    @DisplayName("DIMC-08: 撤销对称 — 同用户先加后减，SET 子句互为镜像")
    void addThenRevoke_mirrorSql() {
        String addSql = addGrowthAndCaptureSetSql("u-sym", 5, "post", 1);
        String revokeSql = addGrowthAndCaptureSetSql("u-sym", -5, "post", -1);

        assertTrue(addSql.contains("growth_value + 5") && addSql.contains("total_posts + 1"));
        assertTrue(revokeSql.contains("growth_value + -5") && revokeSql.contains("total_posts + -1"));
    }

    // ==================== DIMC-08: 成长档案统计对账 ====================

    @Test
    @DisplayName("DIMC-08: 周期对账 — 单条UPDATE按事实源回填 total_posts/total_comments/total_liked")
    void reconcile_backfillsTotalsFromFactSource() {
        when(userLevelMapper.update(isNull(), any(Wrapper.class))).thenReturn(7);

        int changed = userLevelService.reconcileUserTotalsFromFactSource();

        assertEquals(7, changed);
        ArgumentCaptor<Wrapper<UserLevel>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(userLevelMapper).update(isNull(), captor.capture());
        String setSql = ((LambdaUpdateWrapper<UserLevel>) captor.getValue()).getSqlSet();

        assertTrue(setSql.contains("total_posts ="), "total_posts 必须回填");
        assertTrue(setSql.contains("total_comments ="), "total_comments 必须回填");
        assertTrue(setSql.contains("total_liked ="), "total_liked 必须回填");
        // 事实源谓词: 删帖(下架3)/逻辑删除的帖子、删评(commentState=3)/逻辑删除的评论不计入
        assertTrue(setSql.contains("bbs_content"), "帖子事实源必须是 bbs_content");
        assertTrue(setSql.contains("c.contentState <> 3"), "下架(3)帖子必须被排除 — 删帖后 total_posts 递减");
        assertTrue(setSql.contains("c.deleted = 0"), "逻辑删除帖子必须被排除");
        assertTrue(setSql.contains("bbs_comment"), "评论事实源必须是 bbs_comment");
        assertTrue(setSql.contains("cm.commentState <> 3"), "已删评论(3)必须被排除 — 删评后 total_comments 递减");
        assertTrue(setSql.contains("cm.deleted = 0"), "逻辑删除评论必须被排除");
        // total_liked 按帖子+评论 standing 点赞合计（取消被赞后随事实源回退）
        assertTrue(setSql.contains("SUM(c.upNum)"), "total_liked 需聚合帖子点赞");
        assertTrue(setSql.contains("SUM(cm.upNum)"), "total_liked 需聚合评论点赞");
        // 台账语义列不得被对账重写（"level ="带空格，规避 bbs_user_level.user_id 关联引用的误匹配）
        assertFalse(setSql.contains("total_signin_days"), "签到天数为累计台账语义，不对账");
        assertFalse(setSql.contains("growth_value"), "成长值为累计台账语义，不对账");
        assertFalse(setSql.contains("level ="), "等级 CAS 只升不降，对账不得触碰");
    }

    @Test
    @DisplayName("DIMC-08: 对账定时任务 — 依赖失败吞异常不外抛")
    void reconcileScheduled_swallowsExceptions() {
        when(userLevelMapper.update(isNull(), any(Wrapper.class))).thenThrow(new RuntimeException("db down"));
        assertDoesNotThrow(() -> userLevelService.reconcileUserTotalsScheduled());
        verify(userLevelMapper).update(isNull(), any(Wrapper.class));
    }
}
