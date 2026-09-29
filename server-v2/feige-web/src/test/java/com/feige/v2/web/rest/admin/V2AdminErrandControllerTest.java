package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.AdminDisputeDetail;
import com.feige.v2.commerce.application.ErrandApplicationService.AdminListFilter;
import com.feige.v2.commerce.application.ErrandApplicationService.PhoneWindowView;
import com.feige.v2.commerce.application.ErrandContactService;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
import com.feige.v2.commerce.domain.errand.ErrandDisputeStatus;
import com.feige.v2.commerce.domain.errand.ErrandEvidence;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminAuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 后台跑腿工作台交付面：列表/救援队列的租户谓词与筛选透传、单单详情五段事实、
 * 两个敏感动作的审计闭环（联系方式查看理由必填且落 ERRAND_CONTACT_VIEW、收货码重置审批必带且落
 * RECEIPT_CODE_RESET）。响应里绝不出现收货码哈希/密文，审计摘要绝不携带手机号。
 */
@DisplayName("后台跑腿工作台：列表 / 救援队列 / 详情 / 敏感查看 / 收货码重置")
class V2AdminErrandControllerTest {

    private static final PublicId ORDER_ID = PublicId.random();
    private static final PublicId PUBLISHER_ID = PublicId.random();
    private static final PublicId USER_ID = PublicId.random();
    private static final PublicId APPROVAL_ID = PublicId.random();

    private ErrandApplicationService errands;
    private ErrandEvidenceService evidence;
    private ErrandLocationService locations;
    private ErrandContactService contacts;
    private ErrandReceiptCodeService receiptCodes;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;

    private InMemoryErrandConfigStore configStore;

    @BeforeEach
    void setUp() {
        errands = mock(ErrandApplicationService.class);
        evidence = mock(ErrandEvidenceService.class);
        locations = mock(ErrandLocationService.class);
        contacts = mock(ErrandContactService.class);
        receiptCodes = mock(ErrandReceiptCodeService.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        configStore = new InMemoryErrandConfigStore();
        com.feige.v2.commerce.application.ErrandFulfillmentConfigService configs =
                new com.feige.v2.commerce.application.ErrandFulfillmentConfigService(
                        configStore, TimeProvider.fixed(V2AdminEndpointHarness.T0),
                        com.feige.v2.kernel.tx.UnitOfWork.passthrough());
        mvc = V2AdminEndpointHarness.mvc(new V2AdminErrandController(errands, evidence, locations, contacts,
                receiptCodes, configs, V2AdminEndpointHarness.adminAudit(audit),
                TimeProvider.fixed(V2AdminEndpointHarness.T0)), V2AdminEndpointHarness.tenants());
    }

    // ------------------------------------------------------------------ 列表与救援队列

    @Test
    @DisplayName("GET /orders：租户谓词取自令牌（平台管理员也不跨校），pendingConfirmation/词表筛选原样透传")
    void listUsesTokenTenantAndPassesFilters() throws Exception {
        when(errands.adminPage(anyLong(), any(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(rowOrder()), "cursor-2", true));

        mvc.perform(get("/api/v2/admin/errand/orders")
                        .header("Authorization", "Bearer admin-token")
                        .param("state", "DELIVERED_AWAITING_CONFIRMATION")
                        .param("pendingConfirmation", "true")
                        .param("disputeOpen", "true")
                        // schoolId 不是本控制器的参数：出现在查询串里也不改变租户谓词
                        .param("schoolId", String.valueOf(V2AdminEndpointHarness.TENANT_B))
                        .param("limit", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(ORDER_ID.value()))
                .andExpect(jsonPath("$.items[0].state").value("DELIVERED_AWAITING_CONFIRMATION"))
                .andExpect(jsonPath("$.items[0].blockReason").value("NONE"))
                .andExpect(jsonPath("$.items[0].riskLevel").value("LOW"))
                .andExpect(jsonPath("$.items[0].disputeStatus").value("NONE"))
                .andExpect(jsonPath("$.items[0].rewardAmountMinor").value(2000))
                .andExpect(jsonPath("$.items[0].currency").value("CNY"))
                .andExpect(jsonPath("$.items[0].version").value(7))
                .andExpect(jsonPath("$.nextCursor").value("cursor-2"))
                .andExpect(jsonPath("$.hasMore").value(true));

        ArgumentCaptor<Long> tenant = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<AdminListFilter> filter = ArgumentCaptor.forClass(AdminListFilter.class);
        verify(errands).adminPage(tenant.capture(), filter.capture(), isNull(), eq(50));
        assertThat(tenant.getValue()).as("租户谓词一律 actor.tenantId()").isEqualTo(
                V2AdminEndpointHarness.TENANT_A);
        assertThat(filter.getValue().state()).isEqualTo("DELIVERED_AWAITING_CONFIRMATION");
        assertThat(filter.getValue().pendingConfirmation()).isTrue();
        assertThat(filter.getValue().disputeOpen()).isTrue();
        assertThat(filter.getValue().now()).isEqualTo(V2AdminEndpointHarness.T0);
    }

    @Test
    @DisplayName("GET /orders：词表外的筛选值当场 400，不进应用服务")
    void listRejectsUnknownVocabulary() throws Exception {
        mvc.perform(get("/api/v2/admin/errand/orders")
                        .header("Authorization", "Bearer admin-token")
                        .param("state", "NOT_A_STATE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(errands);
    }

    @Test
    @DisplayName("GET /rescue-queue：reason 与租户进读用例谓词，行形状与列表一致")
    void rescueQueuePassesTenantAndReason() throws Exception {
        when(errands.rescueQueue(anyLong(), any(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(rowOrder()), null, false));

        mvc.perform(get("/api/v2/admin/errand/rescue-queue")
                        .header("Authorization", "Bearer admin-token")
                        .param("blockReason", "USER_DISPUTE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(ORDER_ID.value()))
                .andExpect(jsonPath("$.hasMore").value(false));

        verify(errands).rescueQueue(eq(V2AdminEndpointHarness.TENANT_A), eq("USER_DISPUTE"), isNull(),
                eq(20));
    }

    // ------------------------------------------------------------------ 单单详情

    @Test
    @DisplayName("GET /orders/{id}：行全字段 + 证据全量 + 争议明细 + 定位/手机窗口/收货码计数；计数投影无哈希字段")
    void detailAggregatesAllFacts() throws Exception {
        when(errands.orderForAdmin(V2AdminEndpointHarness.TENANT_A, ORDER_ID)).thenReturn(rowOrder());
        PublicId evidenceId = PublicId.random();
        when(evidence.allEvidence(V2AdminEndpointHarness.TENANT_A, ORDER_ID)).thenReturn(List.of(
                new ErrandEvidence(evidenceId, V2AdminEndpointHarness.TENANT_A, ORDER_ID,
                        ErrandEvidenceStage.DELIVERY, PublicId.random(), PUBLISHER_ID,
                        V2AdminEndpointHarness.T0, "sha-1", ErrandEvidenceStatus.REJECTED, "照片与订单无关",
                        ErrandEvidence.VISIBILITY_PARTICIPANTS,
                        V2AdminEndpointHarness.T0.plusSeconds(86_400), 1L, V2AdminEndpointHarness.T0,
                        V2AdminEndpointHarness.T0)));
        when(errands.adminDispute(V2AdminEndpointHarness.TENANT_A, ORDER_ID)).thenReturn(Optional.of(
                new AdminDisputeDetail("AWAITING_CONFIRMATION",
                        new ErrandOrder.Dispute(ErrandDisputeStatus.OPEN, "NOT_DELIVERED", "没收到货",
                                PUBLISHER_ID, V2AdminEndpointHarness.T0, null, null), null)));
        when(locations.summary(anyLong(), any(), any())).thenReturn(new ErrandLocationService.LocationSummary(
                "ACTIVE", null, 30.658D, 104.063D, V2AdminEndpointHarness.T0, V2AdminEndpointHarness.T0,
                V2AdminEndpointHarness.T0.plusSeconds(86_400), true));
        when(errands.phoneWindow(V2AdminEndpointHarness.TENANT_A, ORDER_ID)).thenReturn(Optional.of(
                new PhoneWindowView(V2AdminEndpointHarness.T0.plusSeconds(1_800), null)));
        when(errands.receiptStatus(V2AdminEndpointHarness.TENANT_A, ORDER_ID)).thenReturn(Optional.of(
                new ErrandReceiptCodeService.ReceiptStatus(2, 5, null, 1)));

        MvcResult result = mvc
                .perform(get("/api/v2/admin/errand/orders/{id}", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ORDER_ID.value()))
                .andExpect(jsonPath("$.evidence[0].evidenceId").value(evidenceId.value()))
                .andExpect(jsonPath("$.evidence[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.evidence[0].rejectReason").value("照片与订单无关"))
                .andExpect(jsonPath("$.evidence[0].uploadedBy").exists())
                .andExpect(jsonPath("$.dispute.kind").value("AWAITING_CONFIRMATION"))
                .andExpect(jsonPath("$.dispute.status").value("OPEN"))
                .andExpect(jsonPath("$.dispute.description").value("没收到货"))
                .andExpect(jsonPath("$.location.status").value("ACTIVE"))
                .andExpect(jsonPath("$.location.consented").value(true))
                .andExpect(jsonPath("$.phoneWindow.visibleUntil").value("2026-03-01T00:30:00Z"))
                .andExpect(jsonPath("$.receipt.attempts").value(2))
                .andExpect(jsonPath("$.receipt.maxAttempts").value(5))
                .andExpect(jsonPath("$.receipt.resetCount").value(1))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        // 收货码计数投影只有四个白名单字段：哈希/盐/密文的任何字段名都不得出现。
        assertThat(body).contains("\"attempts\"").doesNotContain("hash", "salt", "ciphertext", "codeHash");
    }

    // ------------------------------------------------------------------ 敏感查看联系方式

    @Test
    @DisplayName("POST /orders/{id}/contact：理由为空直接 400，不读号码、不落审计")
    void adminContactRequiresReason() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/contact", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value() + "\",\"reason\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(audit.appended).isEmpty();
        verifyNoInteractions(contacts);
    }

    @Test
    @DisplayName("POST /orders/{id}/contact：返回手机号与审计回执；审计摘要不携带手机号")
    void adminContactWritesAuditAndReturnsPhone() throws Exception {
        when(contacts.adminContactView(anyLong(), any(), any(), any())).thenReturn(
                new ErrandContactService.ContactView("13800005678", false, false, null, true));

        mvc.perform(post("/api/v2/admin/errand/orders/{id}/contact", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"reason\":\"用户投诉需要核实配送对话\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value("13800005678"))
                .andExpect(jsonPath("$.masked").value(false))
                .andExpect(jsonPath("$.hidden").value(false))
                .andExpect(jsonPath("$.auditLogId").value(audit.appended.get(0).id().value()))
                .andExpect(jsonPath("$.occurredAt").value("2026-03-01T00:00:00Z"));

        assertThat(audit.appended).hasSize(1);
        var entry = audit.appended.get(0);
        assertThat(entry.action()).isEqualTo(AdminAuditService.SensitiveAction.ERRAND_CONTACT_VIEW.actionCode());
        assertThat(entry.targetType()).isEqualTo("errand_order");
        assertThat(entry.targetId()).isEqualTo(ORDER_ID);
        assertThat(entry.reason()).isEqualTo("用户投诉需要核实配送对话");
        assertThat(String.valueOf(entry.afterSummary())).as("审计摘要绝不携带手机号").doesNotContain("138");
    }

    // ------------------------------------------------------------------ 收货码重置

    @Test
    @DisplayName("POST /orders/{id}/receipt-code/reset：缺审批引用 409，领域零交互、不落审计")
    void receiptResetRequiresApproval() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/receipt-code/reset", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-reset-0")
                        .contentType("application/json")
                        .content("{\"reason\":\"骑手反馈收货码失效\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADMIN_ACTION_REQUIRES_APPROVAL"));

        verifyNoInteractions(receiptCodes);
        assertThat(audit.appended).isEmpty();
    }

    @Test
    @DisplayName("POST /orders/{id}/receipt-code/reset：重置 + RECEIPT_CODE_RESET 审计一行，回执 APPLIED")
    void receiptResetAppliesAndAudits() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/receipt-code/reset", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-reset-1")
                        .contentType("application/json")
                        .content("{\"reason\":\"骑手反馈收货码失效\",\"approvalId\":\"" + APPROVAL_ID.value()
                                + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(ORDER_ID.value()))
                .andExpect(jsonPath("$.action").value("RECEIPT_CODE_RESET"))
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.auditLogId").value(audit.appended.get(0).id().value()))
                .andExpect(jsonPath("$.tenantId").value("101"))
                .andExpect(jsonPath("$.occurredAt").value("2026-03-01T00:00:00Z"));

        verify(receiptCodes).adminReset(V2AdminEndpointHarness.TENANT_A, ORDER_ID);
        assertThat(audit.appended).hasSize(1);
        var entry = audit.appended.get(0);
        assertThat(entry.action()).isEqualTo(AdminAuditService.SensitiveAction.RECEIPT_CODE_RESET.actionCode());
        assertThat(entry.approvalRef()).isEqualTo(APPROVAL_ID.value());
        assertThat(entry.reason()).isEqualTo("骑手反馈收货码失效");
    }

    @Test
    @DisplayName("全部路由：学生角色 403（管理端闸门），不触应用服务")
    void routesRequireAdminRole() throws Exception {
        mvc.perform(get("/api/v2/admin/errand/orders").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v2/admin/errand/orders/{id}", ORDER_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v2/admin/errand/rescue-queue")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(errands);
    }

    // ------------------------------------------------------------------ 配置中心（E08）

    @Test
    @DisplayName("POST /config/drafts → 201；非法 payload（DISABLED 带最少张数）→ 422")
    void configDraftValidation() throws Exception {
        String valid = """
                {"pickupEvidenceReq":"REQUIRED","pickupEvidenceMin":1,"pickupEvidenceMax":3,
                 "deliveryEvidenceReq":"REQUIRED","deliveryEvidenceMin":1,"deliveryEvidenceMax":3,
                 "phoneVisibleMinutes":30,"autoCompleteHours":48,"receiptCodeMaxAttempts":5,
                 "evidenceRetentionDays":180,"postSaleWindowDays":7,"riskExempt":false,
                 "changeReason":"初版配置"}""";
        mvc.perform(post("/api/v2/admin/errand/config/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "018f0000-0000-7000-8000-0000000000aa")
                        .contentType("application/json").content(valid))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.status").value("DRAFT"));

        mvc.perform(post("/api/v2/admin/errand/config/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "018f0000-0000-7000-8000-0000000000ab")
                        .contentType("application/json").content(valid
                                .replace("\"pickupEvidenceReq\":\"REQUIRED\",\"pickupEvidenceMin\":1",
                                        "\"pickupEvidenceReq\":\"DISABLED\",\"pickupEvidenceMin\":1")))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    @DisplayName("发布走审批+审计；看板返回 published/drafts/history 三段")
    void configPublishAndBoard() throws Exception {
        String draft = """
                {"pickupEvidenceReq":"REQUIRED","pickupEvidenceMin":1,"pickupEvidenceMax":3,
                 "deliveryEvidenceReq":"REQUIRED","deliveryEvidenceMin":1,"deliveryEvidenceMax":3,
                 "phoneVisibleMinutes":30,"autoCompleteHours":48,"receiptCodeMaxAttempts":5,
                 "evidenceRetentionDays":180,"postSaleWindowDays":7,"riskExempt":false,
                 "changeReason":"v1 配置"}""";
        mvc.perform(post("/api/v2/admin/errand/config/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "018f0000-0000-7000-8000-0000000000ac")
                        .contentType("application/json").content(draft))
                .andExpect(status().isCreated());
        // 看板：drafts 有 1 条，published 为 null
        mvc.perform(get("/api/v2/admin/errand/config")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.published").doesNotExist())
                .andExpect(jsonPath("$.drafts.length()").value(1));

        mvc.perform(post("/api/v2/admin/errand/config/drafts/"
                        + draftIdOfFirstStoreEntry() + "/publish")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "018f0000-0000-7000-8000-0000000000ad")
                        .contentType("application/json")
                        .content("{\"approvalId\":\"018f0000-0000-7000-8000-0000000000ae\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        mvc.perform(get("/api/v2/admin/errand/config")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.published.version").value(1))
                .andExpect(jsonPath("$.drafts.length()").value(0))
                .andExpect(jsonPath("$.history.length()").value(1));
    }

    /** 从测试内存 store 里取刚才落下的草稿 id（MockMvc 响应也带 id，但直接读 store 更直接）。 */
    private String draftIdOfFirstStoreEntry() {
        return configStore.idOfFirst();
    }

    // ------------------------------------------------------------------ 夹具

    /**
     * 行事实替身：按 accessor 名喂 rowOf/详情映射读到的最小事实集（answer 一次成型，
     * 避免 {@code when()} 打桩期间再碰 mock 的 UnfinishedStubbing 坑）。
     */
    private static ErrandOrder rowOrder() {
        Map<String, Object> facts = new java.util.HashMap<>();
        facts.put("orderId", ORDER_ID);
        facts.put("tenantId", V2AdminEndpointHarness.TENANT_A);
        facts.put("orderNo", "E20260301-0001");
        facts.put("orderState", ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION);
        facts.put("completion", null);
        facts.put("blockReason", ErrandAutoCompletionBlockReason.NONE);
        facts.put("riskLevel", ErrandRiskLevel.LOW);
        facts.put("dispute", ErrandOrder.Dispute.none());
        facts.put("autoCompleteDeadlineAt", V2AdminEndpointHarness.T0.plusSeconds(86_400));
        facts.put("deliveredAt", V2AdminEndpointHarness.T0);
        facts.put("completedAt", null);
        facts.put("publisherId", PUBLISHER_ID);
        facts.put("riderId", null);
        facts.put("fee", Money.ofCnyMinor(2_000L));
        facts.put("closeKind", null);
        facts.put("createdAt", V2AdminEndpointHarness.T0);
        facts.put("version", 7L);
        return mock(ErrandOrder.class, invocation -> {
            String accessor = invocation.getMethod().getName();
            return facts.containsKey(accessor) ? facts.get(accessor)
                    : org.mockito.Mockito.RETURNS_DEFAULTS.answer(invocation);
        });
    }
}
