package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.application.TradeApplicationService.ExecuteArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.FileArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.RuleArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.SubmitArbitrationEvidence;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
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

    SecondhandArbitrationService(SecondhandOrderService orderWrites, OrderNumberGenerator identifiers,
                                 TimeProvider time, CommercePolicy policy) {
        this.orderWrites = Objects.requireNonNull(orderWrites, "orderWrites");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    /** 立案整链（仲裁案密文 upsert + CAS + 审计 + 通知）一个工作单元。 */
    SecondhandOrder fileArbitrationInTx(FileArbitration command, ActiveTenant actor) {
        SecondhandOrder order = orderWrites.load(command.tenantId(), command.orderId());
        Instant now = time.now();
        Supervision supervision = orderWrites.supervisionFor(actor, "发起仲裁", null);
        SecondhandOrder filed = order.openArbitration(new SecondhandOrder.ArbitrationFiling(
                        identifiers.nextPublicId(), actor.actorId(), command.respondentId(), command.claim(), now),
                supervision, policy.timeouts(), order.orderState(), order.version());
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
        Supervision arbitrator = new Supervision(actor.actorId(), actor.role(),
                orderWrites.reason(command.reason(), "仲裁裁决"), orderWrites.requireApproval(command.approvalRef()),
                time.now());
        SecondhandOrder ruled = order.ruleArbitration(command.caseId(), command.ruling(), command.refundAmount(),
                arbitrator, order.orderState(), order.version());
        orderWrites.commit(order, ruled, ACTION_ARBITRATION_RULE, arbitrator, command.traceId());
        orderWrites.notifyBoth(ruled, "secondhand.arbitration.ruled");
        return ruled;
    }

    /** 执行裁决整链（CAS + 审计 + 双方通知 + 退款命令投递）一个工作单元。 */
    Optional<SettlementSubmission> executeArbitrationInTx(ExecuteArbitration command, ActiveTenant actor) {
        SecondhandOrder order = orderWrites.load(command.tenantId(), command.orderId());
        ArbitrationCase target = requireCase(order, command.caseId());
        Money ruledAmount = target.refundAmount() == null ? Money.ZERO_CNY : target.refundAmount();
        Instant now = time.now();
        Supervision executor = new Supervision(actor.actorId(), actor.role(),
                orderWrites.reason(command.reason(), "执行仲裁裁决"), target.caseId().value(), now);
        SecondhandOrder executed = order.executeArbitration(command.caseId(),
                new SecondhandOrder.RefundTicket(target.caseId(), ruledAmount, "仲裁裁决"), executor,
                order.orderState(), order.version());
        orderWrites.commit(order, executed, ACTION_ARBITRATION_EXECUTE, executor, command.traceId());
        orderWrites.notifyBoth(executed, "secondhand.arbitration.executed");
        if (ruledAmount.isZero()) {
            return Optional.empty();
        }
        return Optional.of(orderWrites.submit(
                executed.escrowRefundCommand(target.caseId(), ruledAmount, now, command.traceId()),
                command.traceId(), executed));
    }

    private ArbitrationCase requireCase(SecondhandOrder order, PublicId caseId) {
        return order.arbitration(caseId).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("仲裁案不存在: " + caseId));
    }
}
