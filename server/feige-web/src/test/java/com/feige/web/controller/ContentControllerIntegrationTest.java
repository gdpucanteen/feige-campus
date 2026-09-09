package com.feige.web.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.HotPostService;
import com.feige.service.domain.content.service.PlateModeratorService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.user.service.SchoolService;
import com.feige.web.security.RateLimitAspect;
import java.util.List;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * P1新增: ContentController 集成测试
 * 覆盖: 首页帖子列表/帖子详情/发帖认证/板块列表
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Tag("integration")
class ContentControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean private ContentService contentService;
    @MockBean private SchoolService schoolService;
    @MockBean private PlateService plateService;
    @MockBean private HotPostService hotPostService;
    @MockBean private PlateModeratorService plateModeratorService;
    @MockBean private RateLimitAspect rateLimitAspect;

    @org.junit.jupiter.api.BeforeEach
    void stubControllerDependencies() {
        when(schoolService.getSchoolList(anyString())).thenReturn(List.of());
        when(plateService.getPlateList(anyInt(), anyInt())).thenReturn(List.of());
        when(contentService.getHomeContents(anyInt(), anyInt(), anyInt(), anyString(), anyString(), anyInt(), any()))
                .thenReturn(new Page<>(1, 10, 0));
        when(contentService.getContentById(anyString(), any())).thenReturn(null);
    }

    @Test
    @DisplayName("获取首页帖子列表-公开GET应成功")
    void testGetHomeContents() throws Exception {
        mockMvc.perform(get("/v1/content/home")
                        .param("page", "1")
                        .param("pageSize", "10")
                        .param("schoolId", "1"))
                .andExpect(status().isOk())
                // DIM-B3-6: 200 用例必须验响应体 — code=200 且 PageResult 分页契约（mock 空页 total=0）
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.list").isEmpty());
    }

    @Test
    @DisplayName("获取帖子详情-未认证应先返回401")
    void testGetContentById_NotFound() throws Exception {
        mockMvc.perform(get("/v1/content/non-existent-id"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    @DisplayName("获取学校列表-公开GET应成功")
    void testGetSchools() throws Exception {
        mockMvc.perform(get("/v1/content/schools"))
                .andExpect(status().isOk())
                // DIM-B3-6: 校验响应体契约（mock 返回空列表）
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @DisplayName("获取板块列表-携带schoolId应成功")
    void testGetPlates() throws Exception {
        mockMvc.perform(get("/v1/content/plates")
                        .param("schoolId", "1"))
                .andExpect(status().isOk())
                // DIM-B3-6: 校验响应体契约（mock 返回空列表）
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @DisplayName("受保护的历史帖子接口-未认证应返回401")
    void testHistoryRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/v1/content/history"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("发帖-未认证应返回401")
    void testPublishWithoutAuth() throws Exception {
        mockMvc.perform(post("/v1/content/publish")
                        .contentType("application/json")
                        .content("{\"title\":\"test\",\"contentText\":\"hello\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("删除帖子-未认证应返回401")
    void testDeleteWithoutAuth() throws Exception {
        mockMvc.perform(delete("/v1/content/c001"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("点赞帖子-未认证应返回401")
    void testLikeWithoutAuth() throws Exception {
        mockMvc.perform(post("/v1/content/c001/like"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("收藏帖子-未认证应返回401")
    void testCollectWithoutAuth() throws Exception {
        mockMvc.perform(post("/v1/content/c001/collect"))
                .andExpect(status().isUnauthorized());
    }
}
