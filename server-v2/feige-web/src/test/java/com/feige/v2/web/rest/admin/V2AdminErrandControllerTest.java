package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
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
 *
 * <p>R-14（2026-10-22）把原 {@code V2AdminErrandController} 按子域拆成订单/骑手/履约配置/风控
 * 四个同前缀控制器后，本测试类仍按**原 HTTP 端点全集**做覆盖：同一 standalone MockMvc 里注册
 * 四个控制器，路径/注解/审计/响应形状必须与拆分前逐字一致。
 */
@DisplayName("后台跑腿工作台：列表 / 救援队列 / 详情 / 敏感查看 / 收货码重置")
class V2AdminErrandControllerTest {

    private final com.feige.v2.commerce.port.ErrandRiskSignalRepository risks = mock(com.feige.v2.commerce.port.ErrandRiskSignalRepository.class);

    private static final PublicId ORDER_ID = PublicId.random();
    private static final PublicId RIDER_ID = PublicId.random();
    private static final PublicId PUBLISHER_ID = PublicId.random();
    private static final PublicId CAMPUS_ID = PublicId.random();
    private static final PublicId USER_ID = PublicId.random();
    private static final PublicId APPROVAL_ID = PublicId.random();

    private static final class TaskCommands implements com.feige.v2.commerce.port.IdempotentCommandRepository {
        private final java.util.Map<String, Claim> claims = new java.util.HashMap<>();
        public java.util.Optional<Claim> lookup(String key) { return java.util.Optional.ofNullable(claims.get(key)); }
        public boolean tryClaim(Claim claim) { return claims.putIfAbsent(claim.scopedKey(), claim) == null; }
        public void complete(String key, PublicId id, java.time.Instant at) {
            var c = claims.get(key);
            claims.put(key, new Claim(key, c.actorId(), c.tenantId(), c.action(), id, c.claimedAt(), at, c.requestFingerprint()));
        }
        public void abandon(String key) { claims.remove(key); }
    }

    private ErrandApplicationService errands;
    private com.feige.v2.commerce.application.RiderApplicationService riders;
    private ErrandEvidenceService evidence;
    private ErrandLocationService locations;
    private ErrandContactService contacts;
    private ErrandReceiptCodeService receiptCodes;
    private com.feige.v2.money.application.WalletApplicationService wallets;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;

    private InMemoryErrandConfigStore configStore;
    private InMemorySecondhandErrandPricingRepository pricingStore;
    private InMemoryErrandSlaStore slaStore;
    private InMemoryErrandAppealStore appealStore;
    private com.feige.v2.commerce.application.ErrandSlaTaskService slaTasks;

    @BeforeEach
    void setUp() {
        errands = mock(ErrandApplicationService.class);
        riders = mock(com.feige.v2.commerce.application.RiderApplicationService.class);
        evidence = mock(ErrandEvidenceService.class);
        locations = mock(ErrandLocationService.class);
        contacts = mock(ErrandContactService.class);
        receiptCodes = mock(ErrandReceiptCodeService.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        configStore = new InMemoryErrandConfigStore();
        // 6.2/6.4：真服务 + 内存仓储（与 InMemoryErrandConfigStore 同一先例），不是 mock 自说自话
        slaStore = new InMemoryErrandSlaStore();
        appealStore = new InMemoryErrandAppealStore();
        slaTasks = new com.feige.v2.commerce.application.ErrandSlaTaskService(slaStore, appealStore,
                TimeProvider.fixed(V2AdminEndpointHarness.T0), com.feige.v2.kernel.tx.UnitOfWork.passthrough());
        var taskCommands = new TaskCommands();
        when(errands.openSlaTaskFromAdmin(anyLong(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> slaTasks.openFromAdmin(call.getArgument(0), call.getArgument(1),
                        call.getArgument(2), call.getArgument(3), call.getArgument(4), call.getArgument(5),
                        call.getArgument(6), call.getArgument(7), taskCommands));
        com.feige.v2.kernel.tx.UnitOfWork configUnitOfWork = com.feige.v2.kernel.tx.UnitOfWork.passthrough();
        com.feige.v2.commerce.application.ErrandFulfillmentConfigService configs =
                new com.feige.v2.commerce.application.ErrandFulfillmentConfigService(
                        configStore, TimeProvider.fixed(V2AdminEndpointHarness.T0),
                        configUnitOfWork);
        wallets = org.mockito.Mockito.mock(com.feige.v2.money.application.WalletApplicationService.class);
        pricingStore = new InMemorySecondhandErrandPricingRepository();
        com.feige.v2.commerce.application.SecondhandErrandPricingService pricing =
                new com.feige.v2.commerce.application.SecondhandErrandPricingService(pricingStore,
                        TimeProvider.fixed(V2AdminEndpointHarness.T0));
        com.feige.v2.content.port.AuthorQueryPort authors =
                org.mockito.Mockito.mock(com.feige.v2.content.port.AuthorQueryPort.class);
        com.feige.v2.platform.media.MediaApplicationService mediaLibrary =
                org.mockito.Mockito.mock(com.feige.v2.platform.media.MediaApplicationService.class);
        // R-14：原单一控制器按子域拆成四个；同一 MockMvc 注册全部控制器，端点路径保持不变。
        com.feige.v2.platform.operation.AdminAuditService adminAudit = V2AdminEndpointHarness.adminAudit(audit);
        TimeProvider fixedTime = TimeProvider.fixed(V2AdminEndpointHarness.T0);
        // P1-04：争议裁决/违约回退经审批中心；本类只验证控制器把动作/目标交给审批层并执行领域动作，
        // 审批单本身的校验/消费由 ApprovalApplicationServiceTest 与 JoqQ 真库用例覆盖。
        com.feige.v2.platform.operation.ApprovalApplicationService approvals =
                mock(com.feige.v2.platform.operation.ApprovalApplicationService.class);
        org.mockito.Mockito.doAnswer(invocation ->
                ((java.util.function.Supplier<?>) invocation.getArgument(5)).get())
                .when(approvals).executeBound(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        var roleService = mock(com.feige.v2.identity.application.AdminPermissionService.class);
        when(roleService.effectivePermissions(any())).thenAnswer(call -> {
            com.feige.v2.contracts.tenant.ActiveTenant actor = call.getArgument(0);
            return com.feige.v2.identity.application.AdminPermissionService.EffectivePermissions.builtIn(
                    com.feige.v2.identity.application.AdminPermissionCatalog.builtInKeys(actor.role()));
        });
        when(receiptCodes.resetAndAudit(any(), any(), any(), any(), any(), any())).thenAnswer(call ->
                call.<java.util.function.Supplier<PublicId>>getArgument(5).get());
        mvc = V2AdminEndpointHarness.mvcWithPermissions(V2AdminEndpointHarness.tenants(),
                new com.feige.v2.web.security.AdminPermissionInterceptor(roleService,
                    new V2AdminEndpointHarness.RecordingDenials(), fixedTime),
                new V2AdminErrandOrderController(errands, evidence, locations, contacts, receiptCodes,
                        adminAudit, fixedTime, mediaLibrary, slaTasks,
                        new com.feige.v2.commerce.application.ErrandAdminRiskRead(risks)),
                new V2AdminErrandRiderController(errands, adminAudit, fixedTime, wallets, authors, riders,
                        mediaLibrary),
                new V2AdminErrandConfigController(configs, pricing, adminAudit, configUnitOfWork),
                new V2AdminErrandRiskController(errands, slaTasks, adminAudit,
                        V2AdminEndpointHarness.funds(approvals, mock(com.feige.v2.identity.application.AdminMfaService.class),
                                new V2AdminEndpointHarness.RecordingDenials()),
                        mock(com.feige.v2.identity.application.AdminPermissionService.class), configUnitOfWork));
    }

    // ------------------------------------------------------------------ 骑手列表的 state 筛选

    /**
     * 词表闸长在登记表上（{@code AdminStateVocabulary.requireState("riders", …)}）而不是就地
     * {@code Enum.valueOf}：登记表说"这一列可按值筛"，网关就得真的读它，否则契约里的
     * {@code AdminRiderState} 与仓里的枚举各长各的。这条用例打在真实调用点上——只跑对账用例
     * 证不了筛选还在。
     */
    @Test
    @DisplayName("GET /riders：登记表内的 state 原样进用例，派生态进行形状")
    void ridersFilterPassesRegisteredStateThrough() throws Exception {
        when(errands.ridersForAdmin(anyLong(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(riderRow(RiderProfile.State.SUSPENDED)), null, false));
        when(wallets.walletOf(anyLong(), any()))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND.of("无钱包读模型"));

        mvc.perform(get("/api/v2/admin/errand/riders")
                        .header("Authorization", "Bearer admin-token")
                        .param("state", "SUSPENDED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].userId").value(RIDER_ID.value()))
                .andExpect(jsonPath("$.items[0].state").value("SUSPENDED"))
                .andExpect(jsonPath("$.items[0].walletAvailableMinor").doesNotExist());

        verify(errands).ridersForAdmin(eq(V2AdminEndpointHarness.TENANT_A),
                eq(RiderProfile.State.SUSPENDED), isNull(), eq(20));
    }

    @Test
    @DisplayName("GET /riders：登记表外的 state 当场 400 并点名值域，且不进应用服务")
    void ridersRejectStateOutsideRegistry() throws Exception {
        // NONE 是契约刻意排除的那一格（"非骑手"在数据层根本不出现），也是就地 valueOf 会
        // 抛 IllegalArgumentException 变 500 的那一格——400 且文案念出登记表值域才算走对了闸。
        MvcResult result = mvc.perform(get("/api/v2/admin/errand/riders")
                        .header("Authorization", "Bearer admin-token")
                        .param("state", "NONE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andReturn();

        String body = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(body).as("400 文案必须念出登记表给的域，而不是枚举类名").contains("subject riders")
                .contains("PENDING");
        verifyNoInteractions(errands);
    }

    @Test
    @DisplayName("GET /riders：不带 state = 不过滤，用例收到 null 谓词（空白同义）")
    void ridersWithoutStatePassesNullPredicate() throws Exception {
        when(errands.ridersForAdmin(anyLong(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(), null, false));

        mvc.perform(get("/api/v2/admin/errand/riders").header("Authorization", "Bearer admin-token")
                        .param("state", "   ")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());

        verify(errands).ridersForAdmin(eq(V2AdminEndpointHarness.TENANT_A), isNull(), isNull(), eq(20));
    }

    /** 只给这一页要读的三格事实，其余按 Mockito 默认（qualification() = null ⇒ 资质列省略）。 */
    private RiderProfile riderRow(RiderProfile.State state) {
        return mock(RiderProfile.class, invocation -> {
            String accessor = invocation.getMethod().getName();
            if ("riderId".equals(accessor)) {
                return RIDER_ID;
            }
            if ("stateAt".equals(accessor)) {
                return state;
            }
            return org.mockito.Mockito.RETURNS_DEFAULTS.answer(invocation);
        });
    }

    // ------------------------------------------------------------------ 列表与救援队列

    @Test
    @DisplayName("GET /orders：租户谓词取自令牌（平台管理员也不跨校），pendingConfirmation/词表筛选原样透传")
    void listUsesTokenTenantAndPassesFilters() throws Exception {
        when(errands.adminSummaryPage(anyLong(), any(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(summary(ErrandAutoCompletionBlockReason.NONE)), "cursor-2", true));

        mvc.perform(get("/api/v2/admin/errand/orders")
                        .header("Authorization", "Bearer admin-token")
                        .param("state", "DELIVERED_AWAITING_CONFIRMATION")
                        .param("pendingConfirmation", "true")
                        .param("disputeOpen", "true")
                        .param("orderNo", "ER-42")
                        .param("sourceOrderNo", "SH-42")
                        .param("riderId", RIDER_ID.value())
                        .param("campusId", CAMPUS_ID.value())
                        .param("createdFrom", "2026-09-18T00:00:00Z")
                        .param("createdTo", "2026-09-19T00:00:00Z")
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
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.serverNow").value(V2AdminEndpointHarness.T0.toString()));

        ArgumentCaptor<Long> tenant = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<AdminListFilter> filter = ArgumentCaptor.forClass(AdminListFilter.class);
        verify(errands).adminSummaryPage(tenant.capture(), filter.capture(), isNull(), eq(50));
        assertThat(tenant.getValue()).as("租户谓词一律 actor.tenantId()").isEqualTo(
                V2AdminEndpointHarness.TENANT_A);
        assertThat(filter.getValue().state()).isEqualTo("DELIVERED_AWAITING_CONFIRMATION");
        assertThat(filter.getValue().pendingConfirmation()).isTrue();
        assertThat(filter.getValue().disputeOpen()).isTrue();
        assertThat(filter.getValue().now()).isEqualTo(V2AdminEndpointHarness.T0);
        assertThat(filter.getValue().orderNo()).isEqualTo("ER-42");
        assertThat(filter.getValue().sourceOrderNo()).isEqualTo("SH-42");
        assertThat(filter.getValue().riderId()).isEqualTo(RIDER_ID);
        assertThat(filter.getValue().campusId()).isEqualTo(CAMPUS_ID);
        assertThat(filter.getValue().createdFrom()).isEqualTo(Instant.parse("2026-09-18T00:00:00Z"));
        assertThat(filter.getValue().createdTo()).isEqualTo(Instant.parse("2026-09-19T00:00:00Z"));
    }

    @Test
    @DisplayName("GET /orders：closeKind 进筛选谓词；域外关单方式当场 400，不进应用服务")
    void listPassesCloseKindFilterAndRejectsUnknown() throws Exception {
        when(errands.adminSummaryPage(anyLong(), any(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(summary(ErrandAutoCompletionBlockReason.NONE)), null, false));

        mvc.perform(get("/api/v2/admin/errand/orders")
                        .header("Authorization", "Bearer admin-token")
                        .param("state", "CANCELLED")
                        .param("closeKind", "SOURCE_INVALIDATED"))
                .andExpect(status().isOk());

        ArgumentCaptor<AdminListFilter> filter = ArgumentCaptor.forClass(AdminListFilter.class);
        verify(errands).adminSummaryPage(anyLong(), filter.capture(), isNull(), eq(20));
        assertThat(filter.getValue().closeKind())
                .as("关单方式必须原样进谓词：客服按 SOURCE_INVALIDATED 核自动退款，靠的就是这一格")
                .isEqualTo("SOURCE_INVALIDATED");

        // 关单方式是闭集：拼错一个词不是"筛不到"，是 400（否则页面会拿空页当成"没有这种单"）
        mvc.perform(get("/api/v2/admin/errand/orders")
                        .header("Authorization", "Bearer admin-token")
                        .param("closeKind", "SOURCE_INVALID"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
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
    @DisplayName("GET /orders：日期区间必须递增，非法区间不进入读模型")
    void listRejectsInvalidDateRange() throws Exception {
        mvc.perform(get("/api/v2/admin/errand/orders")
                        .header("Authorization", "Bearer admin-token")
                        .param("createdFrom", "2026-09-20T00:00:00Z")
                        .param("createdTo", "2026-09-19T00:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(errands);
    }

    @Test
    @DisplayName("GET /rescue-queue：reason 与租户进读用例谓词，行形状与列表一致")
    void rescueQueuePassesTenantAndReason() throws Exception {
        when(errands.rescueSummaryPage(anyLong(), any(), any(), anyInt(), any())).thenReturn(new CursorPage<>(
                List.of(summary(ErrandAutoCompletionBlockReason.EVIDENCE_INCOMPLETE)), null, false));

        var candidate = new com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate(V2AdminEndpointHarness.TENANT_A, ORDER_ID);
        var type = com.feige.v2.commerce.port.ErrandRiskSignalRepository.RiskType.REFUND_UNCONFIRMED;
        var signal = new com.feige.v2.commerce.port.ErrandRiskSignalRepository.Signal(type, null,
                com.feige.v2.commerce.domain.errand.ErrandSlaLayer.WARN, "PRIVATE_INTERNAL_STATE", V2AdminEndpointHarness.T0);
        when(risks.signalsFor(List.of(candidate), V2AdminEndpointHarness.T0))
                .thenReturn(java.util.Map.of(candidate, List.of(signal)));

        mvc.perform(get("/api/v2/admin/errand/rescue-queue")
                        .header("Authorization", "Bearer admin-token")
                        .param("blockReason", "USER_DISPUTE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(ORDER_ID.value()))
                .andExpect(jsonPath("$.items[0].riskSignals[0].kind").value("REFUND_UNCONFIRMED"))
                .andExpect(jsonPath("$.items[0].riskSignals[0].factState").value("UNCONFIRMED"))
                .andExpect(jsonPath("$.items[0].riskSignals[0].factUpdatedAt").exists())
                .andExpect(jsonPath("$.items[0].nextStepReason").value("REVIEW_EVIDENCE"))
                .andExpect(jsonPath("$.hasMore").value(false));

        verify(errands).rescueSummaryPage(eq(V2AdminEndpointHarness.TENANT_A), eq("USER_DISPUTE"), isNull(),
                eq(20), eq(V2AdminEndpointHarness.T0));
    }

    // ------------------------------------------------------------------ 单单详情

    @Test
    @DisplayName("GET /orders/{id}：行全字段 + 证据全量 + 争议明细 + 定位/手机窗口/收货码计数；计数投影无哈希字段")
    void detailAggregatesAllFacts() throws Exception {
        when(errands.adminSummary(V2AdminEndpointHarness.TENANT_A, ORDER_ID)).thenReturn(summary(ErrandAutoCompletionBlockReason.NONE));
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
        when(locations.authorizedSummary(anyLong(), any())).thenReturn(new ErrandLocationService.LocationSummary(
                "ACTIVE", null, 30.658D, 104.063D, V2AdminEndpointHarness.T0, V2AdminEndpointHarness.T0,
                V2AdminEndpointHarness.T0.plusSeconds(86_400), true));
        when(errands.phoneWindow(V2AdminEndpointHarness.TENANT_A, ORDER_ID)).thenReturn(Optional.of(
                new PhoneWindowView(V2AdminEndpointHarness.T0.plusSeconds(1_800), null)));
        when(errands.receiptStatus(V2AdminEndpointHarness.TENANT_A, ORDER_ID)).thenReturn(Optional.of(
                new ErrandReceiptCodeService.ReceiptStatus(2, 5, null, 1)));

        MvcResult result = mvc
                .perform(get("/api/v2/admin/errand/orders/{id}", ORDER_ID.value())
                        .param("include", "evidence,location,contact,receipt-status,fulfillment")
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
        when(contacts.authorizedContact(anyLong(), any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(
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
        assertThat(entry.reason()).isEqualTo("履约联系核验");
        // 断言精确手机号而非裸前缀（fullaudit-20261006：前缀 "138" 可作为子串出现在
        // 随机 UUID 中导致间歇性误报——"01a11385" 即含 "138"）
        assertThat(String.valueOf(entry.afterSummary())).as("审计摘要绝不携带手机号")
                .doesNotContain("13800005678");
    }

    // ------------------------------------------------------------------ 收货码重置

    @Test
    @DisplayName("D2：收货码重置不再要求审批引用（非资金动作），approvalId 缺席照常执行并审计")
    void receiptResetWorksWithoutApprovalAfterD2() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/receipt-code/reset", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-reset-0")
                        .contentType("application/json")
                        .content("{\"reason\":\"骑手反馈收货码失效\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("RECEIPT_CODE_RESET"));

        verify(receiptCodes).resetAndAudit(any(), eq(ORDER_ID), any(), any(), any(), any());
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).approvalRef()).isNull();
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

        verify(receiptCodes).resetAndAudit(any(), eq(ORDER_ID), any(), any(), any(), any());
        assertThat(audit.appended).hasSize(1);
        var entry = audit.appended.get(0);
        assertThat(entry.action()).isEqualTo(AdminAuditService.SensitiveAction.RECEIPT_CODE_RESET.actionCode());
        assertThat(entry.approvalRef()).isEqualTo(APPROVAL_ID.value());
        assertThat(entry.reason()).isEqualTo("骑手反馈收货码失效");
    }

    // ------------------------------------------------------------------ P0-2 争议裁决 / 风险标记 / 违约回退

    @Test
    @DisplayName("P0-2 裁决待确认期异议：命令透传 + ERRAND_DISPUTE_RESOLVE 审计一行，回执 APPLIED")
    void resolveDisputePassesCommandAndAudits() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/dispute/resolve", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-dispute-1")
                        .contentType("application/json")
                        .content("{\"upholdUser\":true,\"resolutionNote\":\"证据显示骑手超时\",\"approvalId\":\""
                                + APPROVAL_ID.value() + "\",\"reason\":\"核实后支持用户\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(ORDER_ID.value()))
                .andExpect(jsonPath("$.action").value("ERRAND_DISPUTE_RESOLVE"))
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.auditLogId").value(audit.appended.get(0).id().value()))
                .andExpect(jsonPath("$.tenantId").value("101"));

        ArgumentCaptor<ErrandApplicationService.ResolveDispute> captor =
                ArgumentCaptor.forClass(ErrandApplicationService.ResolveDispute.class);
        verify(errands).resolveDispute(captor.capture(), any());
        assertThat(captor.getValue().orderId()).isEqualTo(ORDER_ID);
        assertThat(captor.getValue().upholdUser()).isTrue();
        assertThat(captor.getValue().resolutionNote()).isEqualTo("证据显示骑手超时");
        assertThat(captor.getValue().approvalRef()).isEqualTo(APPROVAL_ID.value());
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.ERRAND_DISPUTE_RESOLVE.actionCode());
        assertThat(audit.appended.get(0).approvalRef()).isEqualTo(APPROVAL_ID.value());
    }

    @Test
    @DisplayName("P0-2 裁决：缺审批引用 409（ADMIN_ACTION_REQUIRES_APPROVAL），领域零交互、不落审计")
    void resolveDisputeRequiresApproval() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/dispute/resolve", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-dispute-2")
                        .contentType("application/json")
                        .content("{\"upholdUser\":false,\"resolutionNote\":\"维持原判\",\"reason\":\"证据不足\"}"))
                .andExpect(status().isConflict());
        verifyNoInteractions(errands);
        assertThat(audit.appended).isEmpty();
    }

    @Test
    @DisplayName("P0-2 售后裁决：路由到 resolvePostCompletionDispute（不误走待确认期分支）")
    void resolvePostCompletionDisputeRoutesToPostSale() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/post-completion-dispute/resolve", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-postsale-1")
                        .contentType("application/json")
                        .content("{\"upholdUser\":true,\"resolutionNote\":\"售后成立\",\"approvalId\":\""
                                + APPROVAL_ID.value() + "\",\"reason\":\"客户举证成功\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("ERRAND_DISPUTE_RESOLVE"));
        verify(errands).resolvePostCompletionDispute(any(), any());
        verify(errands, never()).resolveDispute(any(), any());
    }

    @Test
    @DisplayName("P0-2 登记风险：risk 词表解析进 MarkRisk；域外 400；D2 后 approvalId 缺席也可执行")
    void markRiskParsesVocabularyAndRejectsOutOfDomain() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/risk", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-risk-1")
                        .contentType("application/json")
                        .content("{\"risk\":\"HIGH\",\"approvalId\":\"" + APPROVAL_ID.value()
                                + "\",\"reason\":\"轨迹异常\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("ERRAND_RISK_MARK"));
        ArgumentCaptor<ErrandApplicationService.MarkRisk> captor =
                ArgumentCaptor.forClass(ErrandApplicationService.MarkRisk.class);
        verify(errands).markRisk(captor.capture(), any());
        assertThat(captor.getValue().risk()).isEqualTo(ErrandRiskLevel.HIGH);
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.ERRAND_RISK_MARK.actionCode());

        // 词表外风险等级当场 400，不进应用服务
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/risk", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-risk-2")
                        .contentType("application/json")
                        .content("{\"risk\":\"NOT_A_LEVEL\",\"approvalId\":\"" + APPROVAL_ID.value()
                                + "\",\"reason\":\"轨迹异常\"}"))
                .andExpect(status().isBadRequest());

        // D2：风险标记是非资金动作，approvalId 缺席不再被假审批闸拦下
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/risk", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-risk-3")
                        .contentType("application/json")
                        .content("{\"risk\":\"LOW\",\"reason\":\"复核后降级\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("P0-2 骑手违约回退：命令透传 + ERRAND_RIDER_DEFAULT 审计一行")
    void declareRiderDefaultPassesCommandAndAudits() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/rider-default", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-default-1")
                        .contentType("application/json")
                        .content("{\"approvalId\":\"" + APPROVAL_ID.value() + "\",\"reason\":\"骑手失联未送达\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("ERRAND_RIDER_DEFAULT"));
        ArgumentCaptor<ErrandApplicationService.DeclareRiderDefault> captor =
                ArgumentCaptor.forClass(ErrandApplicationService.DeclareRiderDefault.class);
        verify(errands).declareRiderDefault(captor.capture(), any());
        assertThat(captor.getValue().orderId()).isEqualTo(ORDER_ID);
        assertThat(captor.getValue().approvalRef()).isEqualTo(APPROVAL_ID.value());
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.ERRAND_RIDER_DEFAULT.actionCode());
    }

    // ------------------------------------------------------------------ P0-1 骑手审批 / 停用

    @Test
    @DisplayName("P0-1 审批骑手：落 ERRAND_RIDER_APPROVE 审计一行，回执 APPLIED")
    void approveRiderAuditsAndApplies() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/approve", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-approve-1")
                        .contentType("application/json")
                        .content("{\"approvalId\":\"" + APPROVAL_ID.value() + "\",\"reason\":\"证件齐全，准予通过\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(RIDER_ID.value()))
                .andExpect(jsonPath("$.action").value("ERRAND_RIDER_APPROVE"))
                .andExpect(jsonPath("$.state").value("APPLIED"));

        verify(riders).approve(any(com.feige.v2.contracts.tenant.ActiveTenant.class), eq(RIDER_ID), any(String.class));
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.ERRAND_RIDER_APPROVE.actionCode());
        assertThat(audit.appended.get(0).approvalRef()).isEqualTo(APPROVAL_ID.value());
        assertThat(audit.appended.get(0).targetType()).isEqualTo("rider_profile");
    }

    @Test
    @DisplayName("D2：骑手审批不再要求审批引用（非资金动作），缺席照常执行并审计")
    void approveRiderWorksWithoutApprovalAfterD2() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/approve", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-approve-2")
                        .contentType("application/json")
                        .content("{\"reason\":\"证件齐全，准予通过\"}"))
                .andExpect(status().isOk());
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).approvalRef()).isNull();
    }

    @Test
    @DisplayName("P0-1 停用：suspendedUntil 透传给用例；缺席即解除（null）")
    void suspendRiderPassesSuspensionUntil() throws Exception {
        String until = "2026-10-20T00:00:00Z";
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/suspend", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-suspend-1")
                        .contentType("application/json")
                        .content("{\"suspendedUntil\":\"" + until + "\",\"approvalId\":\"" + APPROVAL_ID.value()
                                + "\",\"reason\":\"违规派单，停用十天\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("ERRAND_RIDER_SUSPEND"));

        ArgumentCaptor<Instant> captor = ArgumentCaptor.forClass(Instant.class);
        verify(riders).suspend(any(), eq(RIDER_ID), captor.capture());
        assertThat(captor.getValue()).isEqualTo(Instant.parse(until));

        // 缺席 suspendedUntil = 解除停用（不另设解除端点）
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/suspend", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-suspend-2")
                        .contentType("application/json")
                        .content("{\"approvalId\":\"" + APPROVAL_ID.value() + "\",\"reason\":\"解除停用\"}"))
                .andExpect(status().isOk());
        verify(riders).suspend(any(), eq(RIDER_ID), isNull());
    }

    @Test
    @DisplayName("P0-1 驳回骑手：落 ERRAND_RIDER_DENY 审计一行，reason 透传给用例，回执 APPLIED")
    void denyRiderAuditsAndApplies() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/deny", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-deny-1")
                        .contentType("application/json")
                        .content("{\"approvalId\":\"" + APPROVAL_ID.value() + "\",\"reason\":\"证件缺失，不予通过\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(RIDER_ID.value()))
                .andExpect(jsonPath("$.action").value("ERRAND_RIDER_DENY"))
                .andExpect(jsonPath("$.state").value("APPLIED"));

        verify(riders).deny(any(com.feige.v2.contracts.tenant.ActiveTenant.class), eq(RIDER_ID), eq("证件缺失，不予通过"), any(String.class));
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.ERRAND_RIDER_DENY.actionCode());
        assertThat(audit.appended.get(0).approvalRef()).isEqualTo(APPROVAL_ID.value());
        assertThat(audit.appended.get(0).targetType()).isEqualTo("rider_profile");
    }

    @Test
    @DisplayName("D2：骑手驳回不再要求审批引用，缺席照常执行并审计")
    void denyRiderWorksWithoutApprovalAfterD2() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/deny", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-deny-2")
                        .contentType("application/json")
                        .content("{\"reason\":\"证件缺失，不予通过\"}"))
                .andExpect(status().isOk());
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).approvalRef()).isNull();
    }

    // ------------------------------------------------------------------ P1-13 骑手资质等级

    @Test
    @DisplayName("P1-13 资质：等级透传给用例，落 ERRAND_RIDER_QUALIFY 审计一行，回执 APPLIED")
    void qualifyRiderAuditsAndApplies() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/qualification", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-qualify-1")
                        .contentType("application/json")
                        .content("{\"level\":\"VERIFIED\",\"approvalId\":\"" + APPROVAL_ID.value()
                                + "\",\"reason\":\"通过电动车实操考核，准予升级\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(RIDER_ID.value()))
                .andExpect(jsonPath("$.action").value("ERRAND_RIDER_QUALIFY"))
                .andExpect(jsonPath("$.state").value("APPLIED"));

        verify(riders).setQualification(any(), eq(RIDER_ID), eq(RiderQualification.Level.VERIFIED));
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.ERRAND_RIDER_QUALIFY.actionCode());
        assertThat(audit.appended.get(0).approvalRef()).isEqualTo(APPROVAL_ID.value());
        assertThat(audit.appended.get(0).targetType()).isEqualTo("rider_profile");
    }

    @Test
    @DisplayName("D2：资质调整不再要求审批引用，缺席照常执行并审计")
    void qualifyRiderWorksWithoutApprovalAfterD2() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/qualification", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-qualify-2")
                        .contentType("application/json")
                        .content("{\"level\":\"PRO\",\"reason\":\"业绩突出，准予升级\"}"))
                .andExpect(status().isOk());
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).approvalRef()).isNull();
    }

    @Test
    @DisplayName("P1-13 资质：词表外等级 400——交付层就把 BASIC/VERIFIED/PRO 之外的取值挡掉")
    void qualifyRiderRejectsUnknownLevel() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/qualification", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-qualify-3")
                        .contentType("application/json")
                        .content("{\"level\":\"LEGEND\",\"approvalId\":\"" + APPROVAL_ID.value()
                                + "\",\"reason\":\"不存在的等级\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(riders);
        assertThat(audit.appended).isEmpty();
    }

    // ------------------------------------------------------------------ P3-29 可服务时段 / 可服务区域

    @Test
    @DisplayName("P3-29 时段：当日分钟透传给用例，落 ERRAND_RIDER_SERVICE_WINDOW 审计一行")
    void serviceWindowRiderAuditsAndApplies() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/service-window", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-window-1")
                        .contentType("application/json")
                        .content("{\"activeFromMinute\":1320,\"activeToMinute\":360,\"approvalId\":"
                                + "\"" + APPROVAL_ID.value() + "\",\"reason\":\"夜班骑手，开放跳零点窗口\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(RIDER_ID.value()))
                .andExpect(jsonPath("$.action").value("ERRAND_RIDER_SERVICE_WINDOW"))
                .andExpect(jsonPath("$.state").value("APPLIED"));

        verify(riders).setServiceWindow(any(), eq(RIDER_ID), eq(java.time.LocalTime.of(22, 0)),
                eq(java.time.LocalTime.of(6, 0)));
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.ERRAND_RIDER_SERVICE_WINDOW.actionCode());
        assertThat(audit.appended.get(0).approvalRef()).isEqualTo(APPROVAL_ID.value());
        assertThat(audit.appended.get(0).targetType()).isEqualTo("rider_profile");
    }

    @Test
    @DisplayName("D2：服务时段不再要求审批引用，缺席照常执行并审计")
    void serviceWindowRiderWorksWithoutApprovalAfterD2() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/service-window", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-window-2")
                        .contentType("application/json")
                        .content("{\"activeFromMinute\":480,\"activeToMinute\":1320,\"reason\":\"白天班\"}"))
                .andExpect(status().isOk());
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).approvalRef()).isNull();
    }

    @Test
    @DisplayName("P3-29 时段：越界分钟 400４位置）不进用例、不落审计")
    void serviceWindowRiderRejectsOutOfRangeMinute() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/service-window", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-window-3")
                        .contentType("application/json")
                        .content("{\"activeFromMinute\":1440,\"approvalId\":\"" + APPROVAL_ID.value()
                                + "\",\"reason\":\"越界值\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(riders);
        assertThat(audit.appended).isEmpty();
    }

    @Test
    @DisplayName("P3-29 区域：区域名透传给用例，落 ERRAND_RIDER_SERVICE_ZONE 审计一行")
    void serviceZoneRiderAuditsAndApplies() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/service-zone", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-zone-1")
                        .contentType("application/json")
                        .content("{\"allowedZone\":\"东区\",\"approvalId\":\"" + APPROVAL_ID.value()
                                + "\",\"reason\":\"骑手只负责东区取送\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(RIDER_ID.value()))
                .andExpect(jsonPath("$.action").value("ERRAND_RIDER_SERVICE_ZONE"))
                .andExpect(jsonPath("$.state").value("APPLIED"));

        verify(riders).setAllowedZone(any(), eq(RIDER_ID), eq("东区"));
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.ERRAND_RIDER_SERVICE_ZONE.actionCode());
        assertThat(audit.appended.get(0).approvalRef()).isEqualTo(APPROVAL_ID.value());
    }

    @Test
    @DisplayName("P3-29 区域：留空区域名 = 取消限制（向用例传 null，不会把空串当区域名）")
    void serviceZoneRiderClearsRestriction() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/service-zone", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-zone-2")
                        .contentType("application/json")
                        .content("{\"approvalId\":\"" + APPROVAL_ID.value()
                                + "\",\"reason\":\"取消区域限制\"}"))
                .andExpect(status().isOk());

        verify(riders).setAllowedZone(any(), eq(RIDER_ID), isNull());
    }

    @Test
    @DisplayName("P3-29 区域：超长区域名 400（列宽 VARCHAR(64)）不进用例")
    void serviceZoneRiderRejectsOverlongName() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/service-zone", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-zone-3")
                        .contentType("application/json")
                        .content("{\"allowedZone\":\"" + "x".repeat(65) + "\",\"approvalId\":"
                                + "\"" + APPROVAL_ID.value() + "\",\"reason\":\"超长值\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(riders);
    }

    @Test
    @DisplayName("D2：服务区域不再要求审批引用，缺席照常执行并审计")
    void serviceZoneRiderWorksWithoutApprovalAfterD2() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/service-zone", RIDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-rider-zone-4")
                        .contentType("application/json")
                        .content("{\"allowedZone\":\"东区\",\"reason\":\"只负责东区\"}"))
                .andExpect(status().isOk());
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).approvalRef()).isNull();
    }

    @Test
    @DisplayName("P0-1 审批/停用/驳回：学生角色 403，不触骑手用例")
    void riderAdminRoutesRequireAdminRole() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/approve", RIDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"证件齐全\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/suspend", RIDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"违规处置\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/deny", RIDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"不予通过\"}"))
                .andExpect(status().isForbidden());
        // P3-29 两个平台半区写入口同样只给管理员
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/service-window", RIDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"学生角色\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/admin/errand/riders/{id}/service-zone", RIDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"学生角色\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(riders);
    }

    @Test
    @DisplayName("P0-2 四个裁决/风险路由：学生角色 403（管理端闸门），不触应用服务")
    void adjudicationRoutesRequireAdminRole() throws Exception {
        // 请求体必须**先过 @Valid**（@Valid 参数解析早于处理器体内的 administrator() 403 闸）——
        // 用 1 字符串的 body 会先被判 400，测不到角色闸门。
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/dispute/resolve", ORDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"upholdUser\":true,\"resolutionNote\":\"裁决结论\",\"reason\":\"处置理由\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/post-completion-dispute/resolve", ORDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"upholdUser\":true,\"resolutionNote\":\"裁决结论\",\"reason\":\"处置理由\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/risk", ORDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"risk\":\"LOW\",\"reason\":\"处置理由\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/rider-default", ORDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"处置理由\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(errands);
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

    // ------------------------------------------------------------------ 分层 SLA 救援任务（6.2）

    @Test
    @DisplayName("POST /orders/{id}/sla-tasks：同单同 kind 两次 → 同一 id + deduped=true，且不覆盖既有层级")
    void createSlaTaskIsIdempotentPerOrderAndKind() throws Exception {
        String body = "{\"kind\":\"ACCEPT_OVERDUE\",\"layer\":\"WARN\",\"dueAt\":\"2026-03-01T01:00:00Z\"}";
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/sla-tasks", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-sla-0")
                        .contentType("application/json").content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").value(ORDER_ID.value()))
                .andExpect(jsonPath("$.kind").value("ACCEPT_OVERDUE"))
                .andExpect(jsonPath("$.layer").value("WARN"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(header().string("X-Errand-Task-Deduped", "false"));

        mvc.perform(post("/api/v2/admin/errand/orders/{id}/sla-tasks", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-sla-1")
                        .contentType("application/json")
                        .content("{\"kind\":\"ACCEPT_OVERDUE\",\"layer\":\"CRITICAL\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(slaStore
                        .byDedupe(V2AdminEndpointHarness.TENANT_A, ORDER_ID,
                                com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind.ACCEPT_OVERDUE)
                        .id().value()))
                .andExpect(header().string("X-Errand-Task-Deduped", "true"))
                // 重复告警不得把别人刚建的 WARN 打成 CRITICAL
                .andExpect(jsonPath("$.layer").value("WARN"));
    }

    @Test
    @DisplayName("POST /orders/{id}/sla-tasks：词表外 kind 400、缺 Idempotency-Key 400，仓储零写入")
    void createSlaTaskRejectsBadInput() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/sla-tasks", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-sla-2")
                        .contentType("application/json")
                        .content("{\"kind\":\"NOT_A_KIND\",\"layer\":\"WARN\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/sla-tasks", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"kind\":\"ACCEPT_OVERDUE\",\"layer\":\"WARN\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v2/admin/errand/sla-tasks")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    @DisplayName("GET /sla-tasks：due_at 升序 NULL 最后、keyset 翻页、词表筛选；DONE 不进默认 OPEN 队列")
    void listSlaTasksOrdersByDueAtAndPages() throws Exception {
        var earliest = slaTasks.openTask(V2AdminEndpointHarness.TENANT_A, ORDER_ID,
                com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind.LOCATION_STALE,
                com.feige.v2.commerce.domain.errand.ErrandSlaLayer.WARN,
                V2AdminEndpointHarness.T0.plusSeconds(60), null, V2AdminEndpointHarness.ADMIN).task();
        var later = slaTasks.openTask(V2AdminEndpointHarness.TENANT_A, PublicId.random(),
                com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind.ACCEPT_OVERDUE,
                com.feige.v2.commerce.domain.errand.ErrandSlaLayer.BREACH,
                V2AdminEndpointHarness.T0.plusSeconds(3_600), null, V2AdminEndpointHarness.ADMIN).task();
        var noDue = slaTasks.openTask(V2AdminEndpointHarness.TENANT_A, PublicId.random(),
                com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind.CUSTOM,
                com.feige.v2.commerce.domain.errand.ErrandSlaLayer.WARN, null, null,
                V2AdminEndpointHarness.ADMIN).task();

        // 第一页 1 条：最早的截止在前
        MvcResult page1 = mvc.perform(get("/api/v2/admin/errand/sla-tasks")
                        .header("Authorization", "Bearer admin-token")
                        .param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(earliest.id().value()))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andReturn();
        String cursor = com.jayway.jsonpath.JsonPath.read(page1.getResponse().getContentAsString(),
                "$.nextCursor");

        mvc.perform(get("/api/v2/admin/errand/sla-tasks")
                        .header("Authorization", "Bearer admin-token")
                        .param("limit", "1")
                        .param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(later.id().value()))
                .andExpect(jsonPath("$.hasMore").value(true));

        // kind 筛选 + 无截止任务排在队尾；词表外 kind 400
        mvc.perform(get("/api/v2/admin/errand/sla-tasks")
                        .header("Authorization", "Bearer admin-token")
                        .param("kind", "CUSTOM"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(noDue.id().value()));
        mvc.perform(get("/api/v2/admin/errand/sla-tasks")
                        .header("Authorization", "Bearer admin-token")
                        .param("layer", "NOT_A_LAYER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void lostCreateResponseCannotStartAnotherRoundAfterClose() throws Exception {
        String body = "{\"kind\":\"CUSTOM\",\"layer\":\"WARN\"}";
        var request = post("/api/v2/admin/errand/orders/{id}/sla-tasks", ORDER_ID.value())
                .header("Authorization", "Bearer admin-token").header("Idempotency-Key", "lost-response")
                .contentType("application/json").content(body);
        var response = mvc.perform(request).andExpect(status().isCreated()).andReturn().getResponse();
        String taskId = com.jayway.jsonpath.JsonPath.read(response.getContentAsString(), "$.id");
        mvc.perform(post("/api/v2/admin/errand/sla-tasks/{id}/close", taskId)
                    .header("Authorization", "Bearer admin-token").header("Idempotency-Key", "close-first")
                    .contentType("application/json").content("{\"expectedVersion\":1,\"result\":\"contacted\"}"))
                .andExpect(status().isOk());
        mvc.perform(request).andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(taskId))
                .andExpect(jsonPath("$.status").value("DONE"));
    }

    @Test
    void claimUsesActorAndRejectsStaleFollowUp() throws Exception {
        when(errands.orderForAdmin(V2AdminEndpointHarness.TENANT_A, ORDER_ID)).thenReturn(rowOrder());
        var opened = slaTasks.openTask(V2AdminEndpointHarness.TENANT_A, ORDER_ID,
                com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind.CUSTOM,
                com.feige.v2.commerce.domain.errand.ErrandSlaLayer.WARN, null, null,
                V2AdminEndpointHarness.ADMIN).task();
        mvc.perform(post("/api/v2/admin/errand/sla-tasks/{id}/claim", opened.id().value())
                        .header("Authorization", "Bearer admin-token").header("Idempotency-Key", "claim-round")
                        .contentType("application/json").content("{\"expectedVersion\":1,\"reason\":\"checking\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("APPLIED"));
        mvc.perform(post("/api/v2/admin/errand/sla-tasks/{id}/follow-up", opened.id().value())
                        .header("Authorization", "Bearer admin-token").header("Idempotency-Key", "follow-stale")
                        .contentType("application/json").content("{\"expectedVersion\":1,\"reason\":\"checking\",\"nextFollowUpAt\":\"2030-01-01T00:00:00Z\"}"))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/v2/admin/errand/sla-tasks").header("Authorization", "Bearer admin-token"))
                .andExpect(jsonPath("$.items[0].owner").value(V2AdminEndpointHarness.ADMIN.value()))
                .andExpect(jsonPath("$.items[0].firstRespondedAt").exists()).andExpect(jsonPath("$.items[0].version").value(2));
    }

    @Test
    @DisplayName("POST /sla-tasks/{id}/close：关单回执 + SLA_TASK_CLOSE 审计一行；再关 409 不重复落审计")
    void closeSlaTaskAuditsOnceAndConflictsOnReplay() throws Exception {
        var opened = slaTasks.openTask(V2AdminEndpointHarness.TENANT_A, ORDER_ID,
                com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind.RECEIPT_LOCKED,
                com.feige.v2.commerce.domain.errand.ErrandSlaLayer.WARN, null, null,
                V2AdminEndpointHarness.ADMIN).task();

        // 结论过短 400，不落审计
        mvc.perform(post("/api/v2/admin/errand/sla-tasks/{id}/close", opened.id().value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-close-0")
                        .contentType("application/json").content("{\"expectedVersion\":1,\"result\":\"x\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/v2/admin/errand/sla-tasks/{id}/close", opened.id().value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-close-1")
                        .contentType("application/json").content("{\"expectedVersion\":1,\"result\":\"已联系骑手补发收货码\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(opened.id().value()))
                .andExpect(jsonPath("$.action").value("SLA_TASK_CLOSE"))
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.auditLogId").value(audit.appended.get(0).id().value()))
                .andExpect(jsonPath("$.tenantId").value("101"));

        assertThat(audit.appended).hasSize(1);
        var entry = audit.appended.get(0);
        assertThat(entry.action())
                .isEqualTo(AdminAuditService.SensitiveAction.SLA_TASK_CLOSE.actionCode());
        assertThat(entry.targetType()).isEqualTo("errand_sla_task");
        assertThat(entry.targetId()).isEqualTo(opened.id());
        assertThat(entry.reason()).isEqualTo("处置跑腿救援任务");

        // 终态再关 = 409，且审计不落第二行
        mvc.perform(post("/api/v2/admin/errand/sla-tasks/{id}/close", opened.id().value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-close-2")
                        .contentType("application/json").content("{\"expectedVersion\":1,\"result\":\"再次关闭\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
        assertThat(audit.appended).hasSize(1);
    }

    // ------------------------------------------------------------------ 风险误判申诉（6.4）

    @Test
    @DisplayName("POST /orders/{id}/risk-appeals：201 PENDING；同单再诉 409；理由过短 400")
    void fileAppealIsOnePerOrder() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/risk-appeals", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-appeal-0")
                        .contentType("application/json").content("{\"reason\":\"定位异常是基站漂移\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").value(ORDER_ID.value()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.resolution").doesNotExist());

        mvc.perform(post("/api/v2/admin/errand/orders/{id}/risk-appeals", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-appeal-1")
                        .contentType("application/json").content("{\"reason\":\"换材料再诉一次\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/risk-appeals", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-appeal-2")
                        .contentType("application/json").content("{\"reason\":\"短\"}"))
                .andExpect(status().isBadRequest());
        assertThat(appealStore.list(V2AdminEndpointHarness.TENANT_A, null)).hasSize(1);
    }

    @Test
    @DisplayName("POST /risk-appeals/{id}/resolve：裁决回执 + 审计一行；并发/重放裁决 409 单胜；status 筛选走词表")
    void resolveAppealAuditsOnceAndKeepsSingleWinner() throws Exception {
        var filed = slaTasks.fileAppeal(V2AdminEndpointHarness.TENANT_A, ORDER_ID,
                V2AdminEndpointHarness.ADMIN, "高风险判定申诉：定位漂移非人为");
        mvc.perform(get("/api/v2/admin/errand/risk-appeals")
                        .header("Authorization", "Bearer admin-token")
                        .param("status", "PENDING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(filed.id().value()));

        assertThat(audit.appended).extracting(entry -> entry.action())
                .containsExactly(AdminAuditService.SensitiveAction.ERRAND_SENSITIVE_ORDER_VIEW.actionCode());
        audit.appended.clear();

        mvc.perform(post("/api/v2/admin/errand/risk-appeals/{id}/resolve", filed.id().value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-resolve-0")
                        .contentType("application/json")
                        .content("{\"uphold\":true,\"resolution\":\"证据链完整，维持高风险\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(filed.id().value()))
                .andExpect(jsonPath("$.action").value("RISK_APPEAL_RESOLVE"))
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.auditLogId").value(audit.appended.get(0).id().value()))
                .andExpect(jsonPath("$.message").value("维持高风险判定"));

        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.RISK_APPEAL_RESOLVE.actionCode());

        // 已裁决再裁决 = 409，审计不落第二行
        mvc.perform(post("/api/v2/admin/errand/risk-appeals/{id}/resolve", filed.id().value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-resolve-1")
                        .contentType("application/json")
                        .content("{\"uphold\":false,\"resolution\":\"慢一步的翻案\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
        assertThat(audit.appended).hasSize(1);

        mvc.perform(get("/api/v2/admin/errand/risk-appeals")
                        .header("Authorization", "Bearer admin-token")
                        .param("status", "UPHELD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].status").value("UPHELD"))
                .andExpect(jsonPath("$.items[0].resolution").value("证据链完整，维持高风险"));
        mvc.perform(get("/api/v2/admin/errand/risk-appeals")
                        .header("Authorization", "Bearer admin-token")
                        .param("status", "OVERTURNED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/v2/admin/errand/risk-appeals")
                        .header("Authorization", "Bearer admin-token")
                        .param("status", "NOT_A_STATUS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("6.2/6.4 全部路由：学生角色 403")
    void slaAndAppealRoutesRequireAdminRole() throws Exception {
        mvc.perform(get("/api/v2/admin/errand/sla-tasks")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/sla-tasks", ORDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json").content("{\"kind\":\"CUSTOM\",\"layer\":\"WARN\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v2/admin/errand/risk-appeals")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/risk-appeals", ORDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json").content("{\"reason\":\"学生直诉\"}"))
                .andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------ 配置中心（E08）

    @Test
    @DisplayName("POST /config/drafts → 201；非法 payload（DISABLED 带最少张数）→ 422；V147 运营参数缺格/越界 → 400")
    void configDraftValidation() throws Exception {
        String valid = """
                {"pickupEvidenceReq":"REQUIRED","pickupEvidenceMin":1,"pickupEvidenceMax":3,
                 "deliveryEvidenceReq":"REQUIRED","deliveryEvidenceMin":1,"deliveryEvidenceMax":3,
                 "phoneVisibleMinutes":30,"autoCompleteHours":48,"receiptCodeMaxAttempts":5,
                 "evidenceRetentionDays":180,"postSaleWindowDays":7,"riskExempt":false,
                 "minFeeMinor":200,"maxFeeMinor":10000000,"currency":"CNY","urgeCooldownMinutes":30,"quoteBaseFeeMinor":300,"quotePerKmFeeMinor":100,
                 %s,
                 "changeReason":"初版配置"}""".formatted(DEFAULT_OPERATIONS_JSON);
        mvc.perform(post("/api/v2/admin/errand/config/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "018f0000-0000-7000-8000-0000000000aa")
                        .contentType("application/json").content(valid))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.payload.acceptWindowMinutes").value(120))
                .andExpect(jsonPath("$.payload.itemValueCeilingMinor").value(500000));

        var draftAudit = audit.appended.get(0);
        assertThat(draftAudit.action()).isEqualTo(AdminAuditService.SensitiveAction.CONFIG_DRAFT_SAVE.actionCode());
        assertThat(draftAudit.tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
        assertThat(draftAudit.actorId()).isEqualTo(V2AdminEndpointHarness.ADMIN);
        assertThat(draftAudit.reason()).isEqualTo("初版配置");
        assertThat(draftAudit.beforeSummary()).isNull();
        assertThat(draftAudit.afterSummary()).contains("version=0", "status=DRAFT", "pickupEvidenceReq=REQUIRED");
        assertThat(draftAudit.occurredAt()).isEqualTo(V2AdminEndpointHarness.T0);

        mvc.perform(post("/api/v2/admin/errand/config/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "018f0000-0000-7000-8000-0000000000ab")
                        .contentType("application/json").content(valid
                                .replace("\"pickupEvidenceReq\":\"REQUIRED\",\"pickupEvidenceMin\":1",
                                        "\"pickupEvidenceReq\":\"DISABLED\",\"pickupEvidenceMin\":1")))
                .andExpect(status().isUnprocessableEntity());

        // 整存整取：运营参数缺一格就是不完整的 payload，不按缺省值静默补齐
        mvc.perform(post("/api/v2/admin/errand/config/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "018f0000-0000-7000-8000-0000000000b8")
                        .contentType("application/json").content(valid.replace("\"acceptWindowMinutes\":120,", "")))
                .andExpect(status().isBadRequest());
        // 抽成越过 10%（1000 万分点）上限 → 400，不落草稿
        mvc.perform(post("/api/v2/admin/errand/config/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "018f0000-0000-7000-8000-0000000000b9")
                        .contentType("application/json").content(valid
                                .replace("\"platformCommissionBps\":300", "\"platformCommissionBps\":1001")))
                .andExpect(status().isBadRequest());
    }

    /** V147 运营参数十四格的上线缺省口径（与 ErrandOperationSettings.DEFAULTS 逐字一致）。 */
    private static final String DEFAULT_OPERATIONS_JSON = """
            "acceptWindowMinutes":120,"pickupWindowMinutes":120,"deliveryWindowMinutes":240,\
            "platformCommissionBps":300,"riderDefaultBps":100,"riderDefaultEnabled":true,\
            "riderDailyQuota":20,"riderMaxDistanceMeters":5000,\
            "receiptCodeLockMinutes":30,"receiptRegenerateCooldownSeconds":120,\
            "locationStaleMinutes":3,"locationJumpMeters":150,\
            "urgeMaxPerOrder":0,"itemValueCeilingMinor":500000""";

    @Test
    @DisplayName("发布走审批+审计；看板返回 published/drafts/history 三段；V147 运营参数原样往返")
    void configPublishAndBoard() throws Exception {
        String draft = """
                {"pickupEvidenceReq":"REQUIRED","pickupEvidenceMin":1,"pickupEvidenceMax":3,
                 "deliveryEvidenceReq":"REQUIRED","deliveryEvidenceMin":1,"deliveryEvidenceMax":3,
                 "phoneVisibleMinutes":30,"autoCompleteHours":48,"receiptCodeMaxAttempts":5,
                 "evidenceRetentionDays":180,"postSaleWindowDays":7,"riskExempt":false,
                 "minFeeMinor":200,"maxFeeMinor":10000000,"currency":"CNY","urgeCooldownMinutes":30,"quoteBaseFeeMinor":300,"quotePerKmFeeMinor":100,
                 %s,
                 "changeReason":"v1 配置"}""".formatted(DEFAULT_OPERATIONS_JSON
                .replace("\"acceptWindowMinutes\":120", "\"acceptWindowMinutes\":90")
                .replace("\"riderDefaultEnabled\":true", "\"riderDefaultEnabled\":false")
                .replace("\"urgeMaxPerOrder\":0", "\"urgeMaxPerOrder\":3"));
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
                .andExpect(jsonPath("$.published.payload.acceptWindowMinutes").value(90))
                .andExpect(jsonPath("$.published.payload.riderDefaultEnabled").value(false))
                .andExpect(jsonPath("$.published.payload.urgeMaxPerOrder").value(3))
                .andExpect(jsonPath("$.scheduled.length()").value(0))
                .andExpect(jsonPath("$.drafts.length()").value(0))
                .andExpect(jsonPath("$.history.length()").value(1));

        assertThat(audit.appended).hasSize(2);
        var publishAudit = audit.appended.get(1);
        assertThat(publishAudit.action()).isEqualTo(AdminAuditService.SensitiveAction.CONFIG_PUBLISH.actionCode());
        assertThat(publishAudit.tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
        assertThat(publishAudit.actorId()).isEqualTo(V2AdminEndpointHarness.ADMIN);
        assertThat(publishAudit.reason()).isEqualTo("v1 配置");
        assertThat(publishAudit.beforeSummary()).isNull();
        assertThat(publishAudit.afterSummary()).contains("version=1", "status=PUBLISHED", "acceptWindowMinutes=90",
                "approvalMemo=018f0000-0000-7000-8000-0000000000ae");
        assertThat(publishAudit.approvalRef()).isNull();
        assertThat(AdminAuditService.SensitiveAction.CONFIG_PUBLISH.requiresApproval()).isFalse();
        assertThat(publishAudit.occurredAt()).isEqualTo(V2AdminEndpointHarness.T0);

        mvc.perform(post("/api/v2/admin/errand/config/rollback")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "018f0000-0000-7000-8000-0000000000b3")
                        .contentType("application/json")
                        .content("{\"toVersion\":1,\"changeReason\":\"恢复本校稳定配置\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        var rollbackAudit = audit.appended.get(2);
        assertThat(rollbackAudit.action()).isEqualTo(AdminAuditService.SensitiveAction.CONFIG_ROLLBACK.actionCode());
        assertThat(rollbackAudit.reason()).isEqualTo("恢复本校稳定配置");
        assertThat(rollbackAudit.beforeSummary()).contains("version=1", "status=PUBLISHED");
        assertThat(rollbackAudit.afterSummary()).contains("version=2", "status=PUBLISHED", "acceptWindowMinutes=90");
        assertThat(rollbackAudit.tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
        assertThat(rollbackAudit.actorId()).isEqualTo(V2AdminEndpointHarness.ADMIN);
        assertThat(rollbackAudit.approvalRef()).isNull();
        assertThat(AdminAuditService.SensitiveAction.CONFIG_ROLLBACK.requiresApproval()).isFalse();
        assertThat(rollbackAudit.occurredAt()).isEqualTo(V2AdminEndpointHarness.T0);
    }

    @Test
    @DisplayName("定时发布：effectiveAt 在未来 → SCHEDULED，当前发布保持；撤销 → 204 且看板清空")
    void configScheduledPublishAndCancel() throws Exception {
        String draftBody = """
                {"pickupEvidenceReq":"REQUIRED","pickupEvidenceMin":2,"pickupEvidenceMax":3,
                 "deliveryEvidenceReq":"REQUIRED","deliveryEvidenceMin":1,"deliveryEvidenceMax":3,
                 "phoneVisibleMinutes":30,"autoCompleteHours":48,"receiptCodeMaxAttempts":5,
                 "evidenceRetentionDays":180,"postSaleWindowDays":7,"riskExempt":false,
                 "minFeeMinor":300,"maxFeeMinor":10000000,"currency":"CNY","urgeCooldownMinutes":30,"quoteBaseFeeMinor":300,"quotePerKmFeeMinor":100,
                 %s,
                 "changeReason":"v2 定时收紧"}""".formatted(DEFAULT_OPERATIONS_JSON);
        mvc.perform(post("/api/v2/admin/errand/config/drafts")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "018f0000-0000-7000-8000-0000000000af")
                        .contentType("application/json").content(draftBody))
                .andExpect(status().isCreated());
        String scheduledDraftId = draftIdOfFirstStoreEntry();

        mvc.perform(post("/api/v2/admin/errand/config/drafts/"
                        + scheduledDraftId + "/publish")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "018f0000-0000-7000-8000-0000000000b0")
                        .contentType("application/json")
                        .content("{\"approvalId\":\"018f0000-0000-7000-8000-0000000000b1\","
                                + "\"effectiveAt\":\"2099-01-01T00:00:00Z\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.effectiveAt").isNotEmpty());

        // 看板：scheduled 1 条、published 不存在（本用例没有立即发布历史）
        mvc.perform(get("/api/v2/admin/errand/config")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.published").doesNotExist())
                .andExpect(jsonPath("$.scheduled.length()").value(1));

        // 撤销 → 204；看板 → 已不在待生效
        mvc.perform(post("/api/v2/admin/errand/config/scheduled/"
                        + scheduledDraftId + "/cancel")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "018f0000-0000-7000-8000-0000000000b2")
                        .contentType("application/json")
                        .content("{\"changeReason\":\"校历调整，取消本次变更\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v2/admin/errand/config")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduled.length()").value(0));

        assertThat(audit.appended).hasSize(3);
        var cancelAudit = audit.appended.get(2);
        assertThat(cancelAudit.action()).isEqualTo(AdminAuditService.SensitiveAction.CONFIG_SCHEDULE_CANCEL.actionCode());
        assertThat(cancelAudit.reason()).isEqualTo("校历调整，取消本次变更");
        assertThat(cancelAudit.beforeSummary()).contains("version=1", "status=SCHEDULED", "pickupEvidenceMin=2");
        assertThat(cancelAudit.afterSummary()).contains("version=1", "status=SUPERSEDED", "pickupEvidenceMin=2");
        assertThat(cancelAudit.tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
        assertThat(cancelAudit.actorId()).isEqualTo(V2AdminEndpointHarness.ADMIN);
        assertThat(cancelAudit.occurredAt()).isEqualTo(V2AdminEndpointHarness.T0);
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
    // ------------------------------------------------------------------ V164 二手闲置跑腿价目表

    /**
     * 从未配置过价目表时读出来必须是缺省价（≤1kg ¥3 / ≤3kg ¥5 / ≤5kg ¥8 + 默认卖家承担），
     * 而不是"未启用"——缺行 ≠ 关闭，否则后台一上来就显示"没开"，运营会以为功能坏了。
     */
    @Test
    @DisplayName("V164 GET /secondhand-pricing：未配置 = 三档缺省价 + 默认卖家承担 + revision 0")
    void secondhandPricingDefaultsWhenNeverConfigured() throws Exception {
        mvc.perform(get("/api/v2/admin/errand/secondhand-pricing")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.defaultFeeBearer").value("SELLER"))
                .andExpect(jsonPath("$.tiers.length()").value(3))
                .andExpect(jsonPath("$.tiers[0].maxWeightGrams").value(1000))
                .andExpect(jsonPath("$.tiers[0].feeMinor").value(300))
                .andExpect(jsonPath("$.tiers[2].maxWeightGrams").value(5000))
                .andExpect(jsonPath("$.tiers[2].feeMinor").value(800))
                .andExpect(jsonPath("$.revision").value(0))
                .andExpect(jsonPath("$.updatedBy").doesNotExist());
    }

    /**
     * 保存要点：档位按重量升序重排成 1..N（后台删了中间一档也不留空洞）、revision 1→2、
     * 每次保存写一条 CONFIG_PUBLISH 审计。
     */
    @Test
    @DisplayName("V164 POST /secondhand-pricing：档位重排 + revision 1→2 + CONFIG_PUBLISH 审计")
    void secondhandPricingSaveRenumbersTiersAndAudits() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/secondhand-pricing")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-sh-pricing-1")
                        .contentType("application/json")
                        .content("{\"tiers\":[{\"tierNo\":5,\"maxWeightGrams\":5000,\"feeMinor\":1000},"
                                + "{\"tierNo\":2,\"maxWeightGrams\":1000,\"feeMinor\":400}],"
                                + "\"enabled\":true,\"defaultFeeBearer\":\"SELLER\",\"expectedRevision\":0}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tiers.length()").value(2))
                .andExpect(jsonPath("$.tiers[0].tierNo").value(1))
                .andExpect(jsonPath("$.tiers[0].maxWeightGrams").value(1000))
                .andExpect(jsonPath("$.tiers[0].feeMinor").value(400))
                .andExpect(jsonPath("$.tiers[1].tierNo").value(2))
                .andExpect(jsonPath("$.revision").value(1));

        mvc.perform(post("/api/v2/admin/errand/secondhand-pricing")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-sh-pricing-2")
                        .contentType("application/json")
                        .content("{\"tiers\":[{\"maxWeightGrams\":1000,\"feeMinor\":300}],"
                                + "\"enabled\":true,\"defaultFeeBearer\":\"BUYER\",\"expectedRevision\":1}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.defaultFeeBearer").value("BUYER"))
                .andExpect(jsonPath("$.revision").value(2));

        assertThat(audit.appended).hasSize(2);
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.CONFIG_PUBLISH.actionCode());
        assertThat(audit.appended.get(0).afterSummary()).contains("revision=1");
        assertThat(audit.appended.get(0).reason()).contains("2 档");
    }

    /** 两档重量上限相同是配置错误（不是顺序问题）：必须 400，不能自动合并或挑一个。 */
    @Test
    @DisplayName("V164 POST /secondhand-pricing：两档重量上限相同 → 400")
    void secondhandPricingRejectsNonIncreasingWeights() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/secondhand-pricing")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-sh-pricing-3")
                        .contentType("application/json")
                        .content("{\"tiers\":[{\"maxWeightGrams\":3000,\"feeMinor\":500},{\"maxWeightGrams\":3000,\"feeMinor\":700},"
                                + "{\"maxWeightGrams\":1000,\"feeMinor\":300}],"
                                + "\"enabled\":true,\"defaultFeeBearer\":\"SELLER\"}"))
                .andExpect(status().isBadRequest());
    }

    /** 承担方写错必须 400：静默回落成卖家承担等于偷偷替用户改了一次钱谁出。 */
    @Test
    @DisplayName("V164 POST /secondhand-pricing：承担方写错/缺幂等键 → 400")
    void secondhandPricingRejectsBadBearerAndMissingIdempotency() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/secondhand-pricing")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "idem-sh-pricing-4")
                        .contentType("application/json")
                        .content("{\"tiers\":[{\"maxWeightGrams\":1000,\"feeMinor\":300}],"
                                + "\"enabled\":true,\"defaultFeeBearer\":\"RIDER\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/v2/admin/errand/secondhand-pricing")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"tiers\":[{\"maxWeightGrams\":1000,\"feeMinor\":300}],"
                                + "\"enabled\":true,\"defaultFeeBearer\":\"SELLER\"}"))
                .andExpect(status().isBadRequest());
    }

    private static com.feige.v2.commerce.port.ErrandOrderRepository.AdminOrderSummary summary(ErrandAutoCompletionBlockReason reason) {
        var at = V2AdminEndpointHarness.T0;
        return new com.feige.v2.commerce.port.ErrandOrderRepository.AdminOrderSummary(ORDER_ID, "E20260301-0001",
                "DELIVERED_AWAITING_CONFIRMATION", null, reason.name(), "LOW", "NONE", at.plusSeconds(86400),
                at, null, PUBLISHER_ID, null, 2000L, "CNY", null, at, 7L, null, null, null, "NONE", null, null);
    }

    private static ErrandOrder rowOrder() {
        return rowOrder(ErrandAutoCompletionBlockReason.NONE);
    }

    private static ErrandOrder rowOrder(ErrandAutoCompletionBlockReason blockReason) {
        Map<String, Object> facts = new java.util.HashMap<>();
        facts.put("orderId", ORDER_ID);
        facts.put("tenantId", V2AdminEndpointHarness.TENANT_A);
        facts.put("orderNo", "E20260301-0001");
        facts.put("orderState", ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION);
        facts.put("completion", null);
        facts.put("blockReason", blockReason);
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
