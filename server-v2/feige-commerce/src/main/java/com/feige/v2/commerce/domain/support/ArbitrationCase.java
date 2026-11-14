package com.feige.v2.commerce.domain.support;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 争议仲裁案：二手"已发货后退款"的唯一合法通道。
 *
 * <p>裁决不是日志字段而是聚合内事实，交易状态机在执行退款/放款前必须核对案号与裁决内容，
 * 因此"管理员口头同意就退款"这类绕过路径无法通过构造。
 *
 * <p>举证记录只追加：V1 允许当事人删证据后重新提交，导致裁决依据不可复现。
 * 超过举证期仍允许补交（漏提交不该让弱势方直接败诉），但补交会留下 {@code lateSubmission} 标记。
 */
public record ArbitrationCase(
        PublicId caseId,
        PublicId applicantId,
        PublicId respondentId,
        String claim,
        State state,
        Ruling ruling,
        Money refundAmount,
        Instant filedAt,
        Instant evidenceDeadline,
        Instant ruledAt,
        PublicId arbitratorId,
        String approvalRef,
        List<Evidence> evidences,
        long version) {

    public ArbitrationCase {
        caseId = Objects.requireNonNull(caseId, "caseId");
        applicantId = Objects.requireNonNull(applicantId, "applicantId");
        respondentId = Objects.requireNonNull(respondentId, "respondentId");
        claim = Invariant.requireText(claim, ErrorCode.VALIDATION_FAILED, "仲裁申请必须写明主张");
        state = Objects.requireNonNull(state, "state");
        filedAt = Objects.requireNonNull(filedAt, "filedAt");
        evidenceDeadline = Objects.requireNonNull(evidenceDeadline, "evidenceDeadline");
        evidences = List.copyOf(Objects.requireNonNull(evidences, "evidences"));
        if (ruling != null && !ruling.compatibleWith(refundAmount)) {
            throw ErrorCode.VALIDATION_FAILED.of("裁决 " + ruling + " 与退款金额 " + refundAmount + " 不匹配");
        }
        if ((state == State.RULED || state == State.EXECUTED) && (ruling == null || ruledAt == null
                || arbitratorId == null || approvalRef == null || approvalRef.isBlank())) {
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of("已裁决的仲裁案缺少裁决人/时间/审批引用");
        }
        if (state == State.FILED && (ruling != null || ruledAt != null)) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("未裁决的仲裁案不得携带裁决结果");
        }
        if (version < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("仲裁案版本非法: " + version);
        }
    }

    /** 立案：只有交易参与方能申请，裁决由后面的受监督入口给出。 */
    public static ArbitrationCase file(PublicId caseId, PublicId applicantId, PublicId respondentId, String claim,
                                       Instant filedAt, OrderTimeoutPolicy timeouts) {
        Objects.requireNonNull(timeouts, "timeouts");
        Invariant.check(!applicantId.equals(respondentId), ErrorCode.VALIDATION_FAILED, "仲裁双方不能是同一账号");
        return new ArbitrationCase(caseId, applicantId, respondentId, claim, State.FILED, null, null,
                filedAt, timeouts.evidenceDeadline(filedAt), null, null, null, List.of(), 0L);
    }

    public enum State {
        /** 已立案、举证中。 */
        FILED,
        /** 已裁决、待执行。 */
        RULED,
        /** 裁决已被状态机执行，不可重复执行。 */
        EXECUTED;

        public boolean open() {
            return this == FILED;
        }
    }

    public enum Ruling {
        /** 继续履行：交易按原计划推进，不得退款。 */
        CONTINUE_PERFORMANCE(false),
        /** 全额退款给买家。 */
        REFUND_FULL(true),
        /** 部分退款，剩余资金仍可放款。 */
        REFUND_PARTIAL(true),
        /** 直接放款给卖家（买家申诉不成立但资金已到期）。 */
        RELEASE_ESCROW(false),
        /** 驳回申请（买家诉求不成立）。 */
        DISMISS_CLAIM(false),
        /**
         * 调解结案：平台促成双方自行和解，<b>不强制退款、不改变资金</b>，也不判任何一方担责。
         *
         * <p>与 {@link #DISMISS_CLAIM} 的区别是"结论不同"而不是"谁赢"：DISMISS 是"买家诉求不成立"，
         * MEDIATED 是"双方已谈成、平台不再裁"。执行时只封存案件，不动货款、不落信用扣分。
         */
        MEDIATED(false);

        private final boolean refund;

        Ruling(boolean refund) {
            this.refund = refund;
        }

        public boolean requiresRefund() {
            return refund;
        }

        boolean compatibleWith(Money amount) {
            return refund ? amount != null && amount.isPositive() : amount == null;
        }
    }

    /** 举证材料只存引用，文件本体在媒体上下文，普通用户没有删除入口。 */
    public record Evidence(PublicId evidenceId, PublicId submittedBy, String fileReference, String description,
                           Instant at, boolean lateSubmission) {

        public Evidence {
            evidenceId = Objects.requireNonNull(evidenceId, "evidenceId");
            submittedBy = Objects.requireNonNull(submittedBy, "submittedBy");
            fileReference = Invariant.requireText(fileReference, ErrorCode.VALIDATION_FAILED, "举证必须引用已上传的文件");
            at = Objects.requireNonNull(at, "at");
        }
    }

    public boolean ruled() {
        return state != State.FILED;
    }

    public boolean executed() {
        return state == State.EXECUTED;
    }

    public boolean party(PublicId actorId) {
        return applicantId.equals(actorId) || respondentId.equals(actorId);
    }

    public boolean releaseRuled() {
        return ruling == Ruling.RELEASE_ESCROW;
    }

    public ArbitrationCase submitEvidence(Evidence evidence, Supervision actor) {
        Objects.requireNonNull(evidence, "evidence");
        Invariant.check(state == State.FILED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "仲裁案已 " + state + "，不再接受举证");
        Invariant.check(party(actor.operatorId()), ErrorCode.ACCESS_DENIED, "只有争议双方可以举证");
        List<Evidence> appended = new ArrayList<>(evidences);
        appended.add(evidence);
        return new ArbitrationCase(caseId, applicantId, respondentId, claim, state, ruling, refundAmount,
                filedAt, evidenceDeadline, ruledAt, arbitratorId, approvalRef, appended, version + 1);
    }

    public ArbitrationCase rule(Ruling decision, Money refund, Supervision arbitrator) {
        Objects.requireNonNull(decision, "decision");
        Invariant.check(state == State.FILED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "重复仲裁被拒绝：案件已裁决为 " + ruling);
        Invariant.check(arbitrator.role() == ActorRole.SCHOOL_ADMIN || arbitrator.role() == ActorRole.PLATFORM_ADMIN
                        || arbitrator.role() == ActorRole.FINANCE_OPERATOR,
                ErrorCode.ACCESS_DENIED, "仲裁裁决需要管理员角色");
        return new ArbitrationCase(caseId, applicantId, respondentId, claim, State.RULED, decision, refund,
                filedAt, evidenceDeadline, arbitrator.at(), arbitrator.operatorId(), arbitrator.approvalRef(),
                evidences, version + 1);
    }

    /** 裁决执行一次即封存，避免"仲裁重试"造成二次退款或二次放款。 */
    public ArbitrationCase markExecuted() {
        Invariant.check(state == State.RULED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "裁决 " + ruling + " 当前不可执行（状态 " + state + "）");
        return new ArbitrationCase(caseId, applicantId, respondentId, claim, State.EXECUTED, ruling, refundAmount,
                filedAt, evidenceDeadline, ruledAt, arbitratorId, approvalRef, evidences, version + 1);
    }

    public boolean evidenceClosed(Instant now) {
        return !now.isBefore(evidenceDeadline);
    }
}
