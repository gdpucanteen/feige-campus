package com.feige.v2.web.rest.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.CancelErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.CompleteErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.CompletionResult;
import com.feige.v2.commerce.application.ErrandApplicationService.ListErrands;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordDelivery;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordPickup;
import com.feige.v2.commerce.application.SettlementSubmission;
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
 * 跑腿订单交付面行为：每条路由 happy path + 未认证 401 + 一条并发/隔离用例
 * （抢单 CAS 冲突 ⇒ 领域 409；缺 Idempotency-Key ⇒ 400；接单计数由服务端算 ⇒ 客户端无入口）。
 */
@DisplayName("跑腿订单交付面（下单/列表/接单/取货/送达/完成/取消）")
class V2ErrandOrderControllerTest {

    private static final PublicId MEDIA_ONE = PublicId.random();
    private static final PublicId MEDIA_TWO = PublicId.random();

    private ErrandApplicationService errands;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        errands = mock(ErrandApplicationService.class);
        mvc = V2CommerceEndpointHarness.mvc(new V2ErrandOrderController(errands, authors()),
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
                .andExpect(jsonPath("$.items[0].state").value("OPEN"))
                .andExpect(jsonPath("$.items[0].publisher.authorId").value(V2CommerceEndpointHarness.STUDENT.value()))
                .andExpect(jsonPath("$.items[0].rider").doesNotExist())
                .andExpect(jsonPath("$.items[0].serviceType").doesNotExist())
                .andExpect(jsonPath("$.items[0].pickupCode").doesNotExist())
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
    @DisplayName("GET /errand/orders：state 过滤与非法 role/游标分别 503 与 400，绝不静默返回错集")
    void listGuardsParameters() throws Exception {
        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("state", "DELIVERED"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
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
        verifyNoInteractions(errands);
    }

    // ------------------------------------------------------------------ 接单广场

    @Test
    @DisplayName("GET /errand/orders/open：本校 OPEN 池游标分页，租户/游标/limit 原样进用例")
    void listsOpenPoolForOwnSchool() throws Exception {
        when(errands.openPool(any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new CursorPage<>(List.of(V2CommerceEndpointHarness.publishedErrand()), null, false));

        mvc.perform(get("/api/v2/errand/orders/open")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.items[0].state").value("OPEN"))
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
    @DisplayName("POST /{id}/accept：无请求体也走服务端计数入口，客户端没有 acceptedCountToday 的注入面")
    void acceptIsCountedServerSide() throws Exception {
        when(errands.acceptOwnOrder(any(), any(), any()))
                .thenReturn(V2CommerceEndpointHarness.acceptedErrand());

        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.state").value("ACCEPTED"))
                .andExpect(jsonPath("$.riderEarningAmountMinor").doesNotExist());

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(errands).acceptOwnOrder(eq(V2CommerceEndpointHarness.ORDER), actor.capture(), any());
        // 骑手身份只来自 token：客户端无法在 accept 里指一个"配额还没用满"的他人 ID
        assertThat(actor.getValue().actorId()).isEqualTo(V2CommerceEndpointHarness.STUDENT);
        assertThat(actor.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("POST /{id}/accept：并发抢单落败方拿到 409 ERRAND_ALREADY_TAKEN（CAS 只放一个胜出者）")
    void losingTheAcceptRaceIsConflict() throws Exception {
        when(errands.acceptOwnOrder(any(), any(), any()))
                .thenThrow(ErrorCode.ERRAND_ALREADY_TAKEN.of("订单已被其他骑手抢先接单"));

        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERRAND_ALREADY_TAKEN"));
    }

    @Test
    @DisplayName("POST /{id}/accept：资质不符 403、未认证 401、缺幂等键 400")
    void acceptGuards() throws Exception {
        when(errands.acceptOwnOrder(any(), any(), any()))
                .thenThrow(ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE.of("当日已接单量达到配额"));
        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERRAND_RIDER_NOT_ELIGIBLE"));
        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/errand/orders/{id}/accept", V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ 取货与送达

    @Test
    @DisplayName("POST /{id}/pickup：取货码即凭证引用传给领域；weightKg 无字段可存因此不下发")
    void riderPicksUp() throws Exception {
        when(errands.markPickedUp(any(), any())).thenReturn(V2CommerceEndpointHarness.acceptedErrand());

        mvc.perform(post("/api/v2/errand/orders/{id}/pickup", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"pickupCode\":\"8421\",\"weightKg\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pickupCode").doesNotExist());

        ArgumentCaptor<RecordPickup> command = ArgumentCaptor.forClass(RecordPickup.class);
        verify(errands).markPickedUp(command.capture(), any());
        assertThat(command.getValue().evidenceReference()).isEqualTo("8421");
        assertThat(command.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("POST /{id}/pickup：取货码格式非法 400、缺幂等键 400、他人订单由领域判 403")
    void pickupGuards() throws Exception {
        when(errands.markPickedUp(any(), any())).thenThrow(ErrorCode.ACCESS_DENIED.of("取货只能由接单骑手执行"));
        mvc.perform(post("/api/v2/errand/orders/{id}/pickup", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"pickupCode\":\"ab\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/errand/orders/{id}/pickup", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"pickupCode\":\"8421\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/errand/orders/{id}/pickup", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"pickupCode\":\"8421\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("POST /{id}/deliver：凭证媒体 ID 组成引用串，note 原样进领域")
    void riderDelivers() throws Exception {
        when(errands.markDelivered(any(), any())).thenReturn(V2CommerceEndpointHarness.acceptedErrand());

        mvc.perform(post("/api/v2/errand/orders/{id}/deliver", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"proofMediaIds\":[\"" + MEDIA_ONE.value() + "\",\"" + MEDIA_TWO.value()
                                + "\"],\"note\":\"放在门口\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<RecordDelivery> command = ArgumentCaptor.forClass(RecordDelivery.class);
        verify(errands).markDelivered(command.capture(), any());
        assertThat(command.getValue().evidenceReference()).isEqualTo(MEDIA_ONE.value() + "," + MEDIA_TWO.value());
        assertThat(command.getValue().note()).isEqualTo("放在门口");
    }

    @Test
    @DisplayName("POST /{id}/deliver：proofMediaIds 是必填且至少一项（空数组由契约判 400）")
    void deliveryRequiresProof() throws Exception {
        mvc.perform(post("/api/v2/errand/orders/{id}/deliver", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"proofMediaIds\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(errands);
    }

    // ------------------------------------------------------------------ 完成与取消

    @Test
    @DisplayName("POST /{id}/complete：完成并投递骑手收益命令，响应取 CompletionResult 里的订单")
    void completeReturnsOrderNotSubmission() throws Exception {
        ErrandOrder completed = V2CommerceEndpointHarness.errandOrder(ErrandOrderState.COMPLETED,
                V2CommerceEndpointHarness.COUNTERPARTY, V2CommerceEndpointHarness.RIDER,
                V2CommerceEndpointHarness.T0.plusSeconds(600));
        when(completed.riderEarning()).thenReturn(Money.ofCnyMinor(1_940L));
        CompletionResult result = new CompletionResult(completed,
                new SettlementSubmission(mock(SettlementCommand.class), Outcome.ACCEPTED));
        when(errands.complete(any(), any())).thenReturn(result);

        mvc.perform(post("/api/v2/errand/orders/{id}/complete", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andExpect(jsonPath("$.riderEarningAmountMinor").value(1_940))
                .andExpect(jsonPath("$.settlementId").doesNotExist());

        ArgumentCaptor<CompleteErrand> command = ArgumentCaptor.forClass(CompleteErrand.class);
        verify(errands).complete(command.capture(), any());
        assertThat(command.getValue().approvalRef()).isNull();
        assertThat(command.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("POST /{id}/complete：重复完成 ⇒ 409 TRADE_ALREADY_COMPLETED（资金侧由幂等键兜住，但语义仍报冲突）")
    void duplicateCompleteIsConflict() throws Exception {
        when(errands.complete(any(), any()))
                .thenThrow(ErrorCode.TRADE_ALREADY_COMPLETED.of("重复完成被拒绝：结算命令已生成"));

        mvc.perform(post("/api/v2/errand/orders/{id}/complete", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRADE_ALREADY_COMPLETED"));
    }

    @Test
    @DisplayName("POST /{id}/cancel：取消原因与备注合成一句主张文本，落到领域自己的当事人判定")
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
    @DisplayName("POST /{id}/cancel：骑手已接单后用户自己取消 ⇒ 409（领域要求走违约回退入口）")
    void cancelAfterAcceptanceIsDenied() throws Exception {
        when(errands.cancel(any(), any()))
                .thenThrow(ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("骑手已接单，取消需要管理员审核"));

        mvc.perform(post("/api/v2/errand/orders/{id}/cancel", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"PUBLISHER_CANCEL\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRADE_STATE_TRANSITION_DENIED"));
    }

    // ------------------------------------------------------------------ 跨路由共性

    @ParameterizedTest
    @ValueSource(strings = {"accept", "pickup", "deliver", "complete", "cancel"})
    @DisplayName("五个动作路由：未认证一律 401，请求不进入 Controller")
    void everyRouteRequiresAuthentication(String action) throws Exception {
        mvc.perform(post("/api/v2/errand/orders/{id}/" + action, V2CommerceEndpointHarness.ORDER.value())
                        .contentType("application/json")
                        .content("{\"pickupCode\":\"8421\",\"proofMediaIds\":[\"" + MEDIA_ONE.value()
                                + "\"],\"reason\":\"OTHER\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(get("/api/v2/errand/orders")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/errand/orders/open")).andExpect(status().isUnauthorized());
        verifyNoInteractions(errands);
    }

    @Test
    @DisplayName("EXPIRED（无人接单超时/骑手违约回退）在契约枚举里没有位，按中止终态并入 CANCELLED")
    void expiredOrderProjectsAsCancelled() throws Exception {
        when(errands.listMine(any(), any())).thenReturn(new CursorPage<>(
                List.of(V2CommerceEndpointHarness.errandOrder(ErrandOrderState.EXPIRED,
                        V2CommerceEndpointHarness.STUDENT, null, null)), null, false));

        mvc.perform(get("/api/v2/errand/orders")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state").value("CANCELLED"));
    }

    private static com.feige.v2.content.port.AuthorQueryPort authors() {
        return new com.feige.v2.content.port.AuthorQueryPort() {
            @Override public java.util.Optional<com.feige.v2.contracts.identity.AuthorSnapshot> findAuthor(
                    com.feige.v2.kernel.id.PublicId authorId) { return java.util.Optional.empty(); }
            @Override public com.feige.v2.kernel.id.PublicId pseudonymFor(com.feige.v2.kernel.id.PublicId authorId,
                    long schoolId) { return com.feige.v2.kernel.id.PublicId.random(); }
            @Override public boolean connected(com.feige.v2.kernel.id.PublicId left,
                    com.feige.v2.kernel.id.PublicId right) { return false; }
        };
    }
}
