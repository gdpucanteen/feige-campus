package com.feige.v2.web.rest.money;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.domain.payment.RefundState;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 支付订单与退款交付面（契约 {@code listPayments} / {@code createPayment} / {@code getPayment} /
 * {@code createRefund} / {@code getRefund}）。
 *
 * <p>租户归属一律由用例承担：详情走 {@link PaymentApplicationService#findForTenant} 与
 * {@link RefundApplicationService#findForTenant}，列表走 {@code listForUser(租户, 当前用户)}。
 * 跨租户的 ID 与不存在的 ID 同答 404——403 等于替别人确认"这个订单号在另一所学校存在"，
 * 支付订单号就会变成一条跨校枚举信道。退款写路径先做一次 {@code findForTenant} 读，
 * 再进 {@code initiateRefund}（它自己抛的是 403 {@code TENANT_MISMATCH}），
 * 为的是让越权尝试停在"不存在"这一档。
 *
 * <p><b>领域没有的契约字段一律省略</b>（{@code default-property-inclusion: non_null}）：
 * <ul>
 *   <li>{@code PaymentOrder.bizType} / {@code bizId}：{@code payment_order} 表<b>有</b>
 *       {@code business_type} / {@code business_id} 两列，但 V15 起改为可空并注明
 *       "V2 资金上下文不承载业务关联"；{@link PaymentOrder} 聚合本身不携带这两项事实，
 *       所以读取用例给不出来、响应也就无从回显。缺口在聚合与适配器映射，不在迁移；</li>
 *   <li>{@code PaymentOrder.paidAmountMinor}：聚合与表都不单独记录"实付金额"，回调侧的金额一致性由
 *       {@code PAYMENT_CALLBACK_AMOUNT_MISMATCH} 强制等于订单金额，但"按状态推一个实付额"是
 *       交付层做状态判定，因此省略；</li>
 *   <li>{@code PaymentOrder.channelTradeNo}：契约标注"仅在有权视图下返回"，而 V2 没有
 *       "支付订单视图权限"的用例出口。省略，不在控制器里自行决定谁算有权视图；</li>
 *   <li>{@code RefundOrder.reason} / {@code settledAt}：{@code refund_order} 表的 {@code reason}
 *       列是 {@code NOT NULL}，而退款聚合不携带原因文本——适配器在受理阶段"以状态占位"写库
 *       （见 {@code JooqRefundOrderRepository} 的注释）。把那一列回显成契约的 {@code reason}，
 *       等于把占位串当成用户提交的原因下发，因此省略；{@code succeeded_at} 列同样由适配器按状态派生
 *       （{@code succeededAtOf}），聚合里没有它。
 *       反向的缺口也在此登记：聚合的 {@code failureReason} 在契约里没有落点。</li>
 * </ul>
 *
 * <p><b>两处枚举词汇差</b>（映射集中在本类底部，宁可显式折叠也不新造线上取值）：
 * <ul>
 *   <li>{@code channel}：域内 {@code WECHAT_FALLBACK}（主渠道故障时的备用渠道）在契约里没有枚举位，
 *       并入 {@code WECHAT}——前端因此看不出这笔走的是主渠道还是备用渠道，需契约补值；</li>
 *   <li>{@code status}：契约的 {@code PaymentStatus} 是展示派生值（{@code listForUser} 的 javadoc 说明了
 *       为什么不能按它做筛选）。这里按 {@code PaymentState} 单向映射：{@code CREATED}/{@code AUTHORIZED}
 *       同落 {@code PAYING}，故契约的 {@code CREATED} 永不出现在响应里。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2")
public class V2PaymentController {

    private final PaymentApplicationService payments;
    private final RefundApplicationService refunds;

    public V2PaymentController(PaymentApplicationService payments, RefundApplicationService refunds) {
        this.payments = Objects.requireNonNull(payments, "payments");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
    }

    // ------------------------------------------------------------------ 支付订单

    /**
     * 我发起的支付订单（契约 {@code GET /api/v2/payments}）。
     *
     * <p>{@code status} 过滤无法兑现：契约的 {@code PaymentStatus} 由
     * {@code (PaymentState, refundedAmount)} 派生（{@code PAYING} 覆盖两个状态，
     * {@code REFUNDED}/{@code PARTIAL_REFUNDED} 根本不在状态轴上），按它做 SQL 谓词会静默返回错集。
     * 静默忽略等于把用户明确要求排除的订单混着返回，所以显式 503（口径见 {@code listForUser} 的 javadoc）。
     */
    @GetMapping("/payments")
    public PaymentPage listPayments(@RequestParam(required = false) String cursor,
                                    @RequestParam(defaultValue = "20") int limit,
                                    @RequestParam(required = false) String status,
                                    HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireNoStatusFilter(status, "PaymentStatus 是 (支付状态, 已退金额) 的展示派生值");
        CursorPage<PaymentOrder> page = payments.listForUser(actor.tenantId(), actor.actorId(),
                blankToNull(cursor), limit);
        return new PaymentPage(page.items().stream().map(V2PaymentController::viewOf).toList(), page.nextCursor(),
                page.hasMore());
    }

    /**
     * 支付订单详情（契约 {@code GET /api/v2/payments/{id}}）。
     *
     * <p>只能按 {@code findForTenant} 读：他校的订单号与不存在的订单号同样 404。
     * 契约只允许订单归属人读取这一点也不由本类判定——用例按租户收窄，交付层不复制判定。
     */
    @GetMapping("/payments/{id}")
    public PaymentView getPayment(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return viewOf(payments.findForTenant(actor.tenantId(), requireId(id)));
    }

    /**
     * 创建支付订单（契约 {@code POST /api/v2/payments}，201 + {@code PaymentOrder}）。
     *
     * <p><b>本路由仍然只能诚实失败（503）</b>，缺两件领域事实，都在用例侧：
     * <ol>
     *   <li><b>入账账户</b>：{@code CreatePaymentCommand.payeeAccountId} 决定这笔钱最终落在钱包、担保户
     *       还是平台收入科目，这是"按业务类型选收款账户"的业务规则，属 money/commerce 的用例职责；
     *       交付层按 {@code bizType} 自己挑科目等于把资金路由写进适配器。
     *       需要补的用例：{@code PaymentApplicationService} 增加"按业务主体解析入账账户"的入口。</li>
     *   <li><b>{@code bizType} / {@code bizId}</b>：支付聚合不持有业务主体，收下即丢失（响应里也没有
     *       这两项事实可回显）。{@code payment_order} 从 V15 起就有 {@code business_type}/{@code business_id}
     *       两列（当时为"V2 不承载业务关联"改成可空），缺的是聚合字段与适配器映射，不必再来一次迁移。</li>
     * </ol>
     *
     * <p>商户号曾经也是这里的阻塞项，现在由 {@code PaymentApplicationService#merchantIdOf} 解析
     * （见 {@code MerchantRouting}），因此不再是缺口；{@code WALLET_TOP_UP} 也不该走本路由——
     * 它有明确的入账账户（申请人自己的钱包），已由 {@code POST /api/v2/wallet/top-up} 承接。
     *
     * <p>缺 {@code Idempotency-Key} 的 400 排在前面：契约把 400 列在本操作上，
     * 而 {@code CreatePaymentCommand} 对幂等键做非空校验（重放与二次执行只能靠它区分）。
     */
    @PostMapping("/payments")
    @ResponseStatus(HttpStatus.CREATED)
    public void createPayment(@RequestBody @Valid PaymentCreateRequest body, HttpServletRequest request) {
        V2Requests.tenant(request);
        V2WalletController.requireIdempotencyKey(request, "支付订单");
        requireNoDestinationHint(body.clientBackUrl());
        if (body.bizType() == PaymentBizType.WALLET_TOP_UP) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("充值类支付请走 POST /api/v2/wallet/top-up："
                    + "统一入口不持有业务主体，无法区分充值的入账账户");
        }
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("创建支付订单未装配：money 没有按 bizType 解析入账账户的用例出口，"
                + "而 payeeAccountId 决定这笔钱落在钱包、担保户还是平台收入科目；"
                + "bizType/bizId 也尚未进入支付聚合，收下即丢失");
    }

    // ------------------------------------------------------------------ 退款

    /**
     * 发起退款（契约 {@code POST /api/v2/payments/{id}/refund}，202 + {@code RefundOrder}）。
     *
     * <p>受理后的出款由 durable worker 与渠道回调推进，本路由只登记"已受理"，
     * 因此响应里的 {@code status} 通常是 {@code REQUESTED}；幂等重放返回首次受理结果。
     *
     * <p><b>入账资金来源用 {@code fundingAccountId = null}</b>：{@code InitiateRefundCommand} 的 javadoc
     * 与实现写明"为空时按支付订单的入账账户（担保户或钱包）退款"，即由领域取
     * {@code order.payeeAccountId()}。交付层不去读订单账户再传回去——那是把领域的退款资金路由
     * 搬进适配器，且会让"订单入账账户"出现两个真相来源。
     *
     * <p>响应是回读 {@link RefundApplicationService#findForTenant} 得到的完整退款单：
     * {@code RefundResult} 不带 {@code createdAt}，而它是契约必填字段。
     */
    @PostMapping("/payments/{id}/refund")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RefundView createRefund(@PathVariable String id, @RequestBody @Valid RefundCreateRequest body,
                                   HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        V2WalletController.requireIdempotencyKey(request, "退款");
        requireNoOperatorNote(body.operatorNote());
        PublicId paymentOrderId = requireId(id);
        // 越权尝试停在 404：initiateRefund 自己抛的是 403 TENANT_MISMATCH（会确认订单存在于他校）。
        payments.findForTenant(actor.tenantId(), paymentOrderId);
        RefundApplicationService.RefundResult accepted = refunds.initiateRefund(
                new RefundApplicationService.InitiateRefundCommand(actor.tenantId(), paymentOrderId, actor.actorId(),
                        null, Money.ofMinor(body.refundAmountMinor(), body.currency()), body.reason(),
                        V2Requests.idempotencyKey(request), TraceIdFilter.of(request)));
        return refundViewOf(refunds.findForTenant(actor.tenantId(), accepted.refundId()));
    }

    /**
     * 退款单详情（契约 {@code GET /api/v2/refunds/{id}}）。
     *
     * <p>{@code refundsOfOrder} 不做租户收敛（它按订单查，供内部编排使用），因此对外读取只走
     * {@link RefundApplicationService#findForTenant}。
     */
    @GetMapping("/refunds/{id}")
    public RefundView getRefund(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return refundViewOf(refunds.findForTenant(actor.tenantId(), requireId(id)));
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /** 契约 {@code PaymentCreateRequest}。 */
    public record PaymentCreateRequest(@NotNull PaymentBizType bizType, @NotNull PublicId bizId,
                                       @NotNull Long amountMinor,
                                       @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
                                       @NotNull PaymentChannelKind channel,
                                       @Size(max = 512) String clientBackUrl) {
    }

    /** 契约 {@code PaymentCreateRequest.bizType} 与 {@code PaymentOrder.bizType} 的取值集合。 */
    public enum PaymentBizType {
        WALLET_TOP_UP, VIP, AI_TOKEN, SCORE_REDEEM, TIP, ERRAND, SECONDHAND, ACTIVITY
    }

    /** 契约 {@code PaymentChannel}。 */
    public enum PaymentChannelKind {
        WECHAT, TIANQUE, WALLET, OFFLINE
    }

    /** 契约 {@code RefundCreateRequest}。 */
    public record RefundCreateRequest(@NotNull Long refundAmountMinor,
                                      @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
                                      @NotNull @Size(min = 2, max = 500) String reason,
                                      @Size(max = 500) String operatorNote) {
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code PaymentListResponse}。 */
    public record PaymentPage(List<PaymentView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code PaymentOrder}；领域没有的字段见类注释。
     * {@code gatewayParams}（可选）是渠道收银台调起参数：worker 向渠道下单成功（AUTHORIZED）后
     * 才存在，客户端轮询详情拿到它才能调起收银台（HANDOFF §15.5.2 的收口）。
     */
    public record PaymentView(String id, String bizType, String bizId, Long amountMinor, Long refundedAmountMinor,
                              String currency, String channel, String status, Map<String, String> gatewayParams,
                              String tenantId, Instant paidAt, Instant expiresAt, Instant createdAt,
                              Instant updatedAt) {
    }

    /** 契约 {@code RefundOrder}；领域没有的字段见类注释。 */
    public record RefundView(String id, String paymentId, Long refundAmountMinor, String currency, String status,
                             String channelRefundNo, Instant createdAt, Instant updatedAt) {
    }

    // ------------------------------------------------------------------ 映射

    static PaymentView viewOf(PaymentOrder order) {
        // 收银台参数只在 AUTHORIZED 之后存在；空 Map 归一为 null（non_null 序列化省略字段）。
        Map<String, String> gatewayParams = order.checkoutParams().isEmpty() ? null : order.checkoutParams();
        return new PaymentView(order.orderId().value(), order.bizType(), order.bizId() == null ? null
                : order.bizId().value(), order.amount().minor(), order.refundedAmount().minor(),
                order.amount().currency(), channelOf(order.channel()), statusOf(order.state()), gatewayParams,
                V2Wire.tenant(order.tenantId()), order.paidAt(), order.expiresAt(), order.createdAt(),
                order.updatedAt());
    }

    static RefundView refundViewOf(RefundOrder refund) {
        return new RefundView(refund.refundId().value(), refund.paymentOrderId().value(), refund.amount().minor(),
                refund.amount().currency(), refundStatusOf(refund.state()), refund.channelRefundId(),
                refund.createdAt(), refund.updatedAt());
    }

    /**
     * 领域 {@code PaymentState} → 契约 {@code PaymentStatus}。
     *
     * <p>{@code CREATED} 与 {@code AUTHORIZED} 都落 {@code PAYING}（契约口径见类注释），
     * 退款的两个终态直接对应契约的 {@code PARTIAL_REFUNDED} / {@code REFUNDED}。
     */
    static String statusOf(PaymentState state) {
        if (state == null) {
            return null;
        }
        return switch (state) {
            case CREATED, AUTHORIZED -> "PAYING";
            case PAID -> "SUCCEEDED";
            case FAILED -> "FAILED";
            case CLOSED -> "CLOSED";
            case REFUNDED_PARTIAL -> "PARTIAL_REFUNDED";
            case REFUNDED_FULL -> "REFUNDED";
        };
    }

    /** 领域 {@code RefundState} → 契约 {@code RefundStatus}；契约的 {@code FINAL} 在领域没有对应阶段。 */
    static String refundStatusOf(RefundState state) {
        if (state == null) {
            return null;
        }
        return switch (state) {
            case REQUESTED, PROCESSING, SUCCEEDED, FAILED -> state.name();
        };
    }

    /** 领域 {@code PaymentChannel} → 契约 {@code PaymentChannel}（备用渠道并入微信）。 */
    static String channelOf(PaymentChannel channel) {
        if (channel == null) {
            return null;
        }
        return switch (channel) {
            case WECHAT, WECHAT_FALLBACK -> PaymentChannelKind.WECHAT.name();
            // 天阙渠道单列：契约 PaymentChannelKind 早有 TIANQUE 取值，账单展示不能把天阙单标成微信
            case TIANQUE -> PaymentChannelKind.TIANQUE.name();
        };
    }

    // ------------------------------------------------------------------ 私有

    private static void requireNoStatusFilter(String status, String why) {
        if (status != null && !status.isBlank()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("按支付状态筛选未装配：" + why + "，按状态列做谓词会返回错集");
        }
    }

    /** 契约的 {@code operatorNote} 在退款单与审计事实里都没有承载字段，收下即丢失，故显式失败。 */
    private static void requireNoOperatorNote(String operatorNote) {
        if (operatorNote != null && !operatorNote.isBlank()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("operatorNote 未装配：退款单聚合不持有备注字段");
        }
    }

    private static void requireNoDestinationHint(String clientBackUrl) {
        if (clientBackUrl != null && !clientBackUrl.isBlank()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("clientBackUrl 未装配：支付订单不持有回跳地址字段");
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
