package com.feige.web.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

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

    @Test
    @DisplayName("获取首页帖子列表-公开GET应成功")
    void testGetHomeContents() throws Exception {
        mockMvc.perform(get("/v1/content/home")
                        .param("page", "1")
                        .param("pageSize", "10")
                        .param("schoolId", "1"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("获取帖子详情-不存在的ID应返回错误")
    void testGetContentById_NotFound() throws Exception {
        mockMvc.perform(get("/v1/content/non-existent-id"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").exists());
    }

    @Test
    @DisplayName("获取学校列表-公开GET应成功")
    void testGetSchools() throws Exception {
        mockMvc.perform(get("/v1/content/schools"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("获取板块列表-携带schoolId应成功")
    void testGetPlates() throws Exception {
        mockMvc.perform(get("/v1/content/plates")
                        .param("schoolId", "1"))
                .andExpect(status().isOk());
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
