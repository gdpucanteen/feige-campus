package com.feige.v2.web.rest.commerce;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.ErrandHandoffService;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffRow;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 交接收件箱（发现入口）交付面：只按 token 身份收窄，回执形状与订单交接视图同构。
 *
 * <p>这条端点的存在理由是"承接人确认前不是订单参与方"——没有它，受让骑手在 App 里看不到
 * 别人转来的单，交接前端就是死链。测试钉三件：列表映射、身份只取 token（不接受账号入参）、未认证 401。
 */
@DisplayName("跑腿交接收件箱：GET /errand/handoffs/incoming")
class V2ErrandHandoffInboxEndpointTest {

    private static final PublicId ORDER = V2CommerceEndpointHarness.ORDER;
    private static final PublicId FROM = V2CommerceEndpointHarness.RIDER;
    private static final PublicId TO = PublicId.parse("018f0000-0000-7000-8000-0000000000b2");
    private static final Instant T0 = V2CommerceEndpointHarness.T0;

    private ErrandHandoffService handoffs;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        handoffs = mock(ErrandHandoffService.class);
        mvc = V2CommerceEndpointHarness.mvc(new V2ErrandHandoffInboxController(handoffs),
                V2CommerceEndpointHarness.tenants());
    }

    @Test
    @DisplayName("返回给我的 OFFERED 交接（字段与订单交接视图同构），身份只取 token")
    void listsIncomingOffersForTokenIdentity() throws Exception {
        when(handoffs.incoming(anyLong(), eq(V2CommerceEndpointHarness.STUDENT)))
                .thenReturn(List.of(new HandoffRow(PublicId.random(), V2CommerceEndpointHarness.TENANT_A,
                        ORDER, FROM, TO, "ACCEPTED", null, T0, null, HandoffStatus.OFFERED, FROM, T0, T0, 1L)));

        mvc.perform(get("/api/v2/errand/handoffs/incoming")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].orderId").value(ORDER.value()))
                .andExpect(jsonPath("$.items[0].fromRider").value(FROM.value()))
                .andExpect(jsonPath("$.items[0].toRider").value(TO.value()))
                .andExpect(jsonPath("$.items[0].status").value("OFFERED"));

        verify(handoffs).incoming(V2CommerceEndpointHarness.TENANT_A, V2CommerceEndpointHarness.STUDENT);
    }

    @Test
    @DisplayName("没有要约时返回空表（不是 404）")
    void emptyInboxIsEmptyList() throws Exception {
        when(handoffs.incoming(anyLong(), eq(V2CommerceEndpointHarness.STUDENT))).thenReturn(List.of());

        mvc.perform(get("/api/v2/errand/handoffs/incoming")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    @DisplayName("未认证 401，不触服务")
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/errand/handoffs/incoming"))
                .andExpect(status().isUnauthorized());
        verify(handoffs, org.mockito.Mockito.never()).incoming(anyLong(), eq(V2CommerceEndpointHarness.STUDENT));
    }
}
