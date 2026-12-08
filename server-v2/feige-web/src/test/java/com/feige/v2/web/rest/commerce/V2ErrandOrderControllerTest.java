package com.feige.v2.web.rest.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.AdminComplete;
import com.feige.v2.commerce.application.ErrandApplicationService.CancelErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.CompletionResult;
import com.feige.v2.commerce.application.ErrandApplicationService.ListErrands;
import com.feige.v2.commerce.application.ErrandApplicationService.OpenDispute;
import com.feige.v2.commerce.application.ErrandApplicationService.PlaceErrandOrder;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordDelivery;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordPickup;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandEvidenceService.EvidenceSubmission;
import com.feige.v2.commerce.application.ErrandFulfillmentConfigService;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.application.SettlementSubmission;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.port.ErrandOrderRepository.PartyRole;
import com.feige.v2.commerce.port.SettlementCommandPort.Outcome;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 跑腿订单交付面行为（V4）：每条路由 happy path + 未认证 401 + 一条并发/隔离用例
 * （抢单 CAS 冲突 ⇒ 领域 409；缺 Idempotency-Key ⇒ 400；接单携带定位同意 ⇒ 客户端无法绕过）。
 *
 * <p>V4 路由面：{@code /receipt-code}（收货码完成，用户"确认完成"入口移除）、{@code /dispute}
 * （待确认期异议 / 售后期争议）、{@code /cancel}（USER_CANCEL）。
 */
@DisplayName("跑腿订单交付面 V4（列表/接单/取送/收货码完成/异议/取消）")
class V2ErrandOrderControllerTest {

    private static final PublicId MEDIA_ONE = PublicId.random();
    private static final PublicId MEDIA_TWO = PublicId.random();

    private ErrandApplicationService errands;
    private ErrandEvidenceService evidence;
    private ErrandLocationService locations;
    private ErrandReceiptCodeService receiptCodes;
    private ErrandFulfillmentConfigService fulfillmentConfigs;
    private com.feige.v2.money.application.PaymentApplicationService payments;
    private com.feige.v2.money.application.WalletApplicationService wallets;
    private com.feige.v2.money.application.LedgerApplicationService ledger;
    private com.feige.v2.content.port.AuthorQueryPort authors;
    private com.feige.v2.web.rest.commerce.V2ErrandOrderController controller;
    private com.feige.v2.commerce.application.ErrandRiderInviteService riderInvites;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        errands = mock(ErrandApplicationService.class);
        evidence = mock(ErrandEvidenceService.class);
        locations = mock(ErrandLocationService.class);
        receiptCodes = mock(ErrandReceiptCodeService.class);
        fulfillmentConfigs = mock(ErrandFulfillmentConfigService.class);
        // 运营参数（V147）：发布配置的价值声明上限随下单命令进用例；缺省口径与上线前一致（¥5000）
        when(fulfillmentConfigs.operationsOf(anyLong()))
                .thenReturn(com.feige.v2.commerce.domain.errand.ErrandOperationSettings.DEFAULTS);
        payments = mock(com.feige.v2.money.application.PaymentApplicationService.class);
        wallets = mock(com.feige.v2.money.application.WalletApplicationService.class);
        ledger = mock(com.feige.v2.money.application.LedgerApplicationService.class);
        authors = mock(com.feige.v2.content.port.AuthorQueryPort.class);
        riderInvites = mock(com.feige.v2.commerce.application.ErrandRiderInviteService.class);
        controller = new V2ErrandOrderController(errands, evidence, locations, receiptCodes, fulfillmentConfigs,
                payments, wallets, ledger, authors,
                com.feige.v2.web.rest.money.V2ChannelPaymentTestSupport.boundSupport(3301L));
        controller.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE,
                com.feige.v2.contracts.access.BusinessAction.Baseline.CONDITIONAL, 1L));
        controller.setRiderInvites(riderInvites);
        mvc = V2CommerceEndpointHarness.mvc(controller,
                V2CommerceEndpointHarness.tenants());
    }

    // ------------------------------------------------------------------ 列表

    @Test
    @DisplayName("GET /errand/orders：PUBLISHER 视角取自己发布的单，未接单时 rider 整体省略")
    void listPublishedOrders() throws Exception {
        when(errands.listMine(any(), any())).thenReturn(new CursorPage<>(
                List.of(V2CommerceEndpointHarness.publishedErrand()), null, false));

        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.items[0].state").value("PAID"))
                .andExpect(jsonPath("$.items[0].publisher.authorId").value(V2CommerceEndpointHarness.STUDENT.value()))
                .andExpect(jsonPath("$.items[0].rider").doesNotExist())
                .andExpect(jsonPath("$.items[0].serviceType").doesNotExist())
                .andExpect(jsonPath("$.items[0].pickupCode").doesNotExist())
                .andExpect(jsonPath("$.items[0].evidencePolicy.pickup.requirement").value("OPTIONAL"))
                .andExpect(jsonPath("$.items[0].evidencePolicy.pickup.minCount").value(0))
                .andExpect(jsonPath("$.items[0].evidencePolicy.delivery.requirement").value("REQUIRED"))
                .andExpect(jsonPath("$.items[0].evidencePolicy.delivery.minCount").value(1))
                .andExpect(jsonPath("$.items[0].rewardAmountMinor").value(2000))
                .andExpect(jsonPath("$.items[0].currency").value("CNY"))
                .andExpect(jsonPath("$.items[0].pickupLocation").value("一号宿舍楼"))
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.hasMore").value(false));

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        ArgumentCaptor<ListErrands> query = ArgumentCaptor.forClass(ListErrands.class);
        verify(errands).listMine(actor.capture(), query.capture());
        assertThat(actor.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
        assertThat(actor.getValue().actorId()).isEqualTo(V2CommerceEndpointHarness.STUDENT);
        assertThat(query.getValue().role()).isEqualTo(PartyRole.PUBLISHER);
        assertThat(query.getValue().limit()).isEqualTo(20);
    }

    @Test
    @DisplayName("GET /errand/orders：20 条本人订单批量读取唯一参与者资料，不逐单查询作者")
    void listMineLoadsPartyProfilesInOneBatch() throws Exception {
        List<ErrandOrder> orders = java.util.stream.IntStream.range(0, 19)
                .mapToObj(ignored -> V2CommerceEndpointHarness.publishedErrand())
                .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        orders.add(V2CommerceEndpointHarness.acceptedErrand());
        List<PublicId> partyIds = List.of(V2CommerceEndpointHarness.STUDENT,
                V2CommerceEndpointHarness.COUNTERPARTY, V2CommerceEndpointHarness.RIDER);
        when(authors.findAuthors(partyIds)).thenReturn(List.of(
                new com.feige.v2.contracts.identity.AuthorSnapshot(V2CommerceEndpointHarness.STUDENT,
                        "发单同学", V2CommerceEndpointHarness.TENANT_A,
                        com.feige.v2.contracts.access.VerificationStatus.VERIFIED, false),
                new com.feige.v2.contracts.identity.AuthorSnapshot(V2CommerceEndpointHarness.COUNTERPARTY,
                        "对方同学", V2CommerceEndpointHarness.TENANT_A,
                        com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED, false),
                new com.feige.v2.contracts.identity.AuthorSnapshot(V2CommerceEndpointHarness.RIDER,
                        "接单同学", V2CommerceEndpointHarness.TENANT_A,
                        com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED, false)));
        when(errands.listMine(any(), any())).thenReturn(new CursorPage<>(orders, null, false));

        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(20))
                .andExpect(jsonPath("$.items[0].publisher.handle").value("发单同学"))
                .andExpect(jsonPath("$.items[19].publisher.handle").value("对方同学"))
                .andExpect(jsonPath("$.items[19].rider.handle").value("接单同学"))
                .andExpect(jsonPath("$.items[19].rider.verification").value("UNVERIFIED"));

        verify(authors).findAuthors(partyIds);
        verify(authors, never()).findAuthor(any());
    }

    @Test
    @DisplayName("跑腿待付款单的支付截止（V186）：与二手同一枚后台键，服务端给了才下发；关窗不下发")
    void errandPaymentDeadlineProjection() throws Exception {
        java.time.Instant payBy = V2CommerceEndpointHarness.T0.plusSeconds(600);
        when(errands.listMine(any(), any())).thenReturn(new CursorPage<>(
                List.of(V2CommerceEndpointHarness.publishedErrand()), null, false));
        when(errands.paymentDeadline(any())).thenReturn(java.util.Optional.of(payBy));
        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].paymentDeadlineAt").exists());

        // 后台设成"不自动关单" → 读侧返回空 → 一格都不下发
        when(errands.paymentDeadline(any())).thenReturn(java.util.Optional.empty());
        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].paymentDeadlineAt").doesNotExist());
    }

    @Test
    @DisplayName("跑腿四个节点时限（V185）：接单/取货/送达/售后期截止按订单事实原样下发；未发生的缺席")
    void errandNodeDeadlineProjection() throws Exception {
        java.time.Instant acceptance = V2CommerceEndpointHarness.T0.plusSeconds(1_200);
        java.time.Instant pickup = V2CommerceEndpointHarness.T0.plusSeconds(3_600);
        java.time.Instant delivery = V2CommerceEndpointHarness.T0.plusSeconds(7_200);
        java.time.Instant postSale = V2CommerceEndpointHarness.T0.plusSeconds(604_800);
        java.util.Map<String, Object> deadlines = new java.util.HashMap<>();
        deadlines.put("acceptanceDeadline", acceptance);
        deadlines.put("pickupDeadline", pickup);
        deadlines.put("deliveryDeadline", delivery);
        deadlines.put("postSaleDeadline", postSale);
        com.feige.v2.commerce.domain.errand.ErrandOrder accepted = V2CommerceEndpointHarness.errandOrder(
                com.feige.v2.commerce.domain.errand.ErrandOrderState.ACCEPTED,
                V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.RIDER,
                V2CommerceEndpointHarness.T0.plusSeconds(600), deadlines);
        when(errands.listMine(any(), any())).thenReturn(new CursorPage<>(List.of(accepted), null, false));

        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].acceptanceDeadlineAt").exists())
                .andExpect(jsonPath("$.items[0].pickupDeadlineAt").exists())
                .andExpect(jsonPath("$.items[0].deliveryDeadlineAt").exists())
                .andExpect(jsonPath("$.items[0].postSaleDeadlineAt").exists());

        // 还没付款的单：没有接单窗口 → 一格都不下发，客户端不该兜默认倒计时
        when(errands.listMine(any(), any())).thenReturn(new CursorPage<>(
                List.of(V2CommerceEndpointHarness.publishedErrand()), null, false));
        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].acceptanceDeadlineAt").doesNotExist())
                .andExpect(jsonPath("$.items[0].pickupDeadlineAt").doesNotExist())
                .andExpect(jsonPath("$.items[0].deliveryDeadlineAt").doesNotExist())
                .andExpect(jsonPath("$.items[0].postSaleDeadlineAt").doesNotExist());
    }

    @Test
    @DisplayName("GET /errand/orders?role=RIDER：骑手视角换谓词列，租户与当事人仍取自 token")
    void listRiderOrders() throws Exception {
        when(errands.listMine(any(), any())).thenReturn(new CursorPage<>(
                List.of(V2CommerceEndpointHarness.acceptedErrand()), "cursor-2", true));

        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("role", "RIDER")
                        .param("cursor", V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state").value("ACCEPTED"))
                .andExpect(jsonPath("$.items[0].rider.authorId").value(V2CommerceEndpointHarness.RIDER.value()))
                .andExpect(jsonPath("$.items[0].acceptedAt").value("2026-03-01T00:10:00Z"))
                .andExpect(jsonPath("$.nextCursor").value("cursor-2"));

        ArgumentCaptor<ListErrands> query = ArgumentCaptor.forClass(ListErrands.class);
        verify(errands).listMine(any(), query.capture());
        assertThat(query.getValue().role()).isEqualTo(PartyRole.RIDER);
        assertThat(query.getValue().cursor()).isEqualTo(V2CommerceEndpointHarness.ORDER.value());
    }

    @Test
    @DisplayName("GET /errand/orders：V4 状态是单值词表（不再有独立 DELIVERED 词需要 503），非法 role/游标仍 400")
    void listGuardsParameters() throws Exception {
        when(errands.listMine(any(), any())).thenReturn(new CursorPage<>(List.of(), null, false));
        // state 过滤在 V4 是服务端单值词表的能力，不再是"能力未配置"的 503 路径
        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("state", "DELIVERED_AWAITING_CONFIRMATION"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        ArgumentCaptor<ListErrands> stateQuery = ArgumentCaptor.forClass(ListErrands.class);
        verify(errands).listMine(any(), stateQuery.capture());
        assertThat(stateQuery.getValue().state()).isEqualTo(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION);

        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("state", "NOT_A_STATE"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("role", "ADMIN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("limit", "500"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    // ------------------------------------------------------------------ 接单广场

    @Test
    @DisplayName("GET /errand/orders/open：本校 PAID 池游标分页，租户/游标/limit 原样进用例")
    void listsOpenPoolForOwnSchool() throws Exception {
        when(errands.openPool(any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new CursorPage<>(List.of(V2CommerceEndpointHarness.publishedErrand()), null, false));

        mvc.perform(get("/api/v2/errand/orders/open")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.items[0].state").value("PAID"))
                .andExpect(jsonPath("$.items[0].publisher.authorId")
                        .value(V2CommerceEndpointHarness.STUDENT.value()))
                .andExpect(jsonPath("$.items[0].rider").doesNotExist())
                .andExpect(jsonPath("$.items[0].pickupCode").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.hasMore").value(false));

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(errands).openPool(actor.capture(), org.mockito.ArgumentMatchers.eq((String) null),
                org.mockito.ArgumentMatchers.eq(20));
        assertThat(actor.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
        assertThat(actor.getValue().actorId()).isEqualTo(V2CommerceEndpointHarness.STUDENT);
    }

    @Test
    @DisplayName("GET /errand/orders/open：跨校事实不进池——租户只能来自令牌，不接 schoolId 参数")
    void openPoolIsScopedToTokenTenant() throws Exception {
        when(errands.openPool(any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new CursorPage<>(List.of(), null, false));

        // schoolId 即便出现在查询串里也不是过滤器：仓储谓词只认令牌租户，参数被原样忽略。
        mvc.perform(get("/api/v2/errand/orders/open")
                        .header("Authorization", "Bearer student-token")
                        .param("schoolId", String.valueOf(V2CommerceEndpointHarness.TENANT_B))
                        .param("cursor", V2CommerceEndpointHarness.ORDER.value())
                        .param("limit", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(errands).openPool(actor.capture(), org.mockito.ArgumentMatchers.eq(V2CommerceEndpointHarness.ORDER.value()),
                org.mockito.ArgumentMatchers.eq(50));
        assertThat(actor.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("GET /errand/orders/open：拼错的游标 400，不静默当作首页")
    void openPoolRejectsMalformedCursor() throws Exception {
        mvc.perform(get("/api/v2/errand/orders/open")
                        .header("Authorization", "Bearer student-token")
                        .param("cursor", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(errands);
    }

    // ------------------------------------------------------------------ 骑手接单

    @Test
    @DisplayName("POST /{id}/accept：定位同意 + 首点进领域，服务端计数入口（客户端没有 acceptedCountToday 注入面）")
    void acceptCarriesLocationConsent() throws Exception {
        ErrandOrder.LocationConsent consent = new ErrandOrder.LocationConsent(1, "rider-terms-2026-09",
                Instant.parse("2026-03-01T00:09:00Z"), 30.6586D, 104.0634D, 20,
                Instant.parse("2026-03-01T00:09:00Z"));
        when(locations.buildConsentForAccept(anyLong(), any(), anyInt(), any(), anyDouble(), anyDouble(),
                anyInt(), any())).thenReturn(consent);
        when(errands.acceptOwnOrder(any(), eq(consent), any(), any()))
                .thenReturn(V2CommerceEndpointHarness.acceptedErrand());

        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("""
                                {"consentVersion":1,"consentTextVersion":"rider-terms-2026-09",
                                 "latitude":30.6586,"longitude":104.0634,"accuracyMeters":20,
                                 "capturedAt":"2026-03-01T00:09:00Z"}""")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.state").value("ACCEPTED"))
                .andExpect(jsonPath("$.riderEarningAmountMinor").doesNotExist());

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(errands).acceptOwnOrder(eq(V2CommerceEndpointHarness.ORDER), eq(consent), actor.capture(), any());
        // 骑手身份只来自 token：客户端无法在 accept 里指一个"配额还没用满"的他人 ID
        assertThat(actor.getValue().actorId()).isEqualTo(V2CommerceEndpointHarness.STUDENT);
        assertThat(actor.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("POST /{id}/accept：缺定位同意字段的请求体 400（定位门槛在请求校验层就拦住）")
    void acceptRequiresConsentFields() throws Exception {
        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"latitude\":30.6586}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(errands);
    }

    @Test
    @DisplayName("POST /{id}/accept：并发抢单落败方拿到 409 ERRAND_ALREADY_TAKEN（CAS 只放一个胜出者）")
    void losingTheAcceptRaceIsConflict() throws Exception {
        when(errands.acceptOwnOrder(any(), any(), any(), any()))
                .thenThrow(ErrorCode.ERRAND_ALREADY_TAKEN.of("订单已被其他骑手抢先接单"));

        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(acceptBody()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERRAND_ALREADY_TAKEN"));
    }

    @Test
    @DisplayName("POST /{id}/accept：资质不符 403、未认证 401、缺幂等键 400")
    void acceptGuards() throws Exception {
        when(errands.acceptOwnOrder(any(), any(), any(), any()))
                .thenThrow(ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE.of("当日已接单量达到配额"));
        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(acceptBody()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERRAND_RIDER_NOT_ELIGIBLE"));
        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(acceptBody()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        // 坐标越界（P2-20）：契约、DTO、应用层、领域层原先四层全缺，任意 double（含 NaN/±Infinity）
        // 都能作为"可信首点"落库；现在 DTO 层就拦下，请求不进入应用服务。
        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(acceptBody().replace("\"latitude\":30.6586", "\"latitude\":120.0")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .contentType("application/json")
                        .content(acceptBody()))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ 取货与送达

    @Test
    @DisplayName("POST /{id}/pickup：证据随动作提交，凭证引用 = 媒体 ID 串传给领域")
    void riderPicksUp() throws Exception {
        when(errands.markPickedUp(any(), any())).thenReturn(V2CommerceEndpointHarness.acceptedErrand());

        mvc.perform(post("/api/v2/errand/orders/{id}/pickup", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(stageBody())
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pickupCode").doesNotExist());

        ArgumentCaptor<EvidenceSubmission> submitted = ArgumentCaptor.forClass(EvidenceSubmission.class);
        verify(evidence).submit(submitted.capture(), any(), any());
        assertThat(submitted.getValue().stage().name()).isEqualTo("PICKUP");
        assertThat(submitted.getValue().mediaIds()).containsExactly(MEDIA_ONE, MEDIA_TWO);

        ArgumentCaptor<RecordPickup> command = ArgumentCaptor.forClass(RecordPickup.class);
        verify(errands).markPickedUp(command.capture(), any());
        assertThat(command.getValue().evidenceReference())
                .isEqualTo(MEDIA_ONE.value() + "," + MEDIA_TWO.value());
        assertThat(command.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("POST /{id}/pickup：缺幂等键 400、他人订单由领域判 403")
    void pickupGuards() throws Exception {
        when(errands.markPickedUp(any(), any())).thenThrow(ErrorCode.ACCESS_DENIED.of("取货只能由接单骑手执行"));
        mvc.perform(post("/api/v2/errand/orders/{id}/pickup", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(stageBody()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/errand/orders/{id}/pickup", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(stageBody()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("POST /{id}/deliver：送达证据 + note 原样进领域")
    void riderDelivers() throws Exception {
        when(errands.markDelivered(any(), any())).thenReturn(V2CommerceEndpointHarness.acceptedErrand());

        mvc.perform(post("/api/v2/errand/orders/{id}/deliver", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"evidence\":{\"mediaIds\":[\"" + MEDIA_ONE.value() + "\",\""
                                + MEDIA_TWO.value() + "\"],"
                                + "\"capturedAt\":\"2026-03-01T00:20:00Z\"},\"note\":\"放在门口\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<RecordDelivery> command = ArgumentCaptor.forClass(RecordDelivery.class);
        verify(errands).markDelivered(command.capture(), any());
        assertThat(command.getValue().evidenceReference()).isEqualTo(MEDIA_ONE.value() + "," + MEDIA_TWO.value());
        assertThat(command.getValue().note()).isEqualTo("放在门口");
    }

    // ------------------------------------------------------------------ 收货码完成（V4 替代用户确认）

    @Test
    @DisplayName("POST /{id}/receipt-code：完成并投递骑手收益命令，响应取 CompletionResult 里的订单")
    void receiptCodeCompletesOrder() throws Exception {
        ErrandOrder completed = V2CommerceEndpointHarness.errandOrder(ErrandOrderState.COMPLETED_MANUAL,
                V2CommerceEndpointHarness.COUNTERPARTY, V2CommerceEndpointHarness.RIDER,
                V2CommerceEndpointHarness.T0.plusSeconds(600));
        when(completed.riderEarning()).thenReturn(Money.ofCnyMinor(1_940L));
        when(completed.settlementState()).thenReturn(
                com.feige.v2.commerce.domain.support.SettlementState.SETTLEMENT_REQUESTED);
        CompletionResult result = new CompletionResult(completed,
                new SettlementSubmission(mock(SettlementCommand.class), Outcome.ACCEPTED));
        when(errands.finishReceiptCodeCompletion(anyLong(), any(), any(), any(), any(), any()))
                .thenReturn(result);

        mvc.perform(post("/api/v2/errand/orders/{id}/receipt-code", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"code\":\"4321\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("COMPLETED_MANUAL"))
                .andExpect(jsonPath("$.riderEarningAmountMinor").value(1_940))
                .andExpect(jsonPath("$.riderEarningSettlementState").value("SETTLEMENT_REQUESTED"))
                .andExpect(jsonPath("$.settlementId").doesNotExist());

        verify(errands).finishReceiptCodeCompletion(eq(V2CommerceEndpointHarness.TENANT_A),
                eq(V2CommerceEndpointHarness.ORDER), eq("4321"), any(), any(), any());
    }

    @Test
    @DisplayName("POST /{id}/receipt-code：错误码 422 带剩余次数语义、锁定 429")
    void receiptCodeGuards() throws Exception {
        // doThrow 而不是 when(...).thenThrow：重打桩时 when() 会再调用一次 mock，
        // 上一个"抛异常"桩会把异常直接抛进测试（Mockito 的经典坑）。
        org.mockito.Mockito.doThrow(ErrorCode.ERRAND_RECEIPT_CODE_INVALID.of("收货码不正确，剩余次数 2"))
                .when(errands).finishReceiptCodeCompletion(anyLong(), any(), any(), any(), any(), any());
        mvc.perform(post("/api/v2/errand/orders/{id}/receipt-code", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"code\":\"9999\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ERRAND_RECEIPT_CODE_INVALID"));

        org.mockito.Mockito.doThrow(ErrorCode.ERRAND_RECEIPT_CODE_LOCKED.of("收货码已锁定，请联系客服"))
                .when(errands).finishReceiptCodeCompletion(anyLong(), any(), any(), any(), any(), any());
        mvc.perform(post("/api/v2/errand/orders/{id}/receipt-code", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"code\":\"9999\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("ERRAND_RECEIPT_CODE_LOCKED"));
    }

    // ------------------------------------------------------------------ 异议与取消

    @Test
    @DisplayName("POST /{id}/dispute：待确认期走异议、已完成走售后期争议（路由按状态分派）")
    void disputeRoutesByState() throws Exception {
        ErrandOrder awaiting = V2CommerceEndpointHarness.errandOrder(
                ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION, V2CommerceEndpointHarness.STUDENT,
                V2CommerceEndpointHarness.RIDER, V2CommerceEndpointHarness.T0.plusSeconds(600));
        ErrandOrder disputed = disputedOf(ErrandOrderState.DISPUTED);
        ErrandOrder completed = V2CommerceEndpointHarness.errandOrder(ErrandOrderState.COMPLETED_AUTO,
                V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.RIDER, null);
        ErrandOrder postDisputed = disputedOf(ErrandOrderState.POST_COMPLETION_DISPUTE);
        // 替身先造好再打桩：when() 进行中造 mock 会把两次 Mockito 会话混成一次（UnfinishedStubbing）
        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(awaiting, completed);
        when(errands.openDispute(any(), any())).thenReturn(disputed);
        when(errands.openPostCompletionDispute(any(), any())).thenReturn(postDisputed);

        mvc.perform(post("/api/v2/errand/orders/{id}/dispute", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"category\":\"NOT_DELIVERED\",\"description\":\"没收到货\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("DISPUTED"));

        verify(errands).openDispute(any(OpenDispute.class), any());

        mvc.perform(post("/api/v2/errand/orders/{id}/dispute", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"category\":\"DAMAGED\",\"description\":\"商品破损\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("POST_COMPLETION_DISPUTE"));

        verify(errands).openPostCompletionDispute(any(OpenDispute.class), any());
    }

    @Test
    @DisplayName("POST /{id}/dispute：重复异议 → 409 ERRAND_DISPUTE_ALREADY_OPEN（分流前拦下，不暴露状态机拒绝）")
    void duplicateDisputeUsesRegisteredErrorCode() throws Exception {
        // 订单已处于 DISPUTED：不再是 awaitingConfirmation，若不做前置守卫会被分流到售后期分支，
        // 在那里撞上 DISPUTED → POST_COMPLETION_DISPUTE 的状态机拒绝（P2-38）。
        ErrandOrder disputed = V2CommerceEndpointHarness.errandOrder(ErrandOrderState.DISPUTED,
                V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.RIDER, null);
        when(disputed.dispute()).thenReturn(new ErrandOrder.Dispute(
                com.feige.v2.commerce.domain.errand.ErrandDisputeStatus.OPEN, "NOT_DELIVERED", "没收到货",
                V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.T0, null, null));
        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(disputed);

        mvc.perform(post("/api/v2/errand/orders/{id}/dispute", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"category\":\"NOT_DELIVERED\",\"description\":\"再提一次\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERRAND_DISPUTE_ALREADY_OPEN"));

        verify(errands, never()).openDispute(any(OpenDispute.class), any());
        verify(errands, never()).openPostCompletionDispute(any(OpenDispute.class), any());
    }

    @Test
    @DisplayName("POST /{id}/cancel：取消原因与备注合成一句主张文本，closeKind 固定 USER_CANCEL")
    void cancelPublisherOrder() throws Exception {
        when(errands.cancel(any(), any())).thenReturn(V2CommerceEndpointHarness.errandOrder(
                ErrandOrderState.CANCELLED, V2CommerceEndpointHarness.STUDENT, null, null));

        mvc.perform(post("/api/v2/errand/orders/{id}/cancel", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"WRONG_INFO\",\"note\":\"地址写错了\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CANCELLED"));

        ArgumentCaptor<CancelErrand> command = ArgumentCaptor.forClass(CancelErrand.class);
        verify(errands).cancel(command.capture(), any());
        assertThat(command.getValue().reason()).isEqualTo("WRONG_INFO：地址写错了");
        assertThat(command.getValue().closeKind()).isEqualTo(com.feige.v2.commerce.domain.errand.ErrandCloseKind.USER_CANCEL);
    }

    @Test
    @DisplayName("POST /{id}/cancel：管理员在交付面上没有 approvalRef 可传 ⇒ 409 ADMIN_ACTION_REQUIRES_APPROVAL")
    void adminCancelSurfacesApprovalRequirement() throws Exception {
        when(errands.cancel(any(), any())).thenThrow(
                ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of("管理员强制操作必须携带审批引用"));

        mvc.perform(post("/api/v2/errand/orders/{id}/cancel", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"OTHER\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADMIN_ACTION_REQUIRES_APPROVAL"));
    }

    @Test
    @DisplayName("POST /{id}/cancel：骑手已接单后用户自己取消 ⇒ 409（领域要求走异议/违约回退入口）")
    void cancelAfterAcceptanceIsDenied() throws Exception {
        when(errands.cancel(any(), any()))
                .thenThrow(ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("骑手已接单，用户取消需走客服/管理员入口"));

        mvc.perform(post("/api/v2/errand/orders/{id}/cancel", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"PUBLISHER_CANCEL\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRADE_STATE_TRANSITION_DENIED"));
    }

    // ------------------------------------------------------------------ 发布

    @Test
    @DisplayName("POST /errand/orders：履约策略快照由服务端冻结，币种锁 CNY，租户/发布者取自令牌，201 + UNPAID")
    void createErrandOrderFreezesServerSidePolicy() throws Exception {
        ErrandFulfillmentPolicy policy = disabledEvidencePolicy();
        when(fulfillmentConfigs.publishedPolicy(V2CommerceEndpointHarness.TENANT_A))
                .thenReturn(Optional.of(policy));
        // V98：费用闸门与策略同源——控制器会再读本校配置的费用区间
        when(fulfillmentConfigs.publishedFeeBounds(V2CommerceEndpointHarness.TENANT_A))
                .thenReturn(Optional.of(new ErrandFulfillmentConfigService.FeeBounds(200, 10_000_000L)));
        when(errands.placeOrder(any(), any(), any())).thenReturn(
                V2CommerceEndpointHarness.errandOrder(ErrandOrderState.UNPAID,
                        V2CommerceEndpointHarness.STUDENT, null, null));

        mvc.perform(post("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(createBody())
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.state").value("UNPAID"))
                .andExpect(jsonPath("$.currency").value("CNY"));

        ArgumentCaptor<PlaceErrandOrder> command = ArgumentCaptor.forClass(PlaceErrandOrder.class);
        verify(errands).placeOrder(command.capture(), any(), any());
        assertThat(command.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
        assertThat(command.getValue().campusId()).isEqualTo(CAMPUS);
        assertThat(command.getValue().fee()).isEqualTo(Money.ofMinor(1_200L, "CNY"));
        assertThat(command.getValue().fulfillmentPolicy()).isSameAs(policy);
        // 物品事实（V74）：类型过词表闸归一为大写、描述/价值声明随命令进用例
        assertThat(command.getValue().itemType()).isEqualTo("CATERING");
        assertThat(command.getValue().itemDescription()).isEqualTo("一杯热奶茶");
        assertThat(command.getValue().itemValueMinor()).isEqualTo(1_500L);
        assertThat(command.getValue().itemValueCeilingMinor()).as("本校价值声明上限取发布配置，随命令进用例")
                .isEqualTo(500_000L);
        // 缺省值在交付层补齐：等级 1、距离 0；客户端没有策略/租户/发布者注入面
        assertThat(command.getValue().requiredRiderTier()).isEqualTo(1);
        assertThat(command.getValue().distanceMeters()).isZero();
    }

    @Test
    @DisplayName("POST /errand/orders：省略 campusId ⇒ 服务端填本校校区；外来 campusId ⇒ 400（不可自报绕过区域闸）")
    void campusIdIsServerResolved() throws Exception {
        when(fulfillmentConfigs.publishedPolicy(V2CommerceEndpointHarness.TENANT_A))
                .thenReturn(Optional.of(disabledEvidencePolicy()));
        when(fulfillmentConfigs.publishedFeeBounds(V2CommerceEndpointHarness.TENANT_A))
                .thenReturn(Optional.of(new ErrandFulfillmentConfigService.FeeBounds(200, 10_000_000L)));
        when(errands.placeOrder(any(), any(), any())).thenReturn(
                V2CommerceEndpointHarness.errandOrder(ErrandOrderState.UNPAID,
                        V2CommerceEndpointHarness.STUDENT, null, null));

        mvc.perform(post("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"pickUpPoint\":\"一号宿舍楼\",\"deliverToPoint\":\"图书馆\","
                                + "\"itemType\":\"CATERING\","
                                + "\"serviceWindowStart\":\"2026-03-01T00:00:00Z\","
                                + "\"serviceWindowEnd\":\"2026-03-01T01:00:00Z\","
                                + "\"feeAmountMinor\":1200,\"currency\":\"CNY\"}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<PlaceErrandOrder> command = ArgumentCaptor.forClass(PlaceErrandOrder.class);
        verify(errands).placeOrder(command.capture(), any(), any());
        assertThat(command.getValue().campusId())
                .as("省略 campusId 时由服务端按租户派生，客户端不再硬编码常量")
                .isEqualTo(CAMPUS);

        mvc.perform(post("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"campusId\":\"" + PublicId.random() + "\",\"pickUpPoint\":\"一号宿舍楼\","
                                + "\"deliverToPoint\":\"图书馆\",\"itemType\":\"CATERING\","
                                + "\"serviceWindowStart\":\"2026-03-01T00:00:00Z\","
                                + "\"serviceWindowEnd\":\"2026-03-01T01:00:00Z\","
                                + "\"feeAmountMinor\":1200,\"currency\":\"CNY\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(errands, org.mockito.Mockito.times(1)).placeOrder(any(), any(), any());
    }

    @Test
    @DisplayName("POST /errand/orders：itemType 词表外 ⇒ 400，不进用例")
    void unknownItemTypeIsRejected() throws Exception {
        when(fulfillmentConfigs.publishedPolicy(V2CommerceEndpointHarness.TENANT_A))
                .thenReturn(Optional.of(disabledEvidencePolicy()));
        when(fulfillmentConfigs.publishedFeeBounds(V2CommerceEndpointHarness.TENANT_A))
                .thenReturn(Optional.of(new ErrandFulfillmentConfigService.FeeBounds(200, 10_000_000L)));
        mvc.perform(post("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(createBody().replace("\"itemType\":\"CATERING\"", "\"itemType\":\"DIAMOND\"")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(errands, never()).placeOrder(any(), any(), any());
    }

    @Test
    @DisplayName("POST /errand/orders：本校未发布履约策略 503 fail-closed；缺幂等键/零费/未认证分别 400/400/401")
    void createErrandOrderGuards() throws Exception {
        when(fulfillmentConfigs.publishedPolicy(V2CommerceEndpointHarness.TENANT_A))
                .thenReturn(Optional.empty());
        mvc.perform(post("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(createBody()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));

        when(fulfillmentConfigs.publishedPolicy(V2CommerceEndpointHarness.TENANT_A))
                .thenReturn(Optional.of(disabledEvidencePolicy()));
        when(fulfillmentConfigs.publishedFeeBounds(V2CommerceEndpointHarness.TENANT_A))
                .thenReturn(Optional.of(new ErrandFulfillmentConfigService.FeeBounds(200, 10_000_000L)));
        // 缺幂等键：发单是资金相关写操作，不允许静默重试换新键
        mvc.perform(post("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(createBody()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        // 0 元跑腿不在担保交易范围（领域口径，交付层 @Positive 先拦）；缺 itemType 同样 400
        mvc.perform(post("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"pickUpPoint\":\"一号宿舍楼\",\"deliverToPoint\":\"图书馆\","
                                + "\"serviceWindowStart\":\"2026-03-01T00:00:00Z\","
                                + "\"serviceWindowEnd\":\"2026-03-01T01:00:00Z\","
                                + "\"feeAmountMinor\":0,\"currency\":\"CNY\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"pickUpPoint\":\"一号宿舍楼\",\"deliverToPoint\":\"图书馆\","
                                + "\"serviceWindowStart\":\"2026-03-01T00:00:00Z\","
                                + "\"serviceWindowEnd\":\"2026-03-01T01:00:00Z\","
                                + "\"feeAmountMinor\":1200,\"currency\":\"CNY\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        // 上限（P2-15）：天文数字会让完成时的金额运算溢出、订单再也无法完成，入口就必须拦下。
        // 除 fee 外全部合法（直接复用 createBody 只换金额），确保拒绝来自 upper bound 本身。
        mvc.perform(post("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(createBody().replace("\"feeAmountMinor\":1200", "\"feeAmountMinor\":10000001")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/errand/orders")
                        .contentType("application/json")
                        .content(createBody()))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ 去支付（发布者支付意图）

    private static final PublicId PAYMENT_ORDER = PublicId.random();
    private static final PublicId ESCROW_ACCOUNT = PublicId.random();
    private static final PublicId WALLET_ACCOUNT = PublicId.random();

    /** 支付意图替身：CREATED（契约 PAYING），bizType=ERRAND、bizId=订单号。 */
    private static com.feige.v2.money.domain.payment.PaymentOrder errandPayingIntent() {
        return com.feige.v2.money.domain.payment.PaymentOrder.restore(PAYMENT_ORDER,
                V2CommerceEndpointHarness.TENANT_A, V2CommerceEndpointHarness.STUDENT, WALLET_ACCOUNT,
                ESCROW_ACCOUNT, "M-2026", com.feige.v2.money.domain.payment.PaymentChannel.WECHAT,
                Money.ofCnyMinor(2_000L),
                com.feige.v2.money.domain.payment.PaymentState.CREATED, Money.ZERO_CNY,
                null, null, "trace-1", V2CommerceEndpointHarness.T0,
                V2CommerceEndpointHarness.T0.plusSeconds(1_800), null, V2CommerceEndpointHarness.T0, 1L,
                null, "ERRAND", V2CommerceEndpointHarness.ORDER, null);
    }

    @Test
    @DisplayName("POST /{id}/pay：发布者为 UNPAID 单建支付意图——金额=跑腿费，入账平台担保户，201 回 PaymentOrder")
    void payCreatesEscrowBoundPaymentIntent() throws Exception {
        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(
                V2CommerceEndpointHarness.errandOrder(ErrandOrderState.UNPAID,
                        V2CommerceEndpointHarness.STUDENT, null, null));
        when(payments.merchantIdOf(org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn("M-2026");
        when(wallets.findWalletAccount(org.mockito.ArgumentMatchers.anyLong(), any(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(java.util.Optional.empty());
        when(wallets.openWalletAccount(org.mockito.ArgumentMatchers.anyLong(), any(), any()))
                .thenReturn(com.feige.v2.money.domain.ledger.LedgerAccount.open(WALLET_ACCOUNT,
                        V2CommerceEndpointHarness.TENANT_A,
                        com.feige.v2.money.domain.ledger.LedgerAccountType.USER_WALLET,
                        V2CommerceEndpointHarness.STUDENT, "CNY"));
        when(ledger.findPlatformAccount(org.mockito.ArgumentMatchers.anyLong(), any(), any(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(java.util.Optional.empty());
        when(ledger.openAccount(any())).thenReturn(
                com.feige.v2.money.domain.ledger.LedgerAccount.openPlatformAccount(ESCROW_ACCOUNT,
                        V2CommerceEndpointHarness.TENANT_A,
                        com.feige.v2.money.domain.ledger.LedgerAccountType.PLATFORM_ESCROW,
                        com.feige.v2.money.domain.ledger.AccountNature.LIABILITY, "CNY"));
        when(payments.createPayment(any())).thenReturn(
                new com.feige.v2.money.application.PaymentApplicationService.CreatePaymentResult(
                        PAYMENT_ORDER, com.feige.v2.money.domain.payment.PaymentState.CREATED, false, null));
        when(payments.findForTenant(org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn(errandPayingIntent());

        mvc.perform(post("/api/v2/errand/orders/{id}/pay", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(PAYMENT_ORDER.value()))
                .andExpect(jsonPath("$.bizType").value("ERRAND"))
                .andExpect(jsonPath("$.bizId").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.amountMinor").value(2_000))
                .andExpect(jsonPath("$.status").value("PAYING"));

        ArgumentCaptor<com.feige.v2.money.application.PaymentApplicationService.CreatePaymentCommand> command =
                ArgumentCaptor.forClass(
                        com.feige.v2.money.application.PaymentApplicationService.CreatePaymentCommand.class);
        verify(payments).createPayment(command.capture());
        assertThat(command.getValue().payeeAccountId()).isEqualTo(ESCROW_ACCOUNT);
        assertThat(command.getValue().amount()).isEqualTo(Money.ofCnyMinor(2_000L));
        assertThat(command.getValue().bizType()).isEqualTo("ERRAND");
        assertThat(command.getValue().bizId()).isEqualTo(V2CommerceEndpointHarness.ORDER);
    }

    @Test
    @DisplayName("接单准入来源由当前有效邀请事实决定；无邀请走大厅动作，客户端不传来源")
    void acceptanceActionComesFromServerSideInviteLookup() throws Exception {
        when(locations.buildConsentForAccept(anyLong(), any(), anyInt(), any(), anyDouble(), anyDouble(), anyInt(), any()))
                .thenReturn(new com.feige.v2.commerce.domain.errand.ErrandOrder.LocationConsent(1,
                        "rider-terms-2026-09", V2CommerceEndpointHarness.T0, 30.6586D, 104.0634D, 20,
                        V2CommerceEndpointHarness.T0));
        when(errands.acceptOwnOrder(any(), any(), any(), any())).thenReturn(V2CommerceEndpointHarness.acceptedErrand());
        var selected = new java.util.ArrayList<com.feige.v2.contracts.access.BusinessAction>();
        controller.setActionDecisions(request -> {
            selected.add(request.action());
            return new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                    com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE,
                    com.feige.v2.contracts.access.BusinessAction.Baseline.CONDITIONAL, 1L);
        });
        when(riderInvites.hasActiveInvite(V2CommerceEndpointHarness.TENANT_A,
                V2CommerceEndpointHarness.ORDER, V2CommerceEndpointHarness.STUDENT)).thenReturn(true, false);
        String body = acceptBody();

        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk());

        assertThat(selected).containsExactly(
                com.feige.v2.contracts.access.BusinessAction.ERRAND_ACCEPT_INVITE,
                com.feige.v2.contracts.access.BusinessAction.ERRAND_ACCEPT_POOL);
        verify(riderInvites, times(2)).hasActiveInvite(V2CommerceEndpointHarness.TENANT_A,
                V2CommerceEndpointHarness.ORDER, V2CommerceEndpointHarness.STUDENT);
    }

    @Test
    @DisplayName("跑腿支付被学校动作拒绝时不会查渠道、开户或创建支付意图")
    void errandPayDeniedBySchoolActionCreatesNoPaymentIntent() throws Exception {
        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(
                V2CommerceEndpointHarness.errandOrder(ErrandOrderState.UNPAID,
                        V2CommerceEndpointHarness.STUDENT, null, null));
        controller.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                com.feige.v2.contracts.access.BusinessAction.Baseline.CONDITIONAL, 2L));

        mvc.perform(post("/api/v2/errand/orders/{id}/pay", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SCHOOL_ACTION_DENIED"));

        verify(payments).completedTradePayment(org.mockito.ArgumentMatchers.anyLong(), any(), any(), any(), any());
        org.mockito.Mockito.verifyNoMoreInteractions(payments);
        verifyNoInteractions(wallets, ledger);
    }

    @Test
    @DisplayName("POST /{id}/pay：非发布者 403；已支付/已接单 409（仅 UNPAID 可发起）")
    void payGuardsPartyAndState() throws Exception {
        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(
                V2CommerceEndpointHarness.errandOrder(ErrandOrderState.UNPAID,
                        V2CommerceEndpointHarness.COUNTERPARTY, null, null));
        mvc.perform(post("/api/v2/errand/orders/{id}/pay", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(
                V2CommerceEndpointHarness.publishedErrand());
        mvc.perform(post("/api/v2/errand/orders/{id}/pay", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRADE_STATE_TRANSITION_DENIED"));
        verify(payments, never()).createPayment(any());
    }

    @Test
    @DisplayName("POST /{id}/pay：渠道未装配 503 fail-closed——探针失败后不开户、不建单、不查支付")
    void payFailsClosedWhenChannelMissing() throws Exception {
        when(errands.findForParticipant(anyLong(), any(), any())).thenReturn(
                V2CommerceEndpointHarness.errandOrder(ErrandOrderState.UNPAID,
                        V2CommerceEndpointHarness.STUDENT, null, null));
        when(payments.merchantIdOf(org.mockito.ArgumentMatchers.anyLong(), any()))
                .thenThrow(ErrorCode.CAPABILITY_NOT_CONFIGURED.of("跑腿支付渠道未装配"));

        mvc.perform(post("/api/v2/errand/orders/{id}/pay", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));

        // merchantIdOf 本身就是 fail-closed 探针：探针失败后不允许任何资金侧写入
        verify(payments, never()).createPayment(any());
        verify(payments, never()).findForTenant(org.mockito.ArgumentMatchers.anyLong(), any());
        verifyNoInteractions(wallets, ledger);
    }

    // ------------------------------------------------------------------ 跨路由共性

    @ParameterizedTest
    @ValueSource(strings = {"accept", "pickup", "deliver", "receipt-code", "dispute", "cancel"})
    @DisplayName("动作路由：未认证一律 401，请求不进入 Controller")
    void everyRouteRequiresAuthentication(String action) throws Exception {
        mvc.perform(post("/api/v2/errand/orders/{id}/" + action, V2CommerceEndpointHarness.ORDER.value())
                        .contentType("application/json")
                        .content(acceptBody()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(get("/api/v2/errand/orders")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/errand/orders/open")).andExpect(status().isUnauthorized());
        verifyNoInteractions(errands);
    }

    @Test
    @DisplayName("超时关闭在 V4 是 CANCELLED + close_kind 事实，不再有独立 EXPIRED 词")
    void expiredOrderProjectsAsCancelled() throws Exception {
        ErrandOrder cancelled = V2CommerceEndpointHarness.errandOrder(ErrandOrderState.CANCELLED,
                V2CommerceEndpointHarness.STUDENT, null, null);
        when(cancelled.closeKind())
                .thenReturn(com.feige.v2.commerce.domain.errand.ErrandCloseKind.EXPIRED_NO_RIDER);
        when(errands.listMine(any(), any())).thenReturn(new CursorPage<>(List.of(cancelled), null, false));

        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state").value("CANCELLED"))
                .andExpect(jsonPath("$.items[0].closeKind").value("EXPIRED_NO_RIDER"));
    }

    // ------------------------------------------------------------------ 夹具

    private static String acceptBody() {
        return """
                {"consentVersion":1,"consentTextVersion":"rider-terms-2026-09",
                 "latitude":30.6586,"longitude":104.0634,"accuracyMeters":20,
                 "capturedAt":"2026-03-01T00:09:00Z"}""";
    }

    private static String createBody() {
        return "{\"campusId\":\"" + CAMPUS + "\",\"pickUpPoint\":\"一号宿舍楼\",\"deliverToPoint\":\"图书馆\","
                + "\"itemType\":\"CATERING\",\"itemDescription\":\"一杯热奶茶\",\"itemValueMinor\":1500,"
                + "\"serviceWindowStart\":\"2026-03-01T00:00:00Z\","
                + "\"serviceWindowEnd\":\"2026-03-01T01:00:00Z\","
                + "\"feeAmountMinor\":1200,\"currency\":\"CNY\"}";
    }

    /** 本校学校级校区（M2-2）：服务端由租户 ID 派生，测试常量必须与实现同源。 */
    private static final PublicId CAMPUS =
            com.feige.v2.kernel.id.SchoolCampusId.of(V2CommerceEndpointHarness.TENANT_A);

    /** 证据整体 DISABLED 的策略快照（交付层测试不关心证据门槛，只要构造过得了领域不变式）。 */
    private static ErrandFulfillmentPolicy disabledEvidencePolicy() {
        return new ErrandFulfillmentPolicy(1,
                new ErrandEvidencePolicy(ErrandEvidenceRequirement.DISABLED, 0, 0),
                new ErrandEvidencePolicy(ErrandEvidenceRequirement.DISABLED, 0, 0),
                30, 48, 5, 90, 7, false);
    }

    private static String stageBody() {
        return "{\"evidence\":{\"mediaIds\":[\"" + MEDIA_ONE.value() + "\",\"" + MEDIA_TWO.value()
                + "\"],\"capturedAt\":\"2026-03-01T00:15:00Z\"},\"note\":\"已取货\"}";
    }

    private static ErrandOrder disputedOf(ErrandOrderState state) {
        ErrandOrder disputed = V2CommerceEndpointHarness.errandOrder(state,
                V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.RIDER, null);
        when(disputed.dispute()).thenReturn(ErrandOrder.Dispute.none());
        return disputed;
    }

}
