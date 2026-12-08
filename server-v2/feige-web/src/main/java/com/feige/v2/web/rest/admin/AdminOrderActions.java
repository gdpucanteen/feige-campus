package com.feige.v2.web.rest.admin;

import java.util.Objects;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.ApproveRefund;
import com.feige.v2.commerce.application.ErrandApplicationService.CancelErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.CompletionResult;
import com.feige.v2.commerce.application.SettlementSubmission;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SettlementCommandPort.Outcome;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 管理端订单强操作的执行内核（2026-11-27 从 {@link V2AdminOrderController} 抽出）。
 *
 * <p>订单页（{@code POST /admin/orders}）与仲裁工作台（{@code POST /admin/secondhand/disputes/
 * {orderId}/ruling}）是同一件事的两个入口，必须走<b>同一条</b>闸门与分发——此前仲裁入口直接调应用服务，
 * 既不过二次因子也不校验审批单，管钱的退款裁决可以从那里绕过订单页的双闸。
 *
 * <p><b>分级口径（按"这次操作动不动钱"）</b>：
 * <ul>
 *   <li><b>动钱的</b>——强制退款、放款、强制完成（直接触发放款）、已付款订单的取消、
 *       退款类裁决及其执行、放款类裁决的执行：必须带审批单并过二次因子（审批单另有四眼原则）。</li>
 *   <li><b>不动钱的</b>——关闭未成交订单、未付款订单的取消、继续履行/驳回/调解的裁决与执行：
 *       只凭理由即可执行，审批引用记为 {@code self:<管理员ID>}，如实表达"未经审批单"。</li>
 * </ul>
 * 为什么要分级：七个动作此前一律要求审批单，而审批单申请人不得复核自己（四眼原则），
 * 单人运维的团队连"关掉一个未付款订单"都做不了。带审批单的请求行为一字不变；
 * 只有<b>不带审批单</b>的请求才按上面的口径判定放不放行。
 *
 * <p>被领域拒绝的那次尝试也落一行 {@code DENIED}（P3-32），与成功收据同表同形。
 */
final class AdminOrderActions {

    /** 未带审批单、经分级放行的动作写进迁移记录与审计的审批引用前缀。 */
    static final String SELF_APPROVED_PREFIX = "self:";

    private static final String MFA_HEADER = "X-MFA-Code";

    private final TradeApplicationService trades;
    private final ErrandApplicationService errands;
    private final AdminAuditService adminAudit;
    private final AuditTrailPort auditTrail;
    private final ApprovalApplicationService approvals;
    private final AdminMfaService adminMfa;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final ErrandFundsGuard funds;

    AdminOrderActions(TradeApplicationService trades, ErrandApplicationService errands,
                      AdminAuditService adminAudit, AuditTrailPort auditTrail,
                      ApprovalApplicationService approvals, AdminMfaService adminMfa, TimeProvider time,
                      UnitOfWork unitOfWork, ErrandFundsGuard funds) {
        this.funds = funds;
        this.trades = trades;
        this.errands = errands;
        this.adminAudit = adminAudit;
        this.auditTrail = Objects.requireNonNull(auditTrail, "auditTrail");
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.adminMfa = Objects.requireNonNull(adminMfa, "adminMfa");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    // ------------------------------------------------------------------ 入口

    ActionReceipt act(OrderActionRequest body, ActiveTenant operator, HttpServletRequest request) {
        String traceId = TraceIdFilter.of(request);
        String ip = V2AdminRequests.clientIp(request);
        if (body.bizType() == OrderActionRequest.BizType.ERRAND && body.action() != null) {
            return funds.execute(operator, request, body.approvalId(), body.reason(), requirementOf(body), body, ActionReceipt.class,
                    () -> errand(body, operator, traceId, ip));
        }
        try {
            if (body.action() == null) {
                throw ErrorCode.VALIDATION_FAILED.of("action 不能为空");
            }
            if (body.bizType() == null) {
                throw ErrorCode.VALIDATION_FAILED.of("bizType 不能为空（SECONDHAND / ERRAND）");
            }
            // 带了审批单：一律走双闸，行为与分级之前完全一致。
            // 没带：只有"不动钱"的动作才凭理由放行；动钱的在下面被 requireApproval 以 409 拒绝。
            funds.requireTradeOrders(operator);
            boolean gated = body.approvalId() != null || secondhandMovesFunds(body, operator);
            if (!gated) {
                // 免审批不等于免事务：领域写与成功收据那一行审计必须在同一工作单元里——
                // 审计写失败（理由不达标、库抖动）时领域写要一起回滚。带审批单的路径由
                // approvals.execute 提供这层事务，免审批路径绕开了它，所以必须自己包一层，
                // 否则会出现"订单状态已改、接口却报错、且没有留下审计行"的半截动作。
                return unitOfWork.inTransaction(() -> secondhand(body, operator, traceId, ip));
            }
            // P1-05：订单资金强操作先过 MFA，再走审批单消费（审批 + 二次因子双闸，顺序固定）。
            adminMfa.requireSecondFactor(operator, V2Requests.context(request),
                    HighRiskAction.ORDER_FUNDS_ACTION, request.getHeader(MFA_HEADER));
            // 审批单消费与业务动作同一工作单元：动作失败回滚时审批单不会被烧掉，
            // 并发执行只有一笔 CAS 成功（另一笔连同领域写一起回滚）。
            return approvals.execute(operator, requireApproval(body), requirementOf(body),
                    () -> secondhand(body, operator, traceId, ip));
        } catch (V2Exception rejected) {
            // 审计自身不得掩盖原始拒绝：写失败时保留 rejected 作为主异常（suppressed 挂在它上面）。
            try {
                auditTrail.deny(operator, auditActionOf(body), targetTypeOf(body), body.orderId().value(),
                        body.reason(), time.now(), traceId);
            } catch (RuntimeException auditFailure) {
                rejected.addSuppressed(auditFailure);
            }
            throw rejected;
        }
    }

    /**
     * 本次请求是否会让钱移动。判定只读聚合现状，不做任何写入；读不到订单（mock / 跨校 404 之前）
     * 一律按"动钱"保守处理——放错一个不动钱的动作只是多要一次审批，放错一个动钱的才是事故。
     *
     * <p>短路的调用约定：带审批单的请求不会走到这里（见 {@link #act}），所以既有带审批单的用例
     * 不受本方法影响。
     */
    private boolean secondhandMovesFunds(OrderActionRequest body, ActiveTenant operator) {
        return switch (body.action()) {
            case FORCE_REFUND, FORCE_RELEASE_ESCROW, FORCE_COMPLETE -> true;
            // 关单在聚合层就与资金互斥（已有实付必须走退款），是唯一一个按定义不动钱的动作。
            case CLOSE -> false;
            // 取消是否动钱取决于订单有没有捕获资金：未付款取消只是释放库存，已付款取消会派生退款。
            case FORCE_CANCEL -> secondhandCancelsIntoRefund(operator, body.orderId());
            case RULE_ARBITRATION -> requireRuling(body).requiresRefund();
            case EXECUTE_ARBITRATION -> ruledRuling(operator, body)
                    .map(ruling -> ruling.requiresRefund() || ruling == ArbitrationCase.Ruling.RELEASE_ESCROW)
                    .orElse(true);
        };
    }

    private boolean secondhandCancelsIntoRefund(ActiveTenant operator, PublicId orderId) {
        SecondhandOrder order = trades.findForActor(operator, orderId);
        return order == null || order.cancelsIntoRefund();
    }

    /** 待执行案件的裁决结论；点名的案号不存在时交回分发层按它既有的错误码拒绝。 */
    private java.util.Optional<ArbitrationCase.Ruling> ruledRuling(ActiveTenant operator,
                                                                    OrderActionRequest body) {
        if (body.caseId() == null) {
            return java.util.Optional.empty();
        }
        SecondhandOrder order = trades.findForActor(operator, body.orderId());
        if (order == null) {
            return java.util.Optional.empty();
        }
        return order.arbitration(body.caseId()).map(ArbitrationCase::ruling);
    }

    /**
     * 本次强操作对审批单的三格要求：动作码（审计目录同源）、目标与真实金额。
     * 非退款类裁决（继续履行/放款/驳回）不产生资金，审批单也不得带金额——否则一次裁决就会
     * 顺带批出一笔合同里不存在的钱。
     */
    private static ApprovalApplicationService.ApprovalRequirement requirementOf(OrderActionRequest body) {
        Long amountMinor = switch (body.action()) {
            case FORCE_REFUND -> body.amountMinor();
            case RULE_ARBITRATION -> body.ruling() != null && body.ruling().requiresRefund()
                    ? body.amountMinor() : null;
            default -> null;
        };
        String currency = amountMinor == null ? null
                : (body.currency() == null || body.currency().isBlank() ? "CNY" : body.currency());
        return new ApprovalApplicationService.ApprovalRequirement(auditActionOf(body), targetTypeOf(body),
                body.orderId(), amountMinor, currency);
    }

    public record OrderActionRequest(@NotNull PublicId orderId, BizType bizType, OrderAction action,
                                     @NotBlank @Size(min = 2, max = 500) String reason, PublicId approvalId,
                                     Long amountMinor, String currency, PublicId caseId,
                                     ArbitrationCase.Ruling ruling,
                                     @jakarta.validation.constraints.Min(0) Long expectedVersion,
                                     @jakarta.validation.constraints.Pattern(regexp = "^[a-f0-9]{64}$") String impactRevision) {

        /** 二手仲裁内部入口没有跑腿预览参数，沿用原有审批分级。 */
        OrderActionRequest(PublicId orderId, BizType bizType, OrderAction action, String reason, PublicId approvalId,
                           Long amountMinor, String currency, PublicId caseId, ArbitrationCase.Ruling ruling) {
            this(orderId, bizType, action, reason, approvalId, amountMinor, currency, caseId, ruling, null, null);
        }

        public enum BizType {
            SECONDHAND, ERRAND
        }

        public enum OrderAction {
            FORCE_REFUND, FORCE_RELEASE_ESCROW, FORCE_COMPLETE, FORCE_CANCEL, CLOSE,
            RULE_ARBITRATION, EXECUTE_ARBITRATION
        }
    }

    private ActionReceipt secondhand(OrderActionRequest body, ActiveTenant operator, String traceId, String ip) {
        long tenantId = operator.tenantId();
        return switch (body.action()) {
            case FORCE_REFUND -> settlementReceipt(body, operator, traceId, ip, "secondhand_order",
                    trades.approveRefund(new TradeApplicationService.ApproveRefund(tenantId, body.orderId(),
                            requireApproval(body), requireAmount(body), approvalRefOf(body, operator), body.reason(),
                            traceId), operator));
            case FORCE_RELEASE_ESCROW -> settlementReceipt(body, operator, traceId, ip, "secondhand_order",
                    trades.releaseEscrow(new TradeApplicationService.ReleaseEscrow(tenantId, body.orderId(),
                            approvalRefOf(body, operator), traceId), operator));
            case FORCE_COMPLETE -> tradeReceipt(body, operator, traceId, ip,
                    trades.confirmReceipt(new TradeApplicationService.ConfirmReceipt(tenantId, body.orderId(),
                            approvalRefOf(body, operator), body.reason(), traceId), operator));
            case FORCE_CANCEL -> tradeReceipt(body, operator, traceId, ip,
                    trades.cancel(new TradeApplicationService.CancelOrder(tenantId, body.orderId(),
                            approvalRefOf(body, operator), body.reason(), traceId), operator));
            case CLOSE -> tradeReceipt(body, operator, traceId, ip,
                    trades.close(new TradeApplicationService.CloseOrder(tenantId, body.orderId(),
                            approvalRefOf(body, operator), body.reason(), traceId), operator));
            // 仲裁裁决：裁决金额由管理员独立给出（绝不由申请人诉求决定）；非退款类裁决
            // （继续履行/放款/驳回）不得携带 amountMinor，带了就是"顺手多退一笔"。
            case RULE_ARBITRATION -> tradeReceipt(body, operator, traceId, ip,
                    trades.ruleArbitration(new TradeApplicationService.RuleArbitration(tenantId, body.orderId(),
                            requireCaseId(body), requireRuling(body), requireRulingAmount(body),
                            approvalRefOf(body, operator), body.reason(), traceId), operator));
            case EXECUTE_ARBITRATION -> arbitrationExecuteReceipt(body, operator, traceId, ip,
                    trades.executeArbitration(new TradeApplicationService.ExecuteArbitration(tenantId, body.orderId(),
                            requireCaseId(body), body.reason(), traceId), operator));
        };
    }

    private ActionReceipt errand(OrderActionRequest body, ActiveTenant operator, String traceId, String ip) {
        long tenantId = operator.tenantId();
        return switch (body.action()) {
            case FORCE_REFUND -> settlementReceipt(body, operator, traceId, ip, "errand_order",
                    errands.approveRefund(new ApproveRefund(tenantId, body.orderId(), requireApproval(body),
                            requireAmount(body), approvalRefOf(body, operator), body.reason(), traceId), operator));
            case FORCE_COMPLETE -> {
                CompletionResult result = errands.adminComplete(new ErrandApplicationService.AdminComplete(
                        tenantId, body.orderId(), true, approvalRefOf(body, operator), approvalRefOf(body, operator),
                        traceId), operator);
                yield settlementReceipt(body, operator, traceId, ip, "errand_order", result.submission());
            }
            case FORCE_CANCEL, CLOSE -> errandReceipt(body, operator, traceId, ip,
                    errands.cancel(new CancelErrand(tenantId, body.orderId(), ErrandCloseKind.ADMIN_CANCEL,
                            approvalRefOf(body, operator), body.reason(), traceId), operator));
            // 跑腿担保放款：对已完成订单按聚合固化的收益金额重投骑手收益结算命令（幂等键同完成链），
            // 重复调用回 NO_OP；未完成订单服务层按状态迁移拒绝并点名 FORCE_COMPLETE。
            case FORCE_RELEASE_ESCROW -> settlementReceipt(body, operator, traceId, ip, "errand_order",
                    errands.releaseEarning(new ErrandApplicationService.ReleaseEarning(tenantId, body.orderId(),
                            approvalRefOf(body, operator), body.reason(), traceId), operator));
            // 跑腿域没有仲裁用例（ErrandApplicationService 无任何 arbitration 方法）：明拒而不是静默走空。
            case RULE_ARBITRATION, EXECUTE_ARBITRATION -> throw ErrorCode.VALIDATION_FAILED.of(
                    "仲裁裁决/执行只适用于二手订单（bizType=SECONDHAND），跑腿域当前没有仲裁用例");
        };
    }

    /** 强操作 → 审计动作目录；target_type 用真实表名，审计查询按它筛"二手还是跑腿"。 */
    private static AdminAuditService.SensitiveAction auditAction(OrderActionRequest body) {
        return switch (body.action()) {
            case FORCE_REFUND -> AdminAuditService.SensitiveAction.FORCE_REFUND;
            case FORCE_RELEASE_ESCROW -> AdminAuditService.SensitiveAction.ESCROW_RELEASE;
            case FORCE_COMPLETE -> AdminAuditService.SensitiveAction.ORDER_FORCE_COMPLETE;
            case FORCE_CANCEL -> AdminAuditService.SensitiveAction.ORDER_FORCE_CANCEL;
            case CLOSE -> AdminAuditService.SensitiveAction.ORDER_CLOSE;
            case RULE_ARBITRATION -> AdminAuditService.SensitiveAction.ARBITRATION_RULE;
            case EXECUTE_ARBITRATION -> AdminAuditService.SensitiveAction.ARBITRATION_EXECUTE;
        };
    }

    /**
     * 拒绝留痕用的动作码（P3-32）：{@code action} 缺席时不得再抛一次异常——那会把原始拒绝盖掉。
     * 退化成 {@code ORDER_ACTION_UNKNOWN} 而不是不留痕："动作码不准"与"完全没有这一行"相比，
     * 后者在排查时是更坏的处境。
     */
    static String auditActionOf(OrderActionRequest body) {
        if (body == null || body.action() == null) {
            return "ORDER_ACTION_UNKNOWN";
        }
        return auditAction(body).actionCode();
    }

    /** 拒绝留痕的 {@code target_type}：与成功路径同一口径（真实表名），按 {@code bizType} 分流。 */
    static String targetTypeOf(OrderActionRequest body) {
        return body != null && body.bizType() == OrderActionRequest.BizType.ERRAND
                ? "errand_order" : "secondhand_order";
    }

    // ------------------------------------------------------------------ 回执

    public record ActionReceipt(String receiptId, String action, String state, String auditLogId, String tenantId,
                                String message, java.time.Instant occurredAt) {
    }

    /**
     * 结算命令回执：ACCEPTED=已投递、DUPLICATE=同键重放（NO_OP）、REJECTED=资金侧拒绝。
     * 三种结局都要落审计——重放同样是管理员的一次真实操作，只是不产生第二份资金事实。
     */
    private ActionReceipt settlementReceipt(OrderActionRequest body, ActiveTenant operator, String traceId,
                                            String ip, String targetType, SettlementSubmission submission) {
        String state = switch (submission.outcome()) {
            case ACCEPTED -> "APPLIED";
            case DUPLICATE -> "NO_OP";
            case REJECTED -> "REJECTED";
        };
        return receipt(body, operator, traceId, ip, targetType, state, "结算命令 " + submission.outcome(),
                "settlement=" + submission.outcome());
    }

    /**
     * 执行裁决的回执：退款类裁决会投递退款命令（走结算回执 ACCEPTED/DUPLICATE/REJECTED）；
     * 继续履行/放款/驳回类不产生退款命令（{@code Optional.empty}），此时按"已执行、无退款"回执。
     * 两种结局都落审计——"什么都没退"同样是管理员的一次真实处置。
     */
    private ActionReceipt arbitrationExecuteReceipt(OrderActionRequest body, ActiveTenant operator, String traceId,
                                                    String ip, java.util.Optional<SettlementSubmission> submission) {
        if (submission.isEmpty()) {
            return receipt(body, operator, traceId, ip, "secondhand_order", "APPLIED",
                    "裁决已执行（不产生退款命令）", "arbitration=executed-no-refund");
        }
        return settlementReceipt(body, operator, traceId, ip, "secondhand_order", submission.get());
    }

    private ActionReceipt tradeReceipt(OrderActionRequest body, ActiveTenant operator, String traceId, String ip,
                                       SecondhandOrder order) {
        return receipt(body, operator, traceId, ip, "secondhand_order", "APPLIED", order.orderState().name(),
                "orderState=" + order.orderState().name());
    }

    private ActionReceipt errandReceipt(OrderActionRequest body, ActiveTenant operator, String traceId, String ip,
                                        ErrandOrder order) {
        return receipt(body, operator, traceId, ip, "errand_order", "APPLIED",
                order.status().orderState().name(), "orderState=" + order.status().orderState().name());
    }

    /** 动作成功后写审计行，回执带它的 id 与时刻。 */
    private ActionReceipt receipt(OrderActionRequest body, ActiveTenant operator, String traceId, String ip,
                                  String targetType, String state, String message, String outcomeSummary) {
        var entry = adminAudit.record(operator, auditAction(body), targetType, body.orderId(), body.reason(),
                approvalRefOf(body, operator), null, outcomeSummary, ip, traceId);
        return new ActionReceipt(body.orderId().value(), body.action().name(),
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", state, body.orderId()),
                entry.id().value(),
                V2Wire.tenant(operator.tenantId()), message, entry.occurredAt());
    }

    // ------------------------------------------------------------------ 校验辅助

    private static Money requireAmount(OrderActionRequest body) {
        if (body.amountMinor() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("强制退款必须携带 amountMinor（不得超过订单可退余额）");
        }
        return Money.ofMinor(body.amountMinor(), body.currency() == null ? "CNY" : body.currency());
    }

    /** 仲裁相关动作必须点名案号：不点名就只能对"某一单"操作，而一单可能有多起争议。 */
    private static PublicId requireCaseId(OrderActionRequest body) {
        if (body.caseId() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("仲裁裁决/执行必须携带 caseId（取自订单详情 arbitrationCaseId）");
        }
        return body.caseId();
    }

    private static ArbitrationCase.Ruling requireRuling(OrderActionRequest body) {
        if (body.ruling() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("RULE_ARBITRATION 必须携带 ruling（裁决结论）");
        }
        return body.ruling();
    }

    /**
     * 裁决退款额：退款类裁决（REFUND_FULL/REFUND_PARTIAL）必须给金额；其余（继续履行/放款/驳回）
     * 不得携带——否则一次裁决就会顺带退一笔合同里不存在的钱。
     */
    private static Money requireRulingAmount(OrderActionRequest body) {
        if (body.ruling().requiresRefund()) {
            return requireAmount(body);
        }
        if (body.amountMinor() != null) {
            throw ErrorCode.VALIDATION_FAILED.of(body.ruling() + " 不产生退款，不得携带 amountMinor");
        }
        // 非退款结论统一交 ZERO：订单动作路径与裁决端点共用这条口径，应用层再按 requiresRefund 决定是否入账。
        return Money.ZERO_CNY;
    }

    private static PublicId requireApproval(OrderActionRequest body) {
        if (body.approvalId() == null) {
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of(
                    body.action() + " 必须携带审批单 approvalId，二次确认缺位不得执行");
        }
        return body.approvalId();
    }

    /**
     * 写进迁移记录与审计的审批引用。带审批单就是它的单号；没带（经分级放行的不动钱动作）
     * 记 {@code self:<管理员ID>}——领域层要求管理员的强制迁移必须带非空引用，
     * 这里如实表达"管理员本人直接执行、未经审批单"，不伪造一个看起来像审批单的号。
     */
    private static String approvalRefOf(OrderActionRequest body, ActiveTenant operator) {
        return body.approvalId() != null
                ? body.approvalId().value() : SELF_APPROVED_PREFIX + operator.actorId().value();
    }
}
