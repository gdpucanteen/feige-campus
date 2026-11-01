package com.feige.v2.web.rest.content;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.feige.v2.identity.application.CampusAdminService;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.web.rest.campus.V2AccountAppealController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 账号封禁申诉（公开写）：学校白名单、幂等头、内容加密落库的参数形状；
 * 不查账号存在性、不向匿名调用方区分"学校不存在/已停用"。
 */
@DisplayName("账号封禁申诉交付面")
class V2AccountAppealControllerTest {

    private static final String IDEM = "appeal-20261031-a1b2";

    private OperationApplicationService operations;
    private CampusAdminService campuses;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        operations = mock(OperationApplicationService.class);
        campuses = mock(CampusAdminService.class);
        when(campuses.publicDirectory()).thenReturn(List.of(
                new CampusAdminService.PublicCampus(V2ContentEndpointHarness.TENANT_A, "飞哥大学", null, null)));
        mvc = V2ContentEndpointHarness.mvc(new V2AccountAppealController(operations, campuses),
                V2ContentEndpointHarness.tenants());
    }

    @Test
    @DisplayName("公开提交：无 Authorization 也可受理；标识进加密正文，账号列留空")
    void acceptsAnonymousAppeal() throws Exception {
        FeedbackTicket ticket = FeedbackTicket.open(com.feige.v2.kernel.id.PublicId.random(),
                V2ContentEndpointHarness.TENANT_A, null, "APPEAL", "账号申诉", null,
                V2ContentEndpointHarness.T0);
        when(operations.submitFeedback(anyLong(), any(), eq("APPEAL"), any(), any())).thenReturn(ticket);

        mvc.perform(post("/api/v2/account-appeals")
                        .header("Idempotency-Key", IDEM)
                        .contentType("application/json")
                        .content("{\"homeSchoolId\":\"" + V2ContentEndpointHarness.TENANT_A + "\","
                                + "\"identifier\":\"13800001111\",\"detail\":\"账号被误封，请复核处理\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ticketId").value(ticket.id().value()))
                .andExpect(jsonPath("$.state").value("OPEN"))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T00:00:00Z"));

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(operations).submitFeedback(eq(V2ContentEndpointHarness.TENANT_A), eq(null), eq("APPEAL"),
                detail.capture(), eq(null));
        org.assertj.core.api.Assertions.assertThat(detail.getValue())
                .contains("登录标识：13800001111")
                .contains("账号被误封，请复核处理");
    }

    @Test
    @DisplayName("未知/停用学校与非法 schoolId：统一 400，不落工单、不透露学校是否存在")
    void rejectsUnknownOrMalformedSchool() throws Exception {
        mvc.perform(post("/api/v2/account-appeals")
                        .header("Idempotency-Key", IDEM)
                        .contentType("application/json")
                        .content("{\"homeSchoolId\":\"999\",\"identifier\":\"13800001111\","
                                + "\"detail\":\"账号被误封，请复核处理\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/account-appeals")
                        .header("Idempotency-Key", IDEM)
                        .contentType("application/json")
                        .content("{\"homeSchoolId\":\"abc\",\"identifier\":\"13800001111\","
                                + "\"detail\":\"账号被误封，请复核处理\"}"))
                .andExpect(status().isBadRequest());
        verify(operations, never()).submitFeedback(anyLong(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("缺 Idempotency-Key / 标识过短：400，不落工单")
    void requiresKeyAndValidIdentifier() throws Exception {
        mvc.perform(post("/api/v2/account-appeals")
                        .contentType("application/json")
                        .content("{\"homeSchoolId\":\"" + V2ContentEndpointHarness.TENANT_A + "\","
                                + "\"identifier\":\"13800001111\",\"detail\":\"账号被误封，请复核处理\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/v2/account-appeals")
                        .header("Idempotency-Key", IDEM)
                        .contentType("application/json")
                        .content("{\"homeSchoolId\":\"" + V2ContentEndpointHarness.TENANT_A + "\","
                                + "\"identifier\":\"123\",\"detail\":\"账号被误封，请复核处理\"}"))
                .andExpect(status().isBadRequest());
        verify(operations, never()).submitFeedback(anyLong(), any(), any(), any(), any());
    }
}
