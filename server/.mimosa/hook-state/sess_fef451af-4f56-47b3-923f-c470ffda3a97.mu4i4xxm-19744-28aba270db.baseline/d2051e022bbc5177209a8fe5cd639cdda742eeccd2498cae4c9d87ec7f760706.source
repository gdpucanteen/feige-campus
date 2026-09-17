package com.feige.service;

import com.feige.service.ai.ContentRecommendationService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ContentRecommendationServiceTest {

    @SuppressWarnings("unchecked")
    @Test
    void recommendMergesRecallChannelsThenFiltersAlreadyViewedContent() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ListOperations<String, Object> lists = mock(ListOperations.class);
        SetOperations<String, Object> sets = mock(SetOperations.class);
        ZSetOperations<String, Object> sortedSets = mock(ZSetOperations.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.opsForList()).thenReturn(lists);
        when(redis.opsForSet()).thenReturn(sets);
        when(redis.opsForZSet()).thenReturn(sortedSets);
        when(redis.opsForValue()).thenReturn(values);

        when(lists.range("feige:cf:recommend:2", 0, 99)).thenReturn(List.of(1L, 2L));
        when(sets.members("feige:user:history:2")).thenReturn(Set.of(2L));
        when(sortedSets.reverseRange("feige:hot:content", 0, 49)).thenReturn(Set.of(3L));
        when(sets.members("feige:follow:2")).thenReturn(Set.of(99L));
        when(lists.range("feige:user:content:99", 0, 10)).thenReturn(List.of(4L));
        when(values.get(anyString())).thenReturn(null);

        ContentRecommendationService service = new ContentRecommendationService();
        ReflectionTestUtils.setField(service, "redisTemplate", redis);

        List<Long> result = service.recommend(2L, 0, 10);

        assertEquals(3, result.size());
        assertTrue(result.containsAll(List.of(1L, 3L, 4L)));
        assertTrue(!result.contains(2L));
    }

    @SuppressWarnings("unchecked")
    @Test
    void recordUserViewStoresTheHistoryEntryWithSevenDayRetention() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        SetOperations<String, Object> sets = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(sets);

        ContentRecommendationService service = new ContentRecommendationService();
        ReflectionTestUtils.setField(service, "redisTemplate", redis);

        service.recordUserView(17L, 123L);

        verify(sets).add("feige:user:history:17", "123");
        verify(redis).expire("feige:user:history:17", 7, TimeUnit.DAYS);
    }

    @SuppressWarnings("unchecked")
    @Test
    void recommendUsesTheViewedContentPlateToFindSimilarUnreadPosts() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ListOperations<String, Object> lists = mock(ListOperations.class);
        SetOperations<String, Object> sets = mock(SetOperations.class);
        ZSetOperations<String, Object> sortedSets = mock(ZSetOperations.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.opsForList()).thenReturn(lists);
        when(redis.opsForSet()).thenReturn(sets);
        when(redis.opsForZSet()).thenReturn(sortedSets);
        when(redis.opsForValue()).thenReturn(values);

        when(lists.range("feige:cf:recommend:4", 0, 99)).thenReturn(List.of());
        when(sets.members("feige:user:history:4")).thenReturn(Set.of(10L));
        when(values.get("feige:content:plate:10")).thenReturn("plate-7");
        when(lists.range("feige:plate:content:plate-7", 0, 99)).thenReturn(List.of(10L, 11L));
        when(sortedSets.reverseRange(anyString(), anyLong(), anyLong())).thenReturn(Set.of());
        when(sets.members("feige:follow:4")).thenReturn(Set.of());
        when(values.get("feige:content:hotscore:11")).thenReturn("12.5");
        when(values.get("feige:content:timestamp:11")).thenReturn(String.valueOf(System.currentTimeMillis()));

        ContentRecommendationService service = new ContentRecommendationService();
        ReflectionTestUtils.setField(service, "redisTemplate", redis);

        assertEquals(List.of(11L), service.recommend(4L, 0, 10));
    }
}
