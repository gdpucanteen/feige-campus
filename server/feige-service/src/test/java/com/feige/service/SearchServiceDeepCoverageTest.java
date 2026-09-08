package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.content.service.impl.SearchServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class SearchServiceDeepCoverageTest {

    @Mock
    private ContentService contentService;
    @Mock
    private EsSearchService esSearchService;
    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private ZSetOperations<String, String> zSetOperations;
    @Mock
    private PlateService plateService;

    private SearchServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new SearchServiceImpl(contentService, esSearchService, redisTemplate, plateService,
                org.mockito.Mockito.mock(com.feige.service.domain.user.service.UserService.class));
    }

    @Test
    void searchContentRejectsMissingAndOversizedKeywords() {
        assertThrows(BusinessException.class,
                () -> service.searchContent(null, 1, 1, 10, null, "user-1"));
        assertThrows(BusinessException.class,
                () -> service.searchContent("   ", 1, 1, 10, null, "user-1"));
        assertThrows(BusinessException.class,
                () -> service.searchContent("x".repeat(51), 1, 1, 10, null, "user-1"));

        verify(esSearchService, never()).isAvailable();
    }

    @Test
    void searchContentRecordsKeywordAndUsesMysqlTotalForFullEsPage() {
        when(redisTemplate.opsForZSet()).thenReturn(zSetOperations);
        when(redisTemplate.expire("search:keywords:7", 24, TimeUnit.HOURS)).thenReturn(true);
        when(esSearchService.isAvailable()).thenReturn(true);
        List<Content> hits = List.of(new Content(), new Content());
        when(esSearchService.search("  campus  ", 7, 2, 2, null)).thenReturn(hits);
        // BUG-3/BUG-4: ES 结果需回查 DB 做权威可见性过滤（结果为 DB 权威版本）
        List<Content> visible = List.of(new Content(), new Content());
        when(contentService.filterVisible(hits, null)).thenReturn(visible);
        Page<Content> countPage = new Page<>(1, 1);
        countPage.setTotal(19);
        when(contentService.page(any(Page.class), any(Wrapper.class))).thenReturn(countPage);

        Map<String, Object> result = service.searchContent("  campus  ", 7, 2, 2, null, "user-1");

        assertEquals("elasticsearch", result.get("source"));
        assertEquals(19L, result.get("total"));
        assertEquals(visible, result.get("list"));
        verify(zSetOperations).incrementScore("search:keywords:7", "campus", 1);
        verify(redisTemplate).expire("search:keywords:7", 24, TimeUnit.HOURS);
    }

    @Test
    void searchContentContinuesWhenKeywordMetricsFailAndAppliesDurationToMysql() {
        when(redisTemplate.opsForZSet()).thenThrow(new IllegalStateException("redis unavailable"));
        when(esSearchService.isAvailable()).thenReturn(false);
        Page<Content> mysqlPage = new Page<>(3, 5);
        mysqlPage.setRecords(List.of(new Content().setTitle("result")));
        when(contentService.page(any(Page.class), any(Wrapper.class))).thenReturn(mysqlPage);

        Map<String, Object> result = service.searchContent("campus", 3, 3, 5, 30, "user-1");

        assertEquals("mysql", result.get("source"));
        assertEquals(mysqlPage.getRecords(), result.get("list"));
        verify(contentService).page(any(Page.class), any(Wrapper.class));
    }

    @Test
    void suggestFallsBackAfterCacheReadFailure() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("search:suggest:0:key")).thenThrow(new IllegalStateException("read failed"));
        when(esSearchService.isAvailable()).thenReturn(false);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(Collections.emptyList());
        when(contentService.page(any(Page.class), any(Wrapper.class))).thenReturn(page);

        assertTrue(service.suggest("key", null).isEmpty());
    }

    @Test
    void suggestReturnsEsResultsWhenCacheWriteFails() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("search:suggest:5:key")).thenReturn(null);
        when(esSearchService.isAvailable()).thenReturn(true);
        when(esSearchService.suggest("key", 5)).thenReturn(List.of("keyword"));
        doThrow(new IllegalStateException("write failed"))
                .when(valueOperations).set(eq("search:suggest:5:key"), eq("keyword"), any(Duration.class));

        assertEquals(List.of("keyword"), service.suggest("key", 5));
    }

    @Test
    void suggestReturnsMysqlResultsWhenCacheWriteFails() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("search:suggest:5:key")).thenReturn(null);
        when(esSearchService.isAvailable()).thenReturn(false);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content().setTitle("mysql keyword"), new Content()));
        when(contentService.page(any(Page.class), any(Wrapper.class))).thenReturn(page);
        doThrow(new IllegalStateException("write failed"))
                .when(valueOperations).set(eq("search:suggest:5:key"), eq("mysql keyword"), any(Duration.class));

        assertEquals(List.of("mysql keyword"), service.suggest("key", 5));
    }

    @Test
    void hotKeywordsReturnsZSetOrderWithoutDatabaseFallback() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("search:hot:2")).thenReturn(null);
        when(redisTemplate.opsForZSet()).thenReturn(zSetOperations);
        when(zSetOperations.reverseRange("search:keywords:2", 0, 19))
                .thenReturn(new LinkedHashSet<>(List.of("library", "canteen")));

        assertEquals(List.of("library", "canteen"), service.hotKeywords(2));
        verify(contentService, never()).page(any(Page.class), any(Wrapper.class));
        verify(valueOperations).set(eq("search:hot:2"), eq("library|canteen"), any(Duration.class));
    }

    @Test
    void hotKeywordsFallsBackWhenRedisReadsFail() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("search:hot:0")).thenThrow(new IllegalStateException("cache read failed"));
        when(redisTemplate.opsForZSet()).thenReturn(zSetOperations);
        when(zSetOperations.reverseRange("search:keywords:0", 0, 19))
                .thenThrow(new IllegalStateException("zset read failed"));
        Page<Content> page = new Page<>(1, 20);
        page.setRecords(List.of(new Content().setTitle("fallback")));
        when(contentService.page(any(Page.class), any(Wrapper.class))).thenReturn(page);
        doThrow(new IllegalStateException("cache write failed"))
                .when(valueOperations).set(eq("search:hot:0"), eq("fallback"), any(Duration.class));

        assertEquals(List.of("fallback"), service.hotKeywords(null));
    }
}
