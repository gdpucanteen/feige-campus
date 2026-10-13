package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.util.Objects;

/**
 * V4 履约状态转换策略：把"这次迁移允不允许、以哪种完成方式、要不要审计"收敛成一个纯函数判定。
 *
 * <p>只依赖调用方传入的不可变上下文（{@link TransitionContext}），不访问 repository、媒体、定位或通知；
 * 所有拒绝都返回稳定 reason code（与词表/阻断原因同名），不抛异常、不携带 Java 类名或内部信息。
 * 聚合与应用服务在调用本策略前负责准备好上下文里的事实（证据、定位、收货码、异议、风险）。
 */
public final class ErrandFulfillmentTransitionPolicy {

    private ErrandFulfillmentTransitionPolicy() {
    }

    /** 迁移发起者类型；管理员/系统执行者还须通过 capability/reason 门槛。 */
    public enum ActorKind {
        PUBLISHER,
        RIDER,
        ADMIN,
        SYSTEM
    }

    /** 稳定 reason code。 */
    public static final String OK = "OK";
    public static final String UNSUPPORTED_TRANSITION = "UNSUPPORTED_TRANSITION";
    public static final String FROM_TERMINAL = "FROM_TERMINAL";
    public static final String ACTOR_NOT_ALLOWED = "ACTOR_NOT_ALLOWED";
    public static final String COMPLETION_METHOD_IMMUTABLE = "COMPLETION_METHOD_IMMUTABLE";
    public static final String RECEIPT_CODE_NOT_VERIFIED = "RECEIPT_CODE_NOT_VERIFIED";
    public static final String AUTO_COMPLETE_NOT_DUE = "AUTO_COMPLETE_NOT_DUE";
    public static final String ADMIN_CAPABILITY_MISSING = "ADMIN_CAPABILITY_MISSING";
    public static final String ADMIN_REASON_REQUIRED = "ADMIN_REASON_REQUIRED";
    public static final String POST_SALE_WINDOW_CLOSED = "POST_SALE_WINDOW_CLOSED";

    /**
     * @param receiptCodeVerified 收货码哈希比对已通过（收货码完成的前置事实）
     * @param recordedMethod      已写入的完成事实方式（售后期争议还原时必须一致）
     */
    public record TransitionContext(
            ErrandOrderState from,
            ErrandOrderState to,
            ActorKind actor,
            ErrandCompletionMethod intendedMethod,
            ErrandCompletionMethod recordedMethod,
            boolean receiptCodeVerified,
            boolean deadlineDue,
            boolean disputeOpen,
            boolean evidenceSatisfied,
            boolean locationHealthy,
            boolean refundInFlight,
            boolean postSaleWindowOpen,
            ErrandRiskLevel riskLevel,
            boolean riskExempt,
            boolean adminCapabilityOk,
            String adminReason,
            Instant serverNow,
            Instant autoCompleteDeadline) {

        public Builder toBuilder() {
            return new Builder(this);
        }

        public static Builder builder() {
            return new Builder();
        }

        /** 可流式构建的不可变上下文；测试与调用方共用同一默认口径。 */
        public static final class Builder {

            private ErrandOrderState from;
            private ErrandOrderState to;
            private ActorKind actor = ActorKind.RIDER;
            private ErrandCompletionMethod intendedMethod;
            private ErrandCompletionMethod recordedMethod;
            private boolean receiptCodeVerified;
            private boolean deadlineDue;
            private boolean disputeOpen;
            private boolean evidenceSatisfied;
            private boolean locationHealthy = true;
            private boolean refundInFlight;
            private boolean postSaleWindowOpen = true;
            private ErrandRiskLevel riskLevel = ErrandRiskLevel.LOW;
            private boolean riskExempt;
            private boolean adminCapabilityOk;
            private String adminReason;
            private Instant serverNow = Instant.EPOCH;
            private Instant autoCompleteDeadline;

            private Builder() {
            }

            private Builder(TransitionContext context) {
                this.from = context.from;
                this.to = context.to;
                this.actor = context.actor;
                this.intendedMethod = context.intendedMethod;
                this.recordedMethod = context.recordedMethod;
                this.receiptCodeVerified = context.receiptCodeVerified;
                this.deadlineDue = context.deadlineDue;
                this.disputeOpen = context.disputeOpen;
                this.evidenceSatisfied = context.evidenceSatisfied;
                this.locationHealthy = context.locationHealthy;
                this.refundInFlight = context.refundInFlight;
                this.postSaleWindowOpen = context.postSaleWindowOpen;
                this.riskLevel = context.riskLevel;
                this.riskExempt = context.riskExempt;
                this.adminCapabilityOk = context.adminCapabilityOk;
                this.adminReason = context.adminReason;
                this.serverNow = context.serverNow;
                this.autoCompleteDeadline = context.autoCompleteDeadline;
            }

            public Builder from(ErrandOrderState value) {
                this.from = value;
                return this;
            }

            public Builder to(ErrandOrderState value) {
                this.to = value;
                return this;
            }

            public Builder actor(ActorKind value) {
                this.actor = Objects.requireNonNull(value, "actor");
                return this;
            }

            public Builder intendedMethod(ErrandCompletionMethod value) {
                this.intendedMethod = value;
                return this;
            }

            public Builder recordedMethod(ErrandCompletionMethod value) {
                this.recordedMethod = value;
                return this;
            }

            public Builder receiptCodeVerified(boolean value) {
                this.receiptCodeVerified = value;
                return this;
            }

            public Builder deadlineDue(boolean value) {
                this.deadlineDue = value;
                return this;
            }

            public Builder disputeOpen(boolean value) {
                this.disputeOpen = value;
                return this;
            }

            public Builder evidenceSatisfied(boolean value) {
                this.evidenceSatisfied = value;
                return this;
            }

            public Builder locationHealthy(boolean value) {
                this.locationHealthy = value;
                return this;
            }

            public Builder refundInFlight(boolean value) {
                this.refundInFlight = value;
                return this;
            }

            public Builder postSaleWindowOpen(boolean value) {
                this.postSaleWindowOpen = value;
                return this;
            }

            public Builder riskLevel(ErrandRiskLevel value) {
                this.riskLevel = Objects.requireNonNull(value, "riskLevel");
                return this;
            }

            public Builder riskExempt(boolean value) {
                this.riskExempt = value;
                return this;
            }

            public Builder adminCapabilityOk(boolean value) {
                this.adminCapabilityOk = value;
                return this;
            }

            public Builder adminReason(String value) {
                this.adminReason = value;
                return this;
            }

            public Builder serverNow(Instant value) {
                this.serverNow = Objects.requireNonNull(value, "serverNow");
                return this;
            }

            public Builder autoCompleteDeadline(Instant value) {
                this.autoCompleteDeadline = value;
                return this;
            }

            public TransitionContext build() {
                return new TransitionContext(from, to, actor, intendedMethod, recordedMethod,
                        receiptCodeVerified, deadlineDue, disputeOpen, evidenceSatisfied, locationHealthy,
                        refundInFlight, postSaleWindowOpen, riskLevel, riskExempt, adminCapabilityOk,
                        adminReason, serverNow, autoCompleteDeadline);
            }
        }
    }

    /**
     * @param allowed          是否允许迁移
     * @param reasonCode       稳定原因码（拒绝时为具体阻断原因；自动完结阻断与词表同名）
     * @param from             迁移前状态
     * @param to               迁移后状态
     * @param completionMethod 完成方式（仅完成迁移非空）
     * @param requiresAudit    允许的迁移一律要求审计事实
     */
    public record TransitionDecision(boolean allowed, String reasonCode, ErrandOrderState from,
                                     ErrandOrderState to, ErrandCompletionMethod completionMethod,
                                     boolean requiresAudit) {

        public static TransitionDecision allow(ErrandOrderState from, ErrandOrderState to,
                                               ErrandCompletionMethod method) {
            return new TransitionDecision(true, OK, from, to, method, true);
        }

        public static TransitionDecision deny(String reasonCode, ErrandOrderState from,
                                              ErrandOrderState to) {
            return new TransitionDecision(false, reasonCode, from, to, null, false);
        }
    }

    public static TransitionDecision evaluate(TransitionContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        ErrandOrderState from = ctx.from();
        ErrandOrderState to = ctx.to();
        if (from == null || to == null) {
            return TransitionDecision.deny(UNSUPPORTED_TRANSITION, from, to);
        }
        // 终态判定必须先于"原地迁移"判定：完成/取消是终态，重复完成（含原地重放）一律报 FROM_TERMINAL；
        // 唯一的合法终态出口是完成态 → POST_COMPLETION_DISPUTE（售后期争议不改写完成事实）。
        if (from.terminal() && to != ErrandOrderState.POST_COMPLETION_DISPUTE) {
            return TransitionDecision.deny(FROM_TERMINAL, from, to);
        }
        if (from == to) {
            return TransitionDecision.deny(UNSUPPORTED_TRANSITION, from, to);
        }
        if (!from.canMoveTo(to)) {
            return TransitionDecision.deny(UNSUPPORTED_TRANSITION, from, to);
        }
        if (to.completed() || to == ErrandOrderState.POST_COMPLETION_DISPUTE) {
            return evaluateCompletion(ctx);
        }
        if (!actorAllowedFor(ctx, to)) {
            return TransitionDecision.deny(ACTOR_NOT_ALLOWED, from, to);
        }
        return TransitionDecision.allow(from, to, null);
    }

    private static TransitionDecision evaluateCompletion(TransitionContext ctx) {
        ErrandOrderState from = ctx.from();
        ErrandOrderState to = ctx.to();
        if (to == ErrandOrderState.POST_COMPLETION_DISPUTE) {
            if (!ctx.postSaleWindowOpen()) {
                return TransitionDecision.deny(POST_SALE_WINDOW_CLOSED, from, to);
            }
            if (ctx.actor() != ActorKind.PUBLISHER) {
                return TransitionDecision.deny(ACTOR_NOT_ALLOWED, from, to);
            }
            return TransitionDecision.allow(from, to, null);
        }
        ErrandCompletionMethod method = ErrandCompletionMethod.ofState(to);
        if (from == ErrandOrderState.POST_COMPLETION_DISPUTE) {
            // 售后争议解决：还原到原完成方式，不能改写完成事实
            if (ctx.recordedMethod() == null || ctx.recordedMethod() != method) {
                return TransitionDecision.deny(COMPLETION_METHOD_IMMUTABLE, from, to);
            }
            if (ctx.actor() != ActorKind.ADMIN) {
                return TransitionDecision.deny(ACTOR_NOT_ALLOWED, from, to);
            }
            if (!adminGateSatisfied(ctx)) {
                return TransitionDecision.deny(adminGateReason(ctx), from, to);
            }
            return TransitionDecision.allow(from, to, method);
        }
        if (!actorAllowedFor(ctx, to)) {
            return TransitionDecision.deny(ACTOR_NOT_ALLOWED, from, to);
        }
        switch (method) {
            case RIDER_RECEIPT_CODE -> {
                if (!ctx.receiptCodeVerified()) {
                    return TransitionDecision.deny(RECEIPT_CODE_NOT_VERIFIED, from, to);
                }
            }
            case SYSTEM_AUTO_CONFIRM -> {
                if (!ctx.deadlineDue()) {
                    return TransitionDecision.deny(AUTO_COMPLETE_NOT_DUE, from, to);
                }
                if (ctx.disputeOpen()) {
                    return TransitionDecision.deny(ErrandAutoCompletionBlockReason.USER_DISPUTE.name(),
                            from, to);
                }
                if (!ctx.evidenceSatisfied()) {
                    return TransitionDecision.deny(
                            ErrandAutoCompletionBlockReason.EVIDENCE_INCOMPLETE.name(), from, to);
                }
                if (!ctx.locationHealthy()) {
                    return TransitionDecision.deny(
                            ErrandAutoCompletionBlockReason.LOCATION_ANOMALY.name(), from, to);
                }
                if (ctx.refundInFlight()) {
                    return TransitionDecision.deny(
                            ErrandAutoCompletionBlockReason.REFUND_PENDING.name(), from, to);
                }
                // 风险门槛走单一真源（P3-28）：此处原先把同一规则写成
                // `blocks() && !(riskExempt && risk != CRITICAL)`——那是本规则在全仓的第三份编码，
                // 且形状最绕（含一层取反的嵌套 if）。语义不变，只是收口到一个方法。
                if (ctx.riskLevel().blocksAutoCompletion(ctx.riskExempt())) {
                    return TransitionDecision.deny(
                            ErrandAutoCompletionBlockReason.HIGH_RISK.name(), from, to);
                }
            }
            case ADMIN_MANUAL -> {
                if (!adminGateSatisfied(ctx)) {
                    return TransitionDecision.deny(adminGateReason(ctx), from, to);
                }
            }
        }
        return TransitionDecision.allow(from, to, method);
    }

    /** 各目标状态的发起者白名单。 */
    private static boolean actorAllowedFor(TransitionContext ctx, ErrandOrderState to) {
        return switch (to) {
            case PAID -> ctx.actor() == ActorKind.SYSTEM;
            case ACCEPTED, PICKED_UP -> ctx.actor() == ActorKind.RIDER;
            case CANCELLED -> switch (ctx.actor()) {
                case PUBLISHER -> !ctx.from().accepted();
                case ADMIN, SYSTEM -> true;
                case RIDER -> false;
            };
            case DISPUTED -> ctx.actor() == ActorKind.PUBLISHER;
            case DELIVERED_AWAITING_CONFIRMATION -> switch (ctx.from()) {
                case PICKED_UP -> ctx.actor() == ActorKind.RIDER;
                case DISPUTED -> ctx.actor() == ActorKind.ADMIN || ctx.actor() == ActorKind.SYSTEM;
                default -> false;
            };
            case COMPLETED_MANUAL -> ctx.actor() == ActorKind.RIDER;
            case COMPLETED_AUTO -> ctx.actor() == ActorKind.SYSTEM;
            case COMPLETED_ADMIN -> ctx.actor() == ActorKind.ADMIN;
            case POST_COMPLETION_DISPUTE -> ctx.actor() == ActorKind.PUBLISHER;
            default -> false;
        };
    }

    private static boolean adminGateSatisfied(TransitionContext ctx) {
        return ctx.adminCapabilityOk() && ctx.adminReason() != null && !ctx.adminReason().isBlank();
    }

    private static String adminGateReason(TransitionContext ctx) {
        return ctx.adminCapabilityOk() ? ADMIN_REASON_REQUIRED : ADMIN_CAPABILITY_MISSING;
    }
}
