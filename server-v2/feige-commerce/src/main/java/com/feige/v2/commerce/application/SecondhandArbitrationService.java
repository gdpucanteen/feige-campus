package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.application.TradeApplicationService.ExecuteArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.FileArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.RuleArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.SubmitArbitrationEvidence;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 二手交易仲裁写路径（R-14 第二刀：从 {@link TradeApplicationService} 抽出）。
 *
 * <p><b>边界</b>：只承载"已经在工作单元里"的仲裁方法体与其私有辅助；事务边界仍留在门面
 * {@link TradeApplicationService} 的 public 方法上。本类不是 Spring Bean、不持有 {@code UnitOfWork}，
 * 由门面在构造器内装配，避免代理语义变化。
 *
 * <p>与订单写路径共享的 {@code load/commit/notify/notifyBoth/submit/supervisionFor/reason/
 * requireApproval} 复用 {@link SecondhandOrderService} 的包内方法，方法体逐行未变。
 */
final class SecondhandArbitrationService {

    static final String ACTION_ARBITRATION_FILE = "secondhand.arbitration-file";
    static final String ACTION_ARBITRATION_EVIDENCE = "secondhand.arbitration-evidence";
    static final String ACTION_ARBITRATION_RULE = "secondhand.arbitration-rule";
    static final String ACTION_ARBITRATION_EXECUTE = "secondhand.arbitration-execute";

    private final SecondhandOrderService orderWrites;
    private final OrderNumberGenerator identifiers;
    private final TimeProvider time;
    private final CommercePolicy policy;
    /** 仲裁定责落信用分（P1-S8）：compose 里 credit 晚于 trades 构造，走 setter 后置接线。 */
    private SecondhandCreditApplicationService credits;

    /**
     * 节点时限（V183）：立案时按租户算举证截止（默认 48 小时）。未接线 = 沿用
     * {@code CommercePolicy} 的静态窗口，既有装配与单测行为不变。
     */
    private volatile SecondhandTradeNodeSettingsService nodeSettings;

    SecondhandArbitrationService(SecondhandOrderService orderWrites, OrderNumberGenerator identifiers,
                                 TimeProvider time, CommercePolicy policy) {
        this.orderWrites = Objects.requireNonNull(orderWrites, "orderWrites");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    /** compose 装配完成后由 {@link TradeApplicationService#setCreditService} 接线。 */
    void setCredits(SecondhandCreditApplicationService credits) {
        this.credits = credits;
    }

    /** 节点时限接线（V183）：立案时按租户取举证窗；{@code null} = 用 CommercePolicy 的静态窗口。 */
    void setTradeNodeSettings(SecondhandTradeNodeSettingsService service) {
        this.nodeSettings = service;
    }

    /** 举证窗（V183）：按租户读当前值；未接线回落 CommercePolicy 静态窗口（2 天）。 */
    private Duration evidenceWindow(long tenantId) {
        SecondhandTradeNodeSettingsService service = this.nodeSettings;
        return service == null ? policy.timeouts().evidenceWindow()
                : service.settings(tenantId).evidenceWindow();
    }

    /** 立案整链（仲裁案密文 upsert + CAS + 审计 + 通知）一个工作单元。 */
    SecondhandOrder fileArbitrationInTx(FileArbitration command, ActiveTenant actor) {
        SecondhandOrder order = orderWrites.load(command.tenantId(), command.orderId());
        Instant now = time.now();
        // 确认收货之后的立案（V179，对齐行业）：到账期内是售后投诉，到账期外是调解申请——两种都收。
        // 真正决定"能不能退钱"的不是立案，而是裁决与执行两处的到账期闸
        // （requireRefundWithinArrivalWindow）：期外的案件只能出调解结论（驳回/继续履行），不会生成退款命令。
        // 口径见 2026-11-11 PM 复核 §10.24："期后卖家可拒绝，平台调解，调解不成由双方自行报警/起诉"。
        Supervision supervision = orderWrites.supervisionFor(actor, "发起仲裁", null);
        // 举证截止（V183）：立案这一刻按租户配置算死并随案件落库；后台后来改小时数不回改已开案件。
        OrderTimeoutPolicy timeouts = policy.timeouts().withEvidenceWindow(evidenceWindow(order.tenantId()));
        SecondhandOrder filed = order.openArbitration(new SecondhandOrder.ArbitrationFiling(
                        identifiers.nextPublicId(), actor.actorId(), command.respondentId(), command.claim(), now),
                supervision, timeouts, order.orderState(), order.version());
        orderWrites.commit(order, filed, ACTION_ARBITRATION_FILE, supervision, command.traceId());
        orderWrites.notify(command.respondentId(), filed, "secondhand.arbitration.filed");
        return filed;
    }

    /** 举证整链（仲裁案密文 upsert + CAS + 审计）一个工作单元。 */
    SecondhandOrder submitArbitrationEvidenceInTx(SubmitArbitrationEvidence command, ActiveTenant actor) {
        SecondhandOrder order = orderWrites.load(command.tenantId(), command.orderId());
        ArbitrationCase target = requireCase(order, command.caseId());
        Instant now = time.now();
        ArbitrationCase.Evidence evidence = new ArbitrationCase.Evidence(identifiers.nextPublicId(), actor.actorId(),
                command.fileReference(), command.description(), now, target.evidenceClosed(now));
        Supervision supervision = orderWrites.supervisionFor(actor, "提交仲裁证据", null);
        SecondhandOrder updated = order.submitArbitrationEvidence(command.caseId(), evidence, supervision,
                order.orderState(), order.version());
        orderWrites.commit(order, updated, ACTION_ARBITRATION_EVIDENCE, supervision, command.traceId());
        return updated;
    }

    /** 裁决整链（仲裁案密文 upsert + CAS + 审计 + 双方通知）一个工作单元。 */
    SecondhandOrder ruleArbitrationInTx(RuleArbitration command, ActiveTenant actor) {
        SecondhandOrder order = orderWrites.load(command.tenantId(), command.orderId());
        Instant now = time.now();
        requireRefundWithinArrivalWindow(order, command.ruling() == ArbitrationCase.Ruling.REFUND_FULL
                || command.ruling() == ArbitrationCase.Ruling.REFUND_PARTIAL, now);
        requireRefundWithinPickupLine(order, command.refundAmount());
        Supervision arbitrator = new Supervision(actor.actorId(), actor.role(),
                orderWrites.reason(command.reason(), "仲裁裁决"), orderWrites.requireApproval(command.approvalRef()),
                time.now());
        SecondhandOrder ruled = order.ruleArbitration(command.caseId(), command.ruling(), command.refundAmount(),
                arbitrator, order.orderState(), order.version());
        orderWrites.commit(order, ruled, ACTION_ARBITRATION_RULE, arbitrator, command.traceId());
        recordArbitrationLoss(ruled, command.caseId(), time.now());
        orderWrites.notifyBoth(ruled, "secondhand.arbitration.ruled");
        return ruled;
    }

    /**
     * 仲裁定责落信用分（审查 P1-S8，2026-11-06）：此前 {@code onArbitrationLoss} 是死代码，
     * 信用分只涨不跌。口径：REFUND_FULL/REFUND_PARTIAL = 卖家担责（−10），
     * RELEASE_ESCROW/DISMISS_CLAIM = 买家担责（−10）。事件按 (tenant, dedupeKey) 唯一，
     * 同一订单的重复裁决只计一次；与裁决同一事务落库，事件链丢失也不会少计。
     */
    private void recordArbitrationLoss(SecondhandOrder ruled, PublicId caseId, Instant now) {
        if (credits == null) {
            // compose 未接线（理论不可达）时不阻断裁决主链路；缺口靠信用事件对账发现。
            return;
        }
        ruled.arbitration(caseId).ifPresent(caseData -> {
            if (caseData.ruling() == null || caseData.executed()) {
                return;
            }
            if (caseData.ruling() == ArbitrationCase.Ruling.MEDIATED) {
                // 调解结案是"双方谈成了"，不是"谁输了"：给出任何一方扣 −10 都会让和解变成惩罚。
                return;
            }
            PublicId loser = switch (caseData.ruling()) {
                case REFUND_FULL, REFUND_PARTIAL -> ruled.sellerId();
                case CONTINUE_PERFORMANCE, RELEASE_ESCROW, DISMISS_CLAIM -> ruled.buyerId();
                case MEDIATED -> throw new IllegalStateException("MEDIATED 已在上面提前返回");
            };
            credits.onArbitrationLoss(ruled.tenantId(), ruled.orderId(), loser, now);
        });
    }

    /** 执行裁决整链（CAS + 审计 + 双方通知 + 退款命令投递）一个工作单元。 */
    Optional<SettlementSubmission> executeArbitrationInTx(ExecuteArbitration command, ActiveTenant actor) {
        SecondhandOrder order = orderWrites.load(command.tenantId(), command.orderId());
        ArbitrationCase target = requireCase(order, command.caseId());
        Money ruledAmount = target.refundAmount() == null ? Money.ZERO_CNY : target.refundAmount();
        Instant now = time.now();
        requireRefundWithinArrivalWindow(order, ruledAmount.isPositive(), now);
        // 执行是第二次独立动作，取货线要在这里再判一次：裁决后、执行前骑手才取货的单，
        // 不能拿一张"含运费"的旧裁决把钱退空、再让骑手结算对着空担保户。
        requireRefundWithinPickupLine(order, ruledAmount);
        // 出款口径先定：放过款的单只能由卖家钱包回冲，聚合据此校验担保轴（V176）。
        boolean fundedBySellerWallet = ruledAmount.isPositive() && orderWrites.refundFundingAccount(order) != null;
        Supervision executor = new Supervision(actor.actorId(), actor.role(),
                orderWrites.reason(command.reason(), "执行仲裁裁决"), target.caseId().value(), now);
        SecondhandOrder executed = order.executeArbitration(command.caseId(),
                new SecondhandOrder.RefundTicket(target.caseId(), ruledAmount, "仲裁裁决"), executor,
                order.orderState(), order.version(), fundedBySellerWallet);
        orderWrites.commit(order, executed, ACTION_ARBITRATION_EXECUTE, executor, command.traceId());
        orderWrites.notifyBoth(executed, "secondhand.arbitration.executed");
        if (ruledAmount.isZero()) {
            return Optional.empty();
        }
        return Optional.of(orderWrites.submit(
                // 出款账户按"这单放没放过款"选（V176）：确认收货后货款已转给卖家，担保户清零，
                // 此时裁决退款只能回冲卖家钱包；没放过款的单仍从担保持有户退（旧口径）。
                orderWrites.refundCommand(executed, target.caseId(), ruledAmount, now, command.traceId()),
                command.traceId(), executed));
    }

    /**
     * 到账期闸（V179，对齐闲鱼／转转的行业口径，2026-11-11 PM 复核 §10.24）。
     *
     * <p>口径只有一句：<b>平台只在货款到账期（= 放款后的冻结期）内承担强制退款</b>。这段时间钱冻在卖家钱包里，
     * 退款一定付得出；冻结期一过卖家可自由提现，平台就不再从卖家口袋追款——那需要卖家事先签约授权划扣，
     * 我们没有，行业（转转调处规范第三十条）也是"余额不足由双方自行协商或另寻途径"。
     *
     * <p>所以窗口外的裁决只能是调解/驳回/继续履行这几档：给出结论、留证据、协助买家拿卖家信息走司法，
     * 不再生成退款命令。闸放在裁决与执行两处，是因为裁决和执行是两次独立的管理端动作，任何一次都不能漏。
     */
    private void requireRefundWithinArrivalWindow(SecondhandOrder order, boolean refundRuling, Instant now) {
        if (!refundRuling || orderWrites.refundFundingAccount(order) == null) {
            return;
        }
        if (orderWrites.afterSaleOpen(order, now)) {
            return;
        }
        throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of(
                "本单货款到账期已结束（卖家已可提现），平台不再强制退款：请按调解结案，"
                        + "向买家披露卖家信息并告知协商／司法救济途径");
    }

    /**
     * 取货线闸（owner 2026-11-14）：<b>未取货全退、已取货运费不退</b>。
     *
     * <p>运费在创建时就随商品款收进了这张票的担保户（合票，V170/V171）。骑手一旦取货，
     * 这一趟的成本就已经发生，运费必须留在担保持有里等骑手结算；此时退款只能退商品款与服务费，
     * 上限由 {@link SecondhandOrderService#refundCeiling(SecondhandOrder)} 给（未取货时就是原全额）。
     * 裁决与执行两处各判一次，理由同到账期闸：它们是两次独立的管理端动作。
     */
    private void requireRefundWithinPickupLine(SecondhandOrder order, Money refundAmount) {
        if (refundAmount == null || !refundAmount.isPositive()) {
            return;
        }
        if (!order.refundable().isPositive()) {
            // 已经退完的单没有钱可保护：重复执行该由聚合按状态机拒绝，这里不抢它的错误码。
            return;
        }
        Money ceiling = orderWrites.refundCeiling(order);
        if (!refundAmount.isGreaterThan(ceiling)) {
            return;
        }
        throw ErrorCode.VALIDATION_FAILED.of("骑手已取货，运费不参与退款：本单最多可退 " + ceiling
                + "（商品款与服务费），本次裁决金额 " + refundAmount
                + " 超出上限。请按可退金额重填；含运费的全额退款只适用于未取货的整票取消");
    }

    private ArbitrationCase requireCase(SecondhandOrder order, PublicId caseId) {
        return order.arbitration(caseId).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("仲裁案不存在: " + caseId));
    }
}
