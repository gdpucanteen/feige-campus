package com.feige.v2.web.rest.commerce;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;

import com.feige.v2.identity.application.CampusAdminService;
import com.feige.v2.kernel.id.SchoolCampusId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 本校跑腿校区事实（M2-2）：campusId 由租户确定性派生、名称取自学校目录；
 * 目录里没有本校时只发 campusId，不编造名称。
 */
@DisplayName("跑腿校区事实交付面")
class V2ErrandCampusControllerTest {

    private final CampusAdminService campuses = mock(CampusAdminService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = V2CommerceEndpointHarness.mvc(new V2ErrandCampusController(campuses),
                V2CommerceEndpointHarness.tenants());
        when(campuses.publicDirectory()).thenReturn(List.of(
                new CampusAdminService.PublicCampus(202L, "别的大学", new BigDecimal("30.1"), new BigDecimal("120.2")),
                new CampusAdminService.PublicCampus(V2CommerceEndpointHarness.TENANT_A, "飞哥大学",
                        new BigDecimal("30.2"), new BigDecimal("120.3"))));
    }

    @Test
    @DisplayName("GET /errand/campus：返回本校学校级校区与真实校名")
    void returnsSchoolCampusAndName() throws Exception {
        mvc.perform(get("/api/v2/errand/campus")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.campusId")
                        .value(SchoolCampusId.of(V2CommerceEndpointHarness.TENANT_A).value()))
                .andExpect(jsonPath("$.name").value("飞哥大学"));
    }

    @Test
    @DisplayName("学校目录读不到本校名称：只发 campusId，不编造校区名")
    void omitsUnknownName() throws Exception {
        when(campuses.publicDirectory()).thenReturn(List.of());

        mvc.perform(get("/api/v2/errand/campus")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.campusId").isNotEmpty())
                .andExpect(jsonPath("$.name").doesNotExist());
    }

    @Test
    @DisplayName("未认证 ⇒ 401")
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/errand/campus")).andExpect(status().isUnauthorized());
    }
}
