package com.feige.service;

import com.feige.service.ai.ContentRecommendationService;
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
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.ValueOperations;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 内容推荐服务单元测试
 *
 * 覆盖:
 *  - 多路召回: 协同过滤 + 内容相似 + 热帖 + 关注流
 *  - 已读过滤: 排除用户已读内容
 *  - 冷启动: 新用户无历史 → 热帖召回返回结果
 *  - 排序: 热度分 + 新鲜度分 + 随机因子
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class PersonalizedRecommendationServiceUnitTest {

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ZSetOperations<String, Object> zSetOperations;

    @Mock
    private SetOperations<String, Object> setOperations;

    @Mock
    private ListOperations<String, Object> listOperations;

    @Mock
    private ValueOperations<String, Object> valueOperations;

    @InjectMocks
    private ContentRecommendationService service;

    @BeforeEach
    void setUp() {
        lenient().when(redisTemplate.opsForZSet()).thenReturn(zSetOperations);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        lenient().when(redisTemplate.opsForList()).thenReturn(listOperations);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    @DisplayName("冷启动: 新用户无历史 → 热帖召回返回结果")
    void testColdStart_newUser() {
        // 用户无历史
        when(setOperations.members("feige:user:history:9999")).thenReturn(Collections.emptySet());

        // 协同过滤无数据
        when(listOperations.range("feige:cf:recommend:9999", 0, 99)).thenReturn(Collections.emptyList());

        // 热帖召回有数据
        Set<Object> hotItems = new LinkedHashSet<>(List.of("100", "200", "300"));
        when(zSetOperations.reverseRange("feige:hot:content", 0, 49)).thenReturn(hotItems);

        // 关注流无数据
        when(setOperations.members("feige:follow:9999")).thenReturn(Collections.emptySet());

        List<Long> result = service.recommend(9999L, 0, 10);

        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertEquals(3, result.size());
        assertTrue(result.contains(100L));
        assertTrue(result.contains(200L));
        assertTrue(result.contains(300L));
    }

    @Test
    @DisplayName("已读过滤: 排除用户已读内容")
    void testReadFilter() {
        // 用户历史包含 501
        when(setOperations.members("feige:user:history:7777"))
            .thenReturn(new HashSet<>(Set.of("501")));

        // 协同过滤无数据
        when(listOperations.range("feige:cf:recommend:7777", 0, 99)).thenReturn(Collections.emptyList());

        // 热帖召回
        Set<Object> hotItems = new LinkedHashSet<>(List.of("501", "502", "503"));
        when(zSetOperations.reverseRange("feige:hot:content", 0, 49)).thenReturn(hotItems);

        // 关注流无数据
        when(setOperations.members("feige:follow:7777")).thenReturn(Collections.emptySet());

        List<Long> result = service.recommend(7777L, 0, 10);

        assertNotNull(result);
        assertFalse(result.contains(501L), "已读内容应被过滤");
        assertTrue(result.contains(502L));
        assertTrue(result.contains(503L));
    }

    @Test
    @DisplayName("协同过滤召回: 相似用户推荐")
    void testCollaborativeFiltering() {
        // 用户无历史
        when(setOperations.members("feige:user:history:6666")).thenReturn(Collections.emptySet());

        // 协同过滤有数据
        when(listOperations.range("feige:cf:recommend:6666", 0, 99))
            .thenReturn(List.of("601", "602"));

        // 热帖召回
        when(zSetOperations.reverseRange("feige:hot:content", 0, 49))
            .thenReturn(new LinkedHashSet<>(List.of("603")));

        // 关注流无数据
        when(setOperations.members("feige:follow:6666")).thenReturn(Collections.emptySet());

        List<Long> result = service.recommend(6666L, 0, 10);

        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertTrue(result.contains(601L) || result.contains(602L) || result.contains(603L),
            "协同过滤或热门内容应出现在推荐结果中");
    }

    @Test
    @DisplayName("关注流召回: 关注用户的内容")
    void testFollowRecall() {
        // 用户无历史
        when(setOperations.members("feige:user:history:5555")).thenReturn(Collections.emptySet());

        // 协同过滤无数据
        when(listOperations.range("feige:cf:recommend:5555", 0, 99)).thenReturn(Collections.emptyList());

        // 热帖无数据
        when(zSetOperations.reverseRange("feige:hot:content", 0, 49)).thenReturn(Collections.emptySet());

        // 关注流有数据
        when(setOperations.members("feige:follow:5555"))
            .thenReturn(new HashSet<>(Set.of("userA", "userB")));

        // userA 发布的内容
        when(listOperations.range("feige:user:content:userA", 0, 10))
            .thenReturn(List.of("701", "702"));
        // userB 发布的内容
        when(listOperations.range("feige:user:content:userB", 0, 10))
            .thenReturn(List.of("703"));

        List<Long> result = service.recommend(5555L, 0, 10);

        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertTrue(result.contains(701L) || result.contains(702L) || result.contains(703L));
    }

    @Test
    @DisplayName("空结果: 所有召回通道均无数据")
    void testEmptyResult() {
        when(setOperations.members("feige:user:history:1111")).thenReturn(Collections.emptySet());
        when(listOperations.range("feige:cf:recommend:1111", 0, 99)).thenReturn(Collections.emptyList());
        when(zSetOperations.reverseRange("feige:hot:content", 0, 49)).thenReturn(Collections.emptySet());
        when(setOperations.members("feige:follow:1111")).thenReturn(Collections.emptySet());

        List<Long> result = service.recommend(1111L, 0, 10);

        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("内容相似召回: 用户有历史 → 板块匹配返回内容")
    void testContentSimilarity_withHistory() {
        // 用户有浏览历史
        when(setOperations.members("feige:user:history:3333"))
            .thenReturn(new HashSet<>(Set.of("801")));
        // 801对应的板块ID
        when(valueOperations.get("feige:content:plate:801")).thenReturn("plate_1");
        // 板块下的内容
        when(listOperations.range("feige:plate:content:plate_1", 0, 99))
            .thenReturn(List.of("802", "803"));
        // 协同过滤无数据
        when(listOperations.range("feige:cf:recommend:3333", 0, 99)).thenReturn(Collections.emptyList());
        // 热帖无数据
        when(zSetOperations.reverseRange("feige:hot:content", 0, 49)).thenReturn(Collections.emptySet());
        // 关注流无数据
        when(setOperations.members("feige:follow:3333")).thenReturn(Collections.emptySet());

        List<Long> result = service.recommend(3333L, 0, 10);

        assertNotNull(result);
        // 801在历史中被过滤, 802和803应该出现在结果中
        assertTrue(result.contains(802L) || result.contains(803L));
    }

    @Test
    @DisplayName("分页: 第二页返回不同结果")
    void testPagination_secondPage() {
        when(setOperations.members("feige:user:history:4444")).thenReturn(Collections.emptySet());
        when(listOperations.range("feige:cf:recommend:4444", 0, 99)).thenReturn(Collections.emptyList());
        // 热帖返回3条
        Set<Object> hotItems = new LinkedHashSet<>(List.of("901", "902", "903"));
        when(zSetOperations.reverseRange("feige:hot:content", 0, 49)).thenReturn(hotItems);
        when(setOperations.members("feige:follow:4444")).thenReturn(Collections.emptySet());
        // 设置确定性的热度分，避免 Math.random 导致排序不稳定
        when(valueOperations.get("feige:content:hotscore:901")).thenReturn(3.0);
        when(valueOperations.get("feige:content:hotscore:902")).thenReturn(2.0);
        when(valueOperations.get("feige:content:hotscore:903")).thenReturn(1.0);

        // 第一页取1条
        List<Long> page1 = service.recommend(4444L, 0, 1);
        // 第二页取1条
        List<Long> page2 = service.recommend(4444L, 1, 1);

        assertNotNull(page1);
        assertNotNull(page2);
        assertEquals(1, page1.size());
        // 第二页应该有结果且与第一页不同
        if (!page2.isEmpty()) {
            assertNotEquals(page1.get(0), page2.get(0));
        }
    }

    @Test
    @DisplayName("Redis异常: 协同过滤召回失败不抛出异常")
    void testRedisException_noThrow() {
        when(setOperations.members("feige:user:history:2222"))
            .thenThrow(new RuntimeException("Redis连接失败"));
        when(listOperations.range("feige:cf:recommend:2222", 0, 99))
            .thenThrow(new RuntimeException("Redis连接失败"));
        when(zSetOperations.reverseRange("feige:hot:content", 0, 49))
            .thenThrow(new RuntimeException("Redis连接失败"));
        when(setOperations.members("feige:follow:2222"))
            .thenThrow(new RuntimeException("Redis连接失败"));

        assertDoesNotThrow(() -> service.recommend(2222L, 0, 10));
    }

    @Test
    @DisplayName("recordUserView: 正常记录用户浏览")
    void testRecordUserView_normal() {
        when(redisTemplate.opsForSet()).thenReturn(setOperations);
        assertDoesNotThrow(() -> service.recordUserView(8888L, 1001L));
    }

    @Test
    @DisplayName("recordUserView: Redis异常不抛出")
    void testRecordUserView_redisException_noThrow() {
        when(redisTemplate.opsForSet()).thenThrow(new RuntimeException("Redis连接失败"));
        assertDoesNotThrow(() -> service.recordUserView(9999L, 2002L));
    }
}
