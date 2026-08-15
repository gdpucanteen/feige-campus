package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.SearchService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("搜索控制器测试")
class SearchControllerTest {

    @InjectMocks
    private SearchController searchController;

    @Mock
    private SearchService searchService;

    @Mock
    private HttpServletRequest request;

    @Test
    @DisplayName("正常场景 - 帖子搜索成功")
    void testSearchContent_success() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(searchService.searchContent("test", 1, 1, 10, null, null))
                .thenReturn(Map.of("contents", List.of(), "total", 0));

        CommonResult<?> result = searchController.searchContent("test", 1, 10, null, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - schoolId为null时使用0")
    void testSearchContent_schoolIdNull() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(searchService.searchContent("test", 0, 1, 10, null, null))
                .thenReturn(Map.of("contents", List.of(), "total", 0));

        CommonResult<?> result = searchController.searchContent("test", 1, 10, null, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 用户发帖搜索")
    void testSearchUserContent_success() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Content>(1, 10);
        when(searchService.searchUserContent("user001", 1, 1, 10)).thenReturn(page);

        CommonResult<?> result = searchController.searchUserContent("user001", 1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 时光机搜索")
    void testSearchHistory_success() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Content>(1, 10);
        when(searchService.searchHistory(1, 1, 10, 0, null)).thenReturn(page);

        CommonResult<?> result = searchController.searchHistory(1, 10, 0, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 搜索建议(自动补全)")
    void testSuggest_success() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(searchService.suggest("te", 1)).thenReturn(List.of("test", "tea"));

        CommonResult<List<String>> result = searchController.suggest("te", request);

        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().size());
    }

    @Test
    @DisplayName("正常场景 - 热门搜索词")
    void testHotKeywords_success() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(searchService.hotKeywords(1)).thenReturn(List.of("热门", "推荐"));

        CommonResult<List<String>> result = searchController.hotKeywords(request);

        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().size());
    }

    @Test
    @DisplayName("边界条件 - 热门搜索词schoolId为null")
    void testHotKeywords_schoolIdNull() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(searchService.hotKeywords(null)).thenReturn(List.of());

        CommonResult<List<String>> result = searchController.hotKeywords(request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 搜索建议为空")
    void testSuggest_empty() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(searchService.suggest("xyz", null)).thenReturn(List.of());

        CommonResult<List<String>> result = searchController.suggest("xyz", request);

        assertEquals(200, result.getCode());
        assertTrue(result.getData().isEmpty());
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("边界条件 - 用户发帖搜索schoolId为null时使用0")
    void testSearchUserContent_schoolIdNull() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Content>(1, 10);
        when(searchService.searchUserContent("user001", 0, 1, 10)).thenReturn(page);

        CommonResult<?> result = searchController.searchUserContent("user001", 1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 时光机搜索schoolId为null时使用0")
    void testSearchHistory_schoolIdNull() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Content>(1, 10);
        when(searchService.searchHistory(0, 1, 10, 0, null)).thenReturn(page);

        CommonResult<?> result = searchController.searchHistory(1, 10, 0, null, request);

        assertEquals(200, result.getCode());
    }
}
