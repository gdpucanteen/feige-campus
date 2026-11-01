package com.feige.v2.web.rest.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandContactService;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandHandoffService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.domain.errand.ErrandEvidence;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 跑腿履约联系/证据/收货码交付面：参与方联系窗口（缺省取对方、无骑手 hidden、非参与方 403、
 * 管理员必须点名 party）、contact-events 落当事人审计、证据按角色分集（参与方只看合格）、
 * 收货码重生成回新明文。所有资格规则都在应用服务里，这里证明交付层不越权放大也不漏拦。
 */
@DisplayName("跑腿履约交付面：联系窗口 / 联系事件 / 证据 / 收货码重生成")
class V2ErrandFulfillmentControllerTest {

    private static final PublicId EVIDENCE_ID = PublicId.random();
    private static final PublicId MEDIA = PublicId.random();

    private ErrandApplicationService errands;
    private ErrandContactService contacts;
    private ErrandEvidenceService evidence;
    private ErrandReceiptCodeService receiptCodes;
    private ErrandHandoffService handoffs;
    private AuditTrailPort audit;
    private com.feige.v2.platform.media.MediaApplicationService media;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        errands = mock(ErrandApplicationService.class);
        contacts = mock(ErrandContactService.class);
        evidence = mock(ErrandEvidenceService.class);
        receiptCodes = mock(ErrandReceiptCodeService.class);
        handoffs = mock(ErrandHandoffService.class);
        audit = mock(AuditTrailPort.class);
        media = mock(com.feige.v2.platform.media.MediaApplicationService.class);
        mvc = V2CommerceEndpointHarness.mvc(
                new V2ErrandFulfillmentController(errands, contacts, evidence, receiptCodes, handoffs, audit, media),
                V2CommerceEndpointHarness.tenants());
    }

    // ------------------------------------------------------------------ 联系窗口

    @Test
    @DisplayName("GET /{id}/contact：发布者缺省看骑手，窗口内返回真实号码与可见截止")
    void contactWithinWindowReturnsRealPhone() throws Exception {
        ErrandOrder accepted = acceptedErrandForStudent();
        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(accepted);
        when(contacts.participantContact(anyLong(), any(), any(), any())).thenReturn(
                new ErrandContactService.ContactView("13800005678", false, false,
                        V2CommerceEndpointHarness.T0.plusSeconds(3_600), true));

        mvc.perform(get("/api/v2/errand/orders/{id}/contact", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.party").value("RIDER"))
                .andExpect(jsonPath("$.phone").value("13800005678"))
                .andExpect(jsonPath("$.masked").value(false))
                .andExpect(jsonPath("$.hidden").value(false))
                .andExpect(jsonPath("$.visibleUntil").value("2026-03-01T01:00:00Z"))
                .andExpect(jsonPath("$.hasPhone").value(true))
                .andExpect(jsonPath("$.serverNow").exists());

        verify(contacts).participantContact(eq(V2CommerceEndpointHarness.TENANT_A),
                eq(V2CommerceEndpointHarness.ORDER), eq(V2CommerceEndpointHarness.RIDER), any());
    }

    @Test
    @DisplayName("GET /{id}/contact：还没人接单——骑手不存在是事实，下发 hidden 而不触碰号码目录")
    void contactWithoutRiderIsHidden() throws Exception {
        when(errands.findForParticipant(anyLong(), any(), any()))
                .thenReturn(V2CommerceEndpointHarness.publishedErrand());

        mvc.perform(get("/api/v2/errand/orders/{id}/contact", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.party").value("RIDER"))
                .andExpect(jsonPath("$.phone").doesNotExist())
                .andExpect(jsonPath("$.hidden").value(true))
                .andExpect(jsonPath("$.hasPhone").value(false));

        verifyNoInteractions(contacts);
    }

    @Test
    @DisplayName("GET /{id}/contact：非参与方 403，号码目录零交互")
    void contactForNonParticipantIsForbidden() throws Exception {
        when(errands.findForParticipant(anyLong(), any(), any()))
                .thenThrow(ErrorCode.ACCESS_DENIED.of("只有订单参与方可以读取该订单"));

        mvc.perform(get("/api/v2/errand/orders/{id}/contact", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer other-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        verifyNoInteractions(contacts);
    }

    @Test
    @DisplayName("GET /{id}/contact：管理员没有\"对方\"可推，缺 party 直接 400（敏感查看走 admin 端点）")
    void contactAdminMustNameParty() throws Exception {
        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(acceptedErrandForStudent());

        mvc.perform(get("/api/v2/errand/orders/{id}/contact", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verifyNoInteractions(contacts);
    }

    // ------------------------------------------------------------------ 联系事件

    @Test
    @DisplayName("POST /{id}/contact-events：COPY 落一条当事人监督审计（errand.contact.copy），回执带时刻")
    void contactEventWritesPartyAudit() throws Exception {
        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(acceptedErrandForStudent());

        mvc.perform(post("/api/v2/errand/orders/{id}/contact-events", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"action\":\"COPY\",\"party\":\"RIDER\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.action").value("COPY"))
                .andExpect(jsonPath("$.occurredAt").exists());

        ArgumentCaptor<StateMove> move = ArgumentCaptor.forClass(StateMove.class);
        verify(audit).record(move.capture());
        assertThat(move.getValue().action()).isEqualTo("errand.contact.copy");
        assertThat(move.getValue().reason()).isEqualTo("联系方式COPY");
        assertThat(move.getValue().aggregateId()).isEqualTo(V2CommerceEndpointHarness.ORDER);
        assertThat(move.getValue().operatorId()).isEqualTo(V2CommerceEndpointHarness.STUDENT);
        assertThat(move.getValue().operatorRole().name()).isEqualTo("STUDENT");
    }

    @Test
    @DisplayName("POST /{id}/contact-events：缺幂等键 400；非参与方（含管理员）403——两者都不落审计")
    void contactEventGuards() throws Exception {
        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(acceptedErrandForStudent());

        mvc.perform(post("/api/v2/errand/orders/{id}/contact-events", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"action\":\"CALL\",\"party\":\"PUBLISHER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/errand/orders/{id}/contact-events", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"action\":\"COPY\",\"party\":\"RIDER\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        verifyNoInteractions(audit);
    }

    // ------------------------------------------------------------------ 证据

    @Test
    @DisplayName("GET /{id}/evidence：参与方只拿合格（ACCEPTED）证据，拒绝原因整格不下发")
    void evidenceParticipantSeesOnlyQualified() throws Exception {
        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(acceptedErrandForStudent());
        when(evidence.visibleEvidence(anyLong(), any(), any()))
                .thenReturn(List.of(acceptedEvidence()));
        when(media.issueEvidenceReadUrl(V2CommerceEndpointHarness.TENANT_A, MEDIA))
                .thenReturn(new com.feige.v2.platform.port.BlobStorageGateway.SignedUrl(
                        "https://evidence.example/signed", V2CommerceEndpointHarness.T0.plusSeconds(60), "v1", "sig"));

        mvc.perform(get("/api/v2/errand/orders/{id}/evidence", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].evidenceId").value(EVIDENCE_ID.value()))
                .andExpect(jsonPath("$.items[0].stage").value("PICKUP"))
                .andExpect(jsonPath("$.items[0].mediaId").value(MEDIA.value()))
                .andExpect(jsonPath("$.items[0].status").value("ACCEPTED"))
                .andExpect(jsonPath("$.items[0].url").value("https://evidence.example/signed"))
                .andExpect(jsonPath("$.items[0].urlExpiresAt").value("2026-03-01T00:01:00Z"))
                .andExpect(jsonPath("$.items[0].rejectReason").doesNotExist())
                .andExpect(jsonPath("$.items[0].capturedAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.serverNow").exists());

        verify(evidence, never()).allEvidence(anyLong(), any());
    }

    @Test
    @DisplayName("GET /{id}/evidence：管理员看全量（含 REJECTED 与拒绝原因），不走参与方过滤")
    void evidenceAdminSeesAll() throws Exception {
        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(acceptedErrandForStudent());
        ErrandEvidence rejected = new ErrandEvidence(PublicId.random(), V2CommerceEndpointHarness.TENANT_A,
                V2CommerceEndpointHarness.ORDER, ErrandEvidenceStage.DELIVERY, MEDIA,
                V2CommerceEndpointHarness.RIDER, V2CommerceEndpointHarness.T0, "sha-2",
                ErrandEvidenceStatus.REJECTED, "图片模糊无法辨认",
                ErrandEvidence.VISIBILITY_PARTICIPANTS, V2CommerceEndpointHarness.T0.plusSeconds(86_400), 1L,
                V2CommerceEndpointHarness.T0, V2CommerceEndpointHarness.T0);
        when(evidence.allEvidence(V2CommerceEndpointHarness.TENANT_A, V2CommerceEndpointHarness.ORDER))
                .thenReturn(List.of(acceptedEvidence(), rejected));

        mvc.perform(get("/api/v2/errand/orders/{id}/evidence", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].status").value("REJECTED"))
                .andExpect(jsonPath("$.items[1].rejectReason").value("图片模糊无法辨认"));

        verify(evidence, never()).visibleEvidence(anyLong(), any(), any());
    }

    @Test
    @DisplayName("GET /{id}/evidence：非参与方 403（资格在 findForParticipant 一次判掉）")
    void evidenceForNonParticipantIsForbidden() throws Exception {
        when(errands.findForParticipant(anyLong(), any(), any()))
                .thenThrow(ErrorCode.ACCESS_DENIED.of("只有订单参与方可以读取该订单"));

        mvc.perform(get("/api/v2/errand/orders/{id}/evidence", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer other-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        verifyNoInteractions(evidence);
    }

    // ------------------------------------------------------------------ 收货码

    @Test
    @DisplayName("POST /{id}/receipt-code/regenerate：发布者重生成返回新明文（只出现一次），缺幂等键 400")
    void regenerateReceiptCode() throws Exception {
        when(receiptCodes.regenerateForPublisher(anyLong(), any(), any(), any())).thenReturn("2468");

        mvc.perform(post("/api/v2/errand/orders/{id}/receipt-code/regenerate",
                        V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("2468"))
                .andExpect(jsonPath("$.serverNow").exists());

        verify(receiptCodes).regenerateForPublisher(eq(V2CommerceEndpointHarness.TENANT_A),
                eq(V2CommerceEndpointHarness.ORDER), any(), any());

        mvc.perform(post("/api/v2/errand/orders/{id}/receipt-code/regenerate",
                        V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("全部路由：未认证一律 401")
    void routesRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v2/errand/orders/{id}/contact", V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/errand/orders/{id}/evidence", V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v2/errand/orders/{id}/receipt-code/regenerate",
                        V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(errands, contacts, evidence, receiptCodes, handoffs, audit);
    }

    // ------------------------------------------------------------------ 夹具

    /** 发布者=student-token 本人的已接单订单（骑手是另一个人），供参与方/缺省 party 分派使用。 */
    private static ErrandOrder acceptedErrandForStudent() {
        return V2CommerceEndpointHarness.errandOrder(ErrandOrderState.ACCEPTED,
                V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.RIDER,
                V2CommerceEndpointHarness.T0.plusSeconds(600));
    }

    private static ErrandEvidence acceptedEvidence() {
        return new ErrandEvidence(EVIDENCE_ID, V2CommerceEndpointHarness.TENANT_A,
                V2CommerceEndpointHarness.ORDER, ErrandEvidenceStage.PICKUP, MEDIA,
                V2CommerceEndpointHarness.RIDER, V2CommerceEndpointHarness.T0, "sha-1",
                ErrandEvidenceStatus.ACCEPTED, null, ErrandEvidence.VISIBILITY_PARTICIPANTS,
                V2CommerceEndpointHarness.T0.plusSeconds(86_400), 1L, V2CommerceEndpointHarness.T0,
                V2CommerceEndpointHarness.T0);
    }
}
