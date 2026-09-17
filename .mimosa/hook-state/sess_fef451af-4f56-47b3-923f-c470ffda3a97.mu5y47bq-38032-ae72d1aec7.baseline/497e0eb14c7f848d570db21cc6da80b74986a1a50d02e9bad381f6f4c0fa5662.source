package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.HotPostService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.user.service.SchoolService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * V10-1(P1)修复回归: 首页 hot/recommend 缓存仅"默认首页形态"（不带 plateId 且 contentType=-1）
 * 读写 — 缓存键 homeCacheKey 只含 (requestType, schoolId, pageSize)，若带维度请求也读写该键，
 * 匿名调用方可把过滤子集写进默认首页键投毒全校 60s。本测试锁定：
 * ① 默认形态第一页命中缓存时不查 DB；② 带任一维度（plateId/contentType）不读也不写缓存；
 * ③ 空结果负缓存 TTL=30s、非空 60s。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("首页列表缓存-默认形态收敛(V10-1)")
class ContentControllerHomeCacheTest {

    private static final String DEFAULT_HOT_KEY = "content:home:hot:1:10";

    @Mock private ContentService contentService;
    @Mock private SchoolService schoolService;
    @Mock private PlateService plateService;
    @Mock private HotPostService hotPostService;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;
    @InjectMocks private ContentController controller;

    private HttpServletRequest anonymousRequest() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);
        when(request.getAttribute("schoolId")).thenReturn(1);
        return request;
    }

    /** 与控制器写缓存同一形状的 mapper（含 jsr310 模块，Content.createTime 是 LocalDateTime） */
    private static final com.fasterxml.jackson.databind.ObjectMapper TEST_MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper()
                    .findAndRegisterModules()
                    .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static String asJson(PageResult<Content> result) throws Exception {
        return TEST_MAPPER.writeValueAsString(result);
    }

    private static Page<Content> singlePostPage() {
        Page<Content> page = new Page<>(1, 10);
        page.setTotal(1);
        Content c = new Content();
        c.setContentId("c1");
        // 真实 DB 行 createTime 非空（LocalDateTime）— 锁定缓存序列化必须注册 jsr310 模块
        c.setCreateTime(java.time.LocalDateTime.of(2026, 9, 16, 12, 0));
        page.setRecords(java.util.List.of(c));
        return page;
    }

    @Test
    @DisplayName("默认形态(无plateId/contentType=-1)-缓存命中时不查DB且直接返回缓存结果")
    void defaultShape_cacheHit_skipsDb() throws Exception {
        Content cachedPost = new Content();
        cachedPost.setContentId("c-cache");
        cachedPost.setCreateTime(java.time.LocalDateTime.of(2026, 9, 16, 12, 0));
        PageResult<Content> cached = PageResult.of(java.util.List.of(cachedPost), 1, 1, 10);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(DEFAULT_HOT_KEY)).thenReturn(asJson(cached));

        CommonResult<PageResult<Content>> result = controller.getHomeContents(
                1, 10, "", "hot", -1, null, null, anonymousRequest());

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
        assertEquals("c-cache", result.getData().getList().get(0).getContentId());
        verify(contentService, never()).getHomeContents(anyInt(), anyInt(), anyInt(), anyString(), anyString(), anyInt(), any());
    }

    @Test
    @DisplayName("默认形态-缓存未命中时查DB并回写60s缓存")
    void defaultShape_cacheMiss_writes60sTtl() {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(DEFAULT_HOT_KEY)).thenReturn(null);
        when(contentService.getHomeContents(1, 10, 1, "", "hot", -1, null)).thenReturn(singlePostPage());

        CommonResult<PageResult<Content>> result = controller.getHomeContents(
                1, 10, "", "hot", -1, null, null, anonymousRequest());

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getList().size());
        verify(valueOps).set(eq(DEFAULT_HOT_KEY), anyString(), eq(Duration.ofSeconds(60)));
    }

    @Test
    @DisplayName("带contentType维度-不读缓存直查DB且不写缓存(防投毒)")
    void filteredContentType_bypassesCache() {
        when(contentService.getHomeContents(1, 10, 1, "", "hot", 2, null)).thenReturn(singlePostPage());

        CommonResult<PageResult<Content>> result = controller.getHomeContents(
                1, 10, "", "hot", 2, null, null, anonymousRequest());

        assertEquals(200, result.getCode());
        verify(valueOps, never()).get(anyString());
        verify(valueOps, never()).set(anyString(), anyString(), any(Duration.class));
        verify(contentService).getHomeContents(1, 10, 1, "", "hot", 2, null);
    }

    @Test
    @DisplayName("带plateId维度-不读缓存直查DB且不写缓存(防投毒)")
    void filteredPlate_bypassesCache() {
        when(contentService.getHomeContents(1, 10, 1, "plate01", "recommend", -1, null)).thenReturn(singlePostPage());

        CommonResult<PageResult<Content>> result = controller.getHomeContents(
                1, 10, "plate01", "recommend", -1, null, null, anonymousRequest());

        assertEquals(200, result.getCode());
        verify(valueOps, never()).get(anyString());
        verify(valueOps, never()).set(anyString(), anyString(), any(Duration.class));
        verify(contentService).getHomeContents(1, 10, 1, "plate01", "recommend", -1, null);
    }

    @Test
    @DisplayName("默认形态空结果-写30s负缓存防穿透")
    void defaultShape_emptyResult_writes30sNegativeCache() {
        Page<Content> emptyPage = new Page<>(1, 10);
        emptyPage.setTotal(0);
        emptyPage.setRecords(java.util.List.of());
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(DEFAULT_HOT_KEY)).thenReturn(null);
        when(contentService.getHomeContents(1, 10, 1, "", "hot", -1, null)).thenReturn(emptyPage);

        CommonResult<PageResult<Content>> result = controller.getHomeContents(
                1, 10, "", "hot", -1, null, null, anonymousRequest());

        assertEquals(200, result.getCode());
        assertTrue(result.getData().getList().isEmpty());
        verify(valueOps).set(eq(DEFAULT_HOT_KEY), anyString(), eq(Duration.ofSeconds(30)));
    }
}
