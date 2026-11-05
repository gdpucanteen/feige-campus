package com.feige.v2.web.rest.money;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.domain.payment.RefundState;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.SerializationFeature;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 资金端点测试的公共台架：无容器 standalone MockMvc + 真过滤器链（trace → 认证），
 * 应用服务全部 Mockito 替身。token 语义与 {@code V2ContentEndpointHarness} 一致：
 * {@code student-token}=101 校学生、{@code other-token}=202 校学生、{@code stale-token} 已撤销。
 *
 * <p>领域替身一律走<b>领域自己的工厂</b>（{@code PaymentOrder.restore} / {@code RefundOrder.restore} /
 * 各读模型的规范构造器），不用反射或 mock 聚合：构造期不变式（分录金额非负、结算金额为正、
 * 钱包投影币种一致）正是"替身数据没在骗人"的保证。替身不满足不变式时异常在
 * {@code when(...).thenReturn(本方法)} 的实参求值阶段抛出，报出来的却是<b>下一个测试</b>的
 * UnfinishedStubbing。
 *
 * <p>序列化口径与真机一致（{@code default-property-inclusion: non_null} + ISO 时间戳 +
 * {@link V2ValueJsonModule} 的 {@code PublicId} 映射）：否则 "契约字段省略" 与 "下发 null"
 * 在测试里不可区分，而这两者在契约里是两回事。
 */
final class V2MoneyEndpointHarness {

    static final PublicId STUDENT = PublicId.random();
    static final PublicId OTHER_SCHOOL_STUDENT = PublicId.random();
    static final PublicId WALLET = PublicId.random();
    static final PublicId ORDER = PublicId.random();
    static final PublicId REFUND = PublicId.random();
    static final PublicId WITHDRAWAL = PublicId.random();
    static final PublicId ENTRY = PublicId.random();
    static final PublicId SOURCE = PublicId.random();
    static final long TENANT_A = 101L;
    static final long TENANT_B = 202L;
    static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");
    static final String MERCHANT = "1560000001";
    static final String CNY = "CNY";

    private V2MoneyEndpointHarness() {
    }

    static TenantApplicationService tenants() {
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(
                new AuthenticatedRequest(student(TENANT_A), claims(STUDENT, TENANT_A, ActorRole.STUDENT)));
        when(tenants.authenticate("other-token")).thenReturn(
                new AuthenticatedRequest(student(TENANT_B, OTHER_SCHOOL_STUDENT), claims(OTHER_SCHOOL_STUDENT, TENANT_B,
                        ActorRole.STUDENT)));
        when(tenants.authenticate("same-school-other-token")).thenReturn(
                new AuthenticatedRequest(student(TENANT_A, OTHER_SCHOOL_STUDENT), claims(OTHER_SCHOOL_STUDENT,
                        TENANT_A, ActorRole.STUDENT)));
        when(tenants.authenticate("stale-token"))
                .thenThrow(ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销"));
        return tenants;
    }

    static MockMvc mvc(Object controller, TenantApplicationService tenants) {
        JsonMapper viewMapper = JsonMapper.builder()
                .addModule(new V2ValueJsonModule())
                .changeDefaultPropertyInclusion(inc -> inc.withValueInclusion(JsonInclude.Include.NON_NULL))
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new JsonMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    static ActiveTenant student(long tenantId) {
        return student(tenantId, STUDENT);
    }

    static ActiveTenant student(long tenantId, PublicId actorId) {
        return new ActiveTenant(actorId, tenantId, tenantId, ActorRole.STUDENT, 1L, null);
    }

    static TokenClaims claims(PublicId actor, long tenantId, ActorRole role) {
        return new TokenClaims("token-1", actor, PublicId.random(), tenantId, 1L, tenantId, role, T0,
                T0.plusSeconds(900));
    }

    static Money cny(long minor) {
        return Money.ofMinor(minor, CNY);
    }

    // ------------------------------------------------------------------ 领域读模型替身

    /** 钱包投影：available/frozen 必须与 currency 一致，否则 {@link WalletAccount} 直接抛错。 */
    static WalletAccount wallet(long tenantId, PublicId accountId, long availableMinor, long frozenMinor) {
        return new WalletAccount(accountId, tenantId, STUDENT, CNY, cny(availableMinor), cny(frozenMinor), 3L, T0,
                "top-up:1");
    }

    static LedgerAccount walletAccount(long tenantId, PublicId accountId) {
        return LedgerAccount.open(accountId, tenantId, LedgerAccountType.USER_WALLET, STUDENT, CNY);
    }

    /**
     * 支付订单替身。{@code restore} 是仓储重建入口，不改写任何字段；
     * {@code refundedAmount} 与 {@code state} 可以组合出契约的 {@code PARTIAL_REFUNDED} 视图。
     */
    static PaymentOrder order(long tenantId, PaymentState state, long amountMinor, long refundedMinor) {
        return order(tenantId, PaymentChannel.WECHAT, state, amountMinor, refundedMinor);
    }

    static PaymentOrder order(long tenantId, PaymentChannel channel, PaymentState state, long amountMinor,
                              long refundedMinor) {
        // AUTHORIZED 订单带一份收银台参数，供断言"详情下发 gatewayParams、新单省略"。
        return PaymentOrder.restore(ORDER, tenantId, STUDENT, WALLET, WALLET, MERCHANT, channel,
                cny(amountMinor), state, cny(refundedMinor), "CH-TX-1", null, "trace-1", T0,
                T0.plusSeconds(1_800), state == PaymentState.CREATED || state == PaymentState.AUTHORIZED ? null : T0,
                T0.plusSeconds(60), 2L, null, "WALLET_TOP_UP", null, null);
    }

    static RefundOrder refund(long tenantId, RefundState state, long amountMinor) {
        return RefundOrder.restore(REFUND, tenantId, ORDER, WALLET, PaymentChannel.WECHAT, MERCHANT, cny(amountMinor),
                state, state == RefundState.SUCCEEDED ? "CH-RF-1" : null,
                state == RefundState.FAILED ? "渠道拒绝" : null, 0, null, "trace-1", T0, T0.plusSeconds(90), 1L);
    }

    /** 提现结算记录：{@code requestedAt} 是契约的 {@code createdAt}，{@code settledAt} 是 {@code paidAt}。 */
    static SettlementRecord withdrawalRecord(long tenantId, PublicId accountId, SettlementRecord.State state,
                                             long amountMinor) {
        return new SettlementRecord(WITHDRAWAL, "withdrawal:" + WITHDRAWAL + ":payout",
                SettlementCommand.SettlementKind.WITHDRAWAL,
                SettlementCommand.SettlementKind.WITHDRAWAL.idempotencySuffix(), tenantId, WITHDRAWAL, "withdrawal",
                accountId, null,
                cny(amountMinor), state, STUDENT, "trace-1", T0,
                state == SettlementRecord.State.SETTLED ? T0.plusSeconds(3_600) : null,
                state == SettlementRecord.State.FAILED ? "渠道拒绝出款" : null, null, null, 1L);
    }

    /**
     * 账本分录替身。金额恒为正、{@code balanceAfter} 非负且币种一致是 {@link LedgerEntry} 的
     * 构造期不变式；{@code sourceId} 非空（契约的 relatedId 由它来）。
     */
    static LedgerEntry entry(long tenantId, PublicId accountId, LedgerSourceType sourceType,
                             LedgerDirection direction, long amountMinor, long balanceAfterMinor) {
        return new LedgerEntry(ENTRY, "payment:" + SOURCE + ":capture", 1, tenantId, accountId, direction,
                LedgerBalanceSlot.AVAILABLE, cny(amountMinor), cny(balanceAfterMinor), sourceType, SOURCE,
                T0.plusSeconds(30), STUDENT, null);
    }
}
