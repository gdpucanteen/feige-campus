package com.feige.v2.web.rest.commerce;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.TradeShippingState;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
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
 * commerce 订单交付面（二手 + 跑腿 + 骑手状态）测试的公共台架：无容器 standalone MockMvc +
 * 真过滤器链（trace → 认证），两个应用服务全部 Mockito 替身。
 *
 * <p>token 语义与 {@code V2ContentEndpointHarness} / {@code V2AdminEndpointHarness} 一致：
 * {@code student-token}=101 校学生、{@code other-token}=202 校学生、{@code admin-token}=101 校管理员、
 * {@code stale-token} 已撤销。租户与当事人 ID 只能从 token 推导，所以"传别的租户"在这套台架上
 * 唯一的表达方式就是换一个 token。
 *
 * <p>序列化口径刻意与真机一致（{@code default-property-inclusion=non_null}）：本竖切大量字段的正确
 * 处理方式是"领域无事实 → 不下发"，如果台架把 null 也序列化出去，
 * {@code jsonPath(...).doesNotExist()} 一类的断言就成了空断言。
 *
 * <p>订单聚合是带构造期不变式的 record（"已发货必须有发货时间""完成态必须已固化正的骑手收益"…），
 * 手搓一份合法实例的代价远高于本测试要证明的事，因此这里用 Mockito 替身<b>只喂视图映射读到的那几个
 * accessor</b>；状态机语义由 {@code feige-commerce} 的状态机测试负责，不在交付层重复证明。
 */
final class V2CommerceEndpointHarness {

    static final PublicId STUDENT = PublicId.random();
    static final PublicId COUNTERPARTY = PublicId.random();
    static final PublicId OTHER_SCHOOL_STUDENT = PublicId.random();
    static final PublicId RIDER = PublicId.random();
    static final PublicId ORDER = PublicId.random();
    static final PublicId LISTING = PublicId.random();
    static final PublicId CASE_ID = PublicId.random();
    static final long TENANT_A = 101L;
    static final long TENANT_B = 202L;
    static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");
    static final Money PRICE = Money.ofCnyMinor(12_800L);
    static final Money FEE = Money.ofCnyMinor(2_000L);
    static final String IDEMPOTENCY_KEY = "idem-2026-0301-0001";

    private V2CommerceEndpointHarness() {
    }

    /**
     * 令牌身份：{@code AuthenticatedRequest} 里的 {@link ActiveTenant} 与 {@link TokenClaims} 必须是
     * <b>同一个人</b>。生产里 ActiveTenant 由 claims 派生，台架里两者分开手搓——一旦 actor 不一致，
     * "租户与身份只来自 token"这类断言就会指着两个不同的人生气（本轮 2 例即此因）。
     */
    static TenantApplicationService tenants() {
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(
                new AuthenticatedRequest(student(STUDENT, TENANT_A), claims(STUDENT, TENANT_A, ActorRole.STUDENT)));
        when(tenants.authenticate("other-token")).thenReturn(
                new AuthenticatedRequest(student(OTHER_SCHOOL_STUDENT, TENANT_B),
                        claims(OTHER_SCHOOL_STUDENT, TENANT_B,
                        ActorRole.STUDENT)));
        when(tenants.authenticate("admin-token")).thenReturn(new AuthenticatedRequest(admin(TENANT_A),
                claims(COUNTERPARTY, TENANT_A, ActorRole.SCHOOL_ADMIN)));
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

    static ActiveTenant student(PublicId actor, long tenantId) {
        return new ActiveTenant(actor, tenantId, tenantId, ActorRole.STUDENT, 1L, null);
    }

    static ActiveTenant admin(long tenantId) {
        return new ActiveTenant(COUNTERPARTY, tenantId, tenantId, ActorRole.SCHOOL_ADMIN, 1L, null);
    }

    static TokenClaims claims(PublicId actor, long tenantId, ActorRole role) {
        return new TokenClaims("token-1", actor, PublicId.random(), tenantId, 1L, tenantId, role, T0,
                T0.plusSeconds(900));
    }

    // ------------------------------------------------------------------ 领域替身

    /**
     * 按"accessor 名 → 事实"给一个只读替身，<b>不用逐条 {@code when()}</b>。
     *
     * <p>原因不是风格：这些工厂在测试里写成 {@code when(service.method(...)).thenReturn(Harness.paidOrder())}，
     * 而 Java 先求值参数再调 {@code thenReturn}——也就是说工厂是在<b>外层 stubbing 尚未结束</b>的时候被调用的。
     * 工厂内部再出现一个 {@code when(...)}，Mockito 就把两次桩混成一次，报
     * {@code UnfinishedStubbingException} 并把整个测试类拖崩（本轮 17 例即此因）。
     * 用 {@link org.mockito.Mockito#mock(Class, org.mockito.stubbing.Answer)} 一次成型，
     * 工厂期间不碰任何桩状态，调用位置因此自由。
     *
     * <p>未在事实表里的 accessor 走 {@code RETURNS_DEFAULTS}，与"忘了 stub"的旧行为一致
     * （返回 null / 0 / 空集合），不会把"少喂一个字段"从失败变成通过。
     */
    private static <T> T facts(Class<T> type, Map<String, Object> values) {
        return mock(type, invocation -> {
            String accessor = invocation.getMethod().getName();
            return values.containsKey(accessor) ? values.get(accessor)
                    : org.mockito.Mockito.RETURNS_DEFAULTS.answer(invocation);
        });
    }

    private static Map<String, Object> factsOf(String accessor, Object value, Object... more) {
        Map<String, Object> values = new HashMap<>();
        values.put(accessor, value);
        for (int index = 0; index + 1 < more.length; index += 2) {
            values.put((String) more[index], more[index + 1]);
        }
        return values;
    }

    /**
     * 二手订单替身：只满足视图映射读到的事实。{@code completed} 决定"已签收未放款(CONFIRMED)"还是
     * "已放款(COMPLETED)"，其余状态轴按最小自洽组合给出。
     */
    static SecondhandOrder secondhandOrder(TradeOrderState orderState, PaymentState paymentState,
                                           TradeEscrowState escrowState, PublicId buyerId, PublicId sellerId,
                                           Money refunded, List<ArbitrationCase> arbitrations) {
        return facts(SecondhandOrder.class, factsOf("orderId", ORDER,
                "listingId", LISTING,
                "buyerId", buyerId,
                "sellerId", sellerId,
                "orderState", orderState,
                "paymentState", paymentState,
                "escrowState", escrowState,
                "shippingState", TradeShippingState.SHIPPED,
                "settlementState", SettlementState.NOT_SETTLED,
                "price", PRICE,
                "paymentRequired", PRICE.isPositive(),
                "refundedAmount", refunded,
                "arbitrations", arbitrations,
                "version", 3L,
                "createdAt", T0,
                "shippedAt", T0.plusSeconds(3_600),
                "receivedAt", T0.plusSeconds(7_200),
                "completedAt", T0.plusSeconds(7_200)));
    }

    /**
     * 二手订单替身（管理端仲裁队列用）：带 orderNo 与已付款金额，担保状态由调用方给，
     * 仲裁案用真实 {@code ArbitrationCase.file} 造的 FILED 案——队列读的是 {@code state()}，
     * 用桩替身会把这个字段变成 null，判定就假了。
     */
    static SecondhandOrder disputedOrder(TradeEscrowState escrowState, ArbitrationCase caseItem) {
        return facts(SecondhandOrder.class, factsOf("orderId", ORDER,
                "orderNo", "SH-TEST-0001",
                "listingId", LISTING,
                "buyerId", STUDENT,
                "sellerId", COUNTERPARTY,
                "orderState", TradeOrderState.COMPLETED,
                "paymentState", PaymentState.PAID,
                "escrowState", escrowState,
                "paidAmount", PRICE,
                "arbitrations", List.of(caseItem)));
    }

    /** 我买到的、已付款待发货的一单。 */
    static SecondhandOrder paidOrder() {
        return secondhandOrder(TradeOrderState.PAID, PaymentState.PAID, TradeEscrowState.HELD, STUDENT, COUNTERPARTY,
                Money.ZERO_CNY, List.of());
    }

    /** 买家已确认收货、担保资金处于可放款但尚未放出的一单。 */
    static SecondhandOrder confirmedOrder() {
        return secondhandOrder(TradeOrderState.COMPLETED, PaymentState.PAID, TradeEscrowState.RELEASE_READY, STUDENT,
                COUNTERPARTY, Money.ZERO_CNY, List.of());
    }

    /** 已全额放款的一单。 */
    static SecondhandOrder releasedOrder() {
        return secondhandOrder(TradeOrderState.COMPLETED, PaymentState.PAID, TradeEscrowState.RELEASED, STUDENT,
                COUNTERPARTY, Money.ZERO_CNY, List.of());
    }

    /** 我发布的跑腿单（尚无骑手）。 */
    static ErrandOrder publishedErrand() {
        return errandOrder(ErrandOrderState.PAID, STUDENT, null, null);
    }

    /** 我接下的跑腿单。 */
    static ErrandOrder acceptedErrand() {
        return errandOrder(ErrandOrderState.ACCEPTED, COUNTERPARTY, RIDER, T0.plusSeconds(600));
    }

    /** 跑腿订单替身：{@code earning} 为 null 表示"未固化骑手收益"（未完成）。 */
    static ErrandOrder errandOrder(ErrandOrderState orderState, PublicId publisherId, PublicId riderId,
                                   Instant acceptedAt) {
        return errandOrder(orderState, publisherId, riderId, acceptedAt, java.util.Map.of());
    }

    /** 同上，{@code extraFacts} 按 <b>聚合 accessor 名</b> 追加事实（如 {@code "pickupDeadline"}）。 */
    static ErrandOrder errandOrder(ErrandOrderState orderState, PublicId publisherId, PublicId riderId,
                                   Instant acceptedAt, java.util.Map<String, Object> extraFacts) {
        // contact-events 一类动作会把订单快照写进 StateMove 审计（StateAxes），替身一并喂上，
        // 免得交付层测试里拿 null 聚合类型撞出 VALIDATION_FAILED。
        java.util.Map<String, String> axes = new java.util.LinkedHashMap<>();
        axes.put(com.feige.v2.commerce.domain.support.StateAxes.AXIS_ORDER, orderState.name());
        axes.put(com.feige.v2.commerce.domain.support.StateAxes.AXIS_PAYMENT, PaymentState.PAID.name());
        axes.put(com.feige.v2.commerce.domain.support.StateAxes.AXIS_SETTLEMENT,
                SettlementState.NOT_SETTLED.name());
        java.util.Map<String, Object> values = factsOf("orderId", ORDER,
                "tenantId", TENANT_A,
                "publisherId", publisherId,
                "riderId", riderId,
                "orderState", orderState,
                "policy", new ErrandFulfillmentPolicy(1,
                        new ErrandEvidencePolicy(ErrandEvidenceRequirement.OPTIONAL, 0, 3),
                        new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
                        30, 48, 5, 180, 7, false),
                "paymentState", PaymentState.PAID,
                "settlementState", SettlementState.NOT_SETTLED,
                "aggregateType", ErrandOrder.AGGREGATE_TYPE,
                "aggregateId", ORDER,
                "axes", axes,
                "fee", FEE,
                "riderEarning", null,
                "pickUpPoint", "一号宿舍楼",
                "deliverToPoint", "图书馆",
                // V4 视图映射读的履约事实束：阻断原因/风险/争议缺省即"无"
                "blockReason", com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason.NONE,
                "riskLevel", com.feige.v2.commerce.domain.errand.ErrandRiskLevel.LOW,
                "dispute", com.feige.v2.commerce.domain.errand.ErrandOrder.Dispute.none(),
                "autoCompleteDeadlineAt", T0.plusSeconds(172_800),
                "serviceWindowStart", T0,
                "serviceWindowEnd", T0.plusSeconds(7_200),
                "version", 2L,
                "createdAt", T0,
                "acceptedAt", acceptedAt,
                "deliveredAt", null,
                "completedAt", null,
                "cancelledAt", null);
        values.putAll(extraFacts);
        return facts(ErrandOrder.class, values);
    }

    /**
     * 在架商品（下单用例的商品侧读出口替身）。用真 record 而不是 mock：{@link SecondhandListing}
     * 的构造期不变式（标题 2~80 字、币种必须 CNY、媒体最多 9 张）正是"下单读到的事实合不合法"的一部分。
     */
    static SecondhandListing onSaleListing(PublicId sellerId, Money price) {
        return SecondhandListing.publish(new SecondhandListing.NewListing(LISTING, TENANT_A, sellerId,
                "九成新的机械键盘", "箱说全，可当面验", SecondhandListing.ConditionLevel.LIKE_NEW, price, "数码",
                List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, false, T0, "宿舍区 5 栋快递驿站",
                null, null));
    }

    /**
     * 仲裁案替身：视图映射只读"是否已执行"与"裁决内容"两项（未执行 → OPEN，已执行驳回 → REJECTED，
     * 其余已执行 → RESOLVED），{@code state()} 本身不进响应。
     *
     * <p>案号与举证截止（V183）也在事实表里：举证截止只在"未执行（OPEN）"时下发，
     * 已结案一律缺席——桩替身不喂这两格的话，视图会如实返回 {@code null}，用例也就测不到东西。
     */
    static ArbitrationCase arbitration(boolean executed, ArbitrationCase.Ruling ruling) {
        return facts(ArbitrationCase.class, factsOf("caseId", CASE_ID, "state",
                executed ? ArbitrationCase.State.EXECUTED : ArbitrationCase.State.FILED,
                "executed", executed, "ruling", ruling,
                "evidenceDeadline", T0.plus(java.time.Duration.ofHours(48))));
    }
}
