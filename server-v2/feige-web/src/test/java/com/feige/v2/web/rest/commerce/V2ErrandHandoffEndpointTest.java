package com.feige.v2.web.rest.commerce;

import java.time.Instant;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandContactService;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandHandoffService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffRow;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 骑手中转交接（6.1）交付面：发起 201 / 确认回执带换人事实 / 撤回 / 参与方查看（无 OPEN 行 404）、
 * 缺幂等键 400、资格失败（403/404/409）原样透出、status/stage 过词表闸下发、未认证 401。
 * 资格规则在 {@code ErrandHandoffService}（服务级测试另证），这里证明交付层不越权放大也不漏拦。
 */
@DisplayName("跑腿中转交接口：发起 / 确认 / 撤回 / 查看")
class V2ErrandHandoffEndpointTest {

    private static final PublicId ORDER = V2CommerceEndpointHarness.ORDER;
    private static final PublicId RIDER = V2CommerceEndpointHarness.RIDER;
    private static final PublicId NEW_RIDER = PublicId.parse("018f0000-0000-7000-8000-0000000000b2");
    private static final Instant T0 = V2CommerceEndpointHarness.T0;

    private ErrandHandoffService handoffs;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        handoffs = mock(ErrandHandoffService.class);
        mvc = V2CommerceEndpointHarness.mvc(new V2ErrandFulfillmentController(
                mock(ErrandApplicationService.class), mock(ErrandContactService.class),
                mock(ErrandEvidenceService.class), mock(ErrandReceiptCodeService.class),
                handoffs, mock(AuditTrailPort.class),
                mock(com.feige.v2.platform.media.MediaApplicationService.class)), V2CommerceEndpointHarness.tenants());
    }

    @Test
    @DisplayName("POST /{id}/handoff：201 返回 OFFERED 行（词表闸过 status/stage），发起人是 token 本人")
    void offerReturnsCreatedRow() throws Exception {
        HandoffRow row = offered();
        when(handoffs.offer(any(), any(), any(), any(), any())).thenReturn(row);

        mvc.perform(post("/api/v2/errand/orders/{id}/handoff", ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"toRider\":\"" + NEW_RIDER.value() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(row.id().value()))
                .andExpect(jsonPath("$.orderId").value(ORDER.value()))
                .andExpect(jsonPath("$.fromRider").value(RIDER.value()))
                .andExpect(jsonPath("$.toRider").value(NEW_RIDER.value()))
                .andExpect(jsonPath("$.stage").value("ACCEPTED"))
                .andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.evidenceMediaId").doesNotExist())
                .andExpect(jsonPath("$.toConfirmedAt").doesNotExist());

        verify(handoffs).offer(eq(V2CommerceEndpointHarness.student(V2CommerceEndpointHarness.STUDENT,
                V2CommerceEndpointHarness.TENANT_A)), eq(ORDER), eq(NEW_RIDER), isNull(), any());
    }

    @Test
    @DisplayName("POST /{id}/handoff：缺 Idempotency-Key 400，不触服务")
    void offerRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/errand/orders/{id}/handoff", ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"toRider\":\"" + NEW_RIDER.value() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(handoffs);
    }

    @Test
    @DisplayName("POST /{id}/handoff/confirm：200 回执带换人后订单事实；服务拒绝（非承接人 403）原样透出")
    void confirmReturnsTransferFacts() throws Exception {
        var locationConsent = new com.feige.v2.commerce.domain.errand.ErrandOrder.LocationConsent(
                1, "rider-location-consent-v1", T0, 30.6586D, 104.0634D, 20, T0);
        when(handoffs.buildLocationConsent(anyLong(), any(), any(Integer.class), any(String.class),
                any(Double.class), any(Double.class), any(Integer.class), any(Instant.class)))
                .thenReturn(locationConsent);
        when(handoffs.confirm(any(), any(), any(), any())).thenReturn(new ErrandHandoffService.Confirmation(
                confirmed(),
                V2CommerceEndpointHarness.errandOrder(
                        com.feige.v2.commerce.domain.errand.ErrandOrderState.ACCEPTED,
                        V2CommerceEndpointHarness.COUNTERPARTY, NEW_RIDER, T0.plusSeconds(600))));

        mvc.perform(post("/api/v2/errand/orders/{id}/handoff/confirm", ORDER.value())
                        .header("Authorization", "Bearer other-token")
                        .header("Idempotency-Key", "confirm-1")
                        .contentType("application/json")
                        .content("{\"consentVersion\":1,\"consentTextVersion\":\"rider-location-consent-v1\","
                                + "\"latitude\":30.6586,\"longitude\":104.0634,\"accuracyMeters\":20,"
                                + "\"capturedAt\":\"2026-03-01T00:00:00Z\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.toConfirmedAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.toConfirmedAt").exists());

        // 非承接人确认：服务层 403，交付层不放大也不吞
        doThrow(ErrorCode.ACCESS_DENIED.of("只有被指定的承接骑手可以确认交接"))
                .when(handoffs).confirm(any(), any(), any(), any());
        mvc.perform(post("/api/v2/errand/orders/{id}/handoff/confirm", ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "confirm-2")
                        .contentType("application/json")
                        .content("{\"consentVersion\":1,\"consentTextVersion\":\"rider-location-consent-v1\","
                                + "\"latitude\":30.6586,\"longitude\":104.0634,\"accuracyMeters\":20,"
                                + "\"capturedAt\":\"2026-03-01T00:00:00Z\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("POST /{id}/handoff/cancel：200 返回 CANCELLED 行（词表闸过 status）；撤回人是 token 本人")
    void cancelReturnsCancelledRow() throws Exception {
        when(handoffs.cancel(anyLong(), any(), any(), any())).thenReturn(cancelled());

        mvc.perform(post("/api/v2/errand/orders/{id}/handoff/cancel", ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "cancel-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.toConfirmedAt").doesNotExist());

        verify(handoffs).cancel(eq(V2CommerceEndpointHarness.TENANT_A), eq(ORDER),
                eq(V2CommerceEndpointHarness.STUDENT), any());
    }

    @Test
    @DisplayName("GET /{id}/handoff：参与方看到 OPEN 行；没有进行中的交接 404；非参与方 403")
    void getHandoffGuards() throws Exception {
        when(handoffs.openForParticipant(anyLong(), any(), any())).thenReturn(offered());
        mvc.perform(get("/api/v2/errand/orders/{id}/handoff", ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.toRider").value(NEW_RIDER.value()));

        // 前一条 thenThrow 活着时不能用 when() 再桩同一方法（内层调用会先命中旧桩）：
        // 重桩统一走 doThrow 形状。
        doThrow(ErrorCode.RESOURCE_NOT_FOUND.of("该订单没有进行中的交接"))
                .when(handoffs).openForParticipant(anyLong(), any(), any());
        mvc.perform(get("/api/v2/errand/orders/{id}/handoff", ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound());

        doThrow(ErrorCode.ACCESS_DENIED.of("只有订单参与方可以读取该交接"))
                .when(handoffs).openForParticipant(anyLong(), any(), any());
        mvc.perform(get("/api/v2/errand/orders/{id}/handoff", ORDER.value())
                        .header("Authorization", "Bearer other-token"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("全部交接路由：未认证一律 401")
    void routesRequireAuthentication() throws Exception {
        mvc.perform(post("/api/v2/errand/orders/{id}/handoff", ORDER.value())
                        .contentType("application/json").content("{\"toRider\":\"" + NEW_RIDER.value() + "\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v2/errand/orders/{id}/handoff/confirm", ORDER.value()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v2/errand/orders/{id}/handoff/cancel", ORDER.value()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/errand/orders/{id}/handoff", ORDER.value()))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(handoffs);
    }

    // ------------------------------------------------------------------ 夹具

    private static HandoffRow offered() {
        return new HandoffRow(PublicId.random(), V2CommerceEndpointHarness.TENANT_A, ORDER, RIDER, NEW_RIDER,
                "ACCEPTED", null, T0, null, HandoffStatus.OFFERED, RIDER, T0, T0, 1L);
    }

    private static HandoffRow confirmed() {
        return new HandoffRow(PublicId.random(), V2CommerceEndpointHarness.TENANT_A, ORDER, RIDER, NEW_RIDER,
                "ACCEPTED", null, T0, T0, HandoffStatus.CONFIRMED, RIDER, T0, T0, 2L);
    }

    private static HandoffRow cancelled() {
        return new HandoffRow(PublicId.random(), V2CommerceEndpointHarness.TENANT_A, ORDER, RIDER, NEW_RIDER,
                "ACCEPTED", null, T0, null, HandoffStatus.CANCELLED, RIDER, T0, T0, 2L);
    }
}
