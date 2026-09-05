package com.feige.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.boot.test.mock.mockito.MockBean;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.user.service.SchoolService;
import java.util.List;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * API集成测试
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Tag("integration")
class ApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private SchoolService schoolService;

    @MockBean
    private PlateService plateService;

    @org.junit.jupiter.api.BeforeEach
    void stubPublicReadServices() {
        when(schoolService.getSchoolList(anyString())).thenReturn(List.of());
        when(plateService.getPlateList(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of());
    }

    @Test
    @DisplayName("获取RSA公钥-无认证")
    void testGetPublicKey() throws Exception {
        mockMvc.perform(get("/v1/auth/public-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    @DisplayName("获取学校列表-公开GET")
    void testGetSchools() throws Exception {
        mockMvc.perform(get("/v1/content/schools"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("获取板块列表-公开GET")
    void testGetPlates() throws Exception {
        mockMvc.perform(get("/v1/content/plates")
                        .param("schoolId", "1"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("发帖-未认证应返回401")
    void testPublishWithoutAuth() throws Exception {
        mockMvc.perform(post("/v1/content/publish"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("管理后台接口-未认证应返回401")
    void testAdminWithoutAuth() throws Exception {
        mockMvc.perform(get("/v1/admin/dashboard/stats"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(username = "integration-user", roles = "USER")
    @DisplayName("管理后台接口-已认证但无ADMIN角色应返回403")
    void testAdminWithNonAdminRole() throws Exception {
        mockMvc.perform(get("/v1/admin/dashboard/stats"))
                .andExpect(status().isForbidden());
    }
}
