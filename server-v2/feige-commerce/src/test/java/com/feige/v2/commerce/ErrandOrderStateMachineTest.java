package com.feige.v2.commerce;

import java.time.Instant;
import java.util.stream.Stream;

import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
import com.feige.v2.commerce.domain.errand.ErrandCompletionMethod;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentTransitionPolicy;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentTransitionPolicy.ActorKind;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentTransitionPolicy.TransitionContext;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentTransitionPolicy.TransitionDecision;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V4 履约状态机穷举：合法链路、禁跳步、完成方式不可变、异议阻断、管理员门槛。
 * 判定只依赖不可变上下文（{@link TransitionContext}），策略不得访问仓储/媒体/定位/通知。
 */
class ErrandOrderStateMachineTest {

    private static final Instant NOW = Instant.parse("2026-09-29T08:00:00Z");

    private static ErrandFulfillmentPolicy policy() {
        return new ErrandFulfillmentPolicy(4,
                new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
                new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
                30, 48, 5, 180, 7, false);
    }

    private static TransitionContext.Builder base(ErrandOrderState from, ErrandOrderState to) {
        return TransitionContext.builder()
                .from(from).to(to)
                .actor(ActorKind.RIDER)
                .intendedMethod(ErrandCompletionMethod.RIDER_RECEIPT_CODE)
                .riskLevel(ErrandRiskLevel.LOW)
                .serverNow(NOW)
                .autoCompleteDeadline(NOW.plusSeconds(3600));
    }

    // ------------------------------------------------------------------ 词表

    @Test
    void vocabularyMatchesFrozenV4WordList() {
        assertEquals(11, ErrandOrderState.values().length);
        assertEquals("UNPAID", ErrandOrderState.values()[0].name());
        assertEquals("POST_COMPLETION_DISPUTE", ErrandOrderState.values()[10].name());
        assertEquals(3, ErrandCompletionMethod.values().length);
        assertEquals("RIDER_RECEIPT_CODE", ErrandCompletionMethod.values()[0].name());
        assertEquals("SYSTEM_AUTO_CONFIRM", ErrandCompletionMethod.values()[1].name());
        assertEquals("ADMIN_MANUAL", ErrandCompletionMethod.values()[2].name());
    }

    // ------------------------------------------------------------------ 合法链路（非完成段）

    @Test
    void happyPathTransitionsBeforeCompletionAreAllAllowed() {
        Stream.of(
                        new ErrandOrderState[] { ErrandOrderState.UNPAID, ErrandOrderState.PAID },
                        new ErrandOrderState[] { ErrandOrderState.PAID, ErrandOrderState.ACCEPTED },
                        new ErrandOrderState[] { ErrandOrderState.ACCEPTED, ErrandOrderState.PICKED_UP },
                        new ErrandOrderState[] { ErrandOrderState.PICKED_UP,
                                ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION })
                .forEach(pair -> {
                    ActorKind initiator = pair[0] == ErrandOrderState.UNPAID ? ActorKind.SYSTEM
                            : ActorKind.RIDER;
                    TransitionDecision decision = ErrandFulfillmentTransitionPolicy.evaluate(
                            base(pair[0], pair[1]).actor(initiator).build());
                    assertTrue(decision.allowed(), () -> pair[0] + " -> " + pair[1] + " 应合法: " + decision);
                    assertTrue(decision.requiresAudit());
                });
    }

    @Test
    void completionMethodBindsToCompletionState() {
        TransitionContext manual = base(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                ErrandOrderState.COMPLETED_MANUAL).receiptCodeVerified(true).build();
        TransitionDecision manualDecision = ErrandFulfillmentTransitionPolicy.evaluate(manual);
        assertTrue(manualDecision.allowed(), () -> "收货码完成应合法: " + manualDecision);
        assertEquals(ErrandCompletionMethod.RIDER_RECEIPT_CODE, manualDecision.completionMethod());

        TransitionContext auto = base(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                ErrandOrderState.COMPLETED_AUTO)
                .actor(ActorKind.SYSTEM)
                .intendedMethod(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM)
                .deadlineDue(true)
                .evidenceSatisfied(true)
                .locationHealthy(true)
                .build();
        TransitionDecision autoDecision = ErrandFulfillmentTransitionPolicy.evaluate(auto);
        assertTrue(autoDecision.allowed(), () -> "自动完结应合法: " + autoDecision);
        assertEquals(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM, autoDecision.completionMethod());

        TransitionContext admin = base(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                ErrandOrderState.COMPLETED_ADMIN)
                .actor(ActorKind.ADMIN)
                .intendedMethod(ErrandCompletionMethod.ADMIN_MANUAL)
                .adminCapabilityOk(true)
                .adminReason("客服救援：用户无法提供收货码")
                .build();
        TransitionDecision adminDecision = ErrandFulfillmentTransitionPolicy.evaluate(admin);
        assertTrue(adminDecision.allowed(), () -> "管理员人工完结应合法: " + adminDecision);
        assertEquals(ErrandCompletionMethod.ADMIN_MANUAL, adminDecision.completionMethod());

        // 异议裁决路径：DISPUTED → COMPLETED_ADMIN（专用后台接口）
        TransitionContext disputeResolution = admin.toBuilder()
                .from(ErrandOrderState.DISPUTED).disputeOpen(true).build();
        assertTrue(ErrandFulfillmentTransitionPolicy.evaluate(disputeResolution).allowed());
    }

    // ------------------------------------------------------------------ 禁跳步

    @Test
    void skippingStagesIsDeniedWithStableReasons() {
        Stream.of(
                new ErrandOrderState[] { ErrandOrderState.UNPAID, ErrandOrderState.ACCEPTED },
                new ErrandOrderState[] { ErrandOrderState.UNPAID, ErrandOrderState.PICKED_UP },
                new ErrandOrderState[] { ErrandOrderState.UNPAID,
                        ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION },
                new ErrandOrderState[] { ErrandOrderState.PAID, ErrandOrderState.PICKED_UP },
                new ErrandOrderState[] { ErrandOrderState.PAID,
                        ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION },
                new ErrandOrderState[] { ErrandOrderState.ACCEPTED,
                        ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION },
                new ErrandOrderState[] { ErrandOrderState.PICKED_UP, ErrandOrderState.COMPLETED_MANUAL })
                .forEach(pair -> {
                    TransitionDecision decision = ErrandFulfillmentTransitionPolicy.evaluate(base(pair[0],
                            pair[1]).build());
                    assertFalse(decision.allowed(), () -> pair[0] + " -> " + pair[1] + " 必须拒绝");
                    assertEquals("UNSUPPORTED_TRANSITION", decision.reasonCode());
                });
    }

    // ------------------------------------------------------------------ 占不占来源单（同源去重闸口径）

    @Test
    void sourceIsOccupiedUntilGoodsReachBuyer() {
        // 判据是"货到手没"，不是状态机走到哪：11 个值逐一钉死，改口径必须改这张表。
        assertTrue(ErrandOrderState.UNPAID.occupiesSource());
        assertTrue(ErrandOrderState.PAID.occupiesSource());
        assertTrue(ErrandOrderState.ACCEPTED.occupiesSource());
        assertTrue(ErrandOrderState.PICKED_UP.occupiesSource());
        assertTrue(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION.occupiesSource());
        assertTrue(ErrandOrderState.DISPUTED.occupiesSource());

        assertFalse(ErrandOrderState.COMPLETED_MANUAL.occupiesSource());
        assertFalse(ErrandOrderState.COMPLETED_AUTO.occupiesSource());
        assertFalse(ErrandOrderState.COMPLETED_ADMIN.occupiesSource());
        assertFalse(ErrandOrderState.CANCELLED.occupiesSource());
        // 售后期争议必然发生在"完成事实已写入"之后，不再占着来源单——否则退货上门取件会被自己的历史单挡住。
        assertFalse(ErrandOrderState.POST_COMPLETION_DISPUTE.occupiesSource());
    }

    @Test
    void postCompletionDisputeIsNotTerminalButReleasesSource() {
        assertFalse(ErrandOrderState.POST_COMPLETION_DISPUTE.terminal(), "争议要能还原到原完成态，不是终态");
        assertFalse(ErrandOrderState.POST_COMPLETION_DISPUTE.occupiesSource(), "但来源单已经自由了");
    }

    // ------------------------------------------------------------------ 终态与完成方式不可变

    @Test
    void terminalStatesCannotCompleteAgain() {
        for (ErrandOrderState terminal : new ErrandOrderState[] { ErrandOrderState.COMPLETED_MANUAL,
                ErrandOrderState.COMPLETED_AUTO, ErrandOrderState.COMPLETED_ADMIN,
                ErrandOrderState.CANCELLED }) {
            TransitionDecision decision = ErrandFulfillmentTransitionPolicy.evaluate(
                    base(terminal, ErrandOrderState.COMPLETED_MANUAL).build());
            assertFalse(decision.allowed(), terminal + " 是终态，不能再次完成");
            assertEquals("FROM_TERMINAL", decision.reasonCode());
        }
    }

    @Test
    void completionMethodCannotBeOverwritten() {
        // 自动完结之后再次以收货码完成：FROM_TERMINAL（完成事实已存在）
        TransitionDecision overwrite = ErrandFulfillmentTransitionPolicy.evaluate(
                base(ErrandOrderState.COMPLETED_AUTO, ErrandOrderState.COMPLETED_MANUAL).build());
        assertFalse(overwrite.allowed());
        assertEquals("FROM_TERMINAL", overwrite.reasonCode());

        // 售后争议解决只能还原为原完成方式（SYSTEM_AUTO_CONFIRM）
        TransitionContext restoreWrong = TransitionContext.builder()
                .from(ErrandOrderState.POST_COMPLETION_DISPUTE).to(ErrandOrderState.COMPLETED_MANUAL)
                .actor(ActorKind.ADMIN).adminCapabilityOk(true).adminReason("售后裁决")
                .recordedMethod(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM)
                .intendedMethod(ErrandCompletionMethod.RIDER_RECEIPT_CODE)
                .riskLevel(ErrandRiskLevel.LOW).serverNow(NOW)
                .build();
        TransitionDecision denied = ErrandFulfillmentTransitionPolicy.evaluate(restoreWrong);
        assertFalse(denied.allowed());
        assertEquals("COMPLETION_METHOD_IMMUTABLE", denied.reasonCode());

        TransitionContext restoreRight = restoreWrong.toBuilder()
                .to(ErrandOrderState.COMPLETED_AUTO)
                .intendedMethod(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM)
                .build();
        TransitionDecision allowed = ErrandFulfillmentTransitionPolicy.evaluate(restoreRight);
        assertTrue(allowed.allowed());
        assertEquals(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM, allowed.completionMethod());
    }

    // ------------------------------------------------------------------ 收货码完成门槛

    @Test
    void receiptCodeCompletionRequiresVerifiedCode() {
        TransitionContext unverified = base(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                ErrandOrderState.COMPLETED_MANUAL).receiptCodeVerified(false).build();
        TransitionDecision decision = ErrandFulfillmentTransitionPolicy.evaluate(unverified);
        assertFalse(decision.allowed());
        assertEquals("RECEIPT_CODE_NOT_VERIFIED", decision.reasonCode());
    }

    @Test
    void onlyRiderMayCompleteByReceiptCode() {
        TransitionContext publisher = base(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                ErrandOrderState.COMPLETED_MANUAL).actor(ActorKind.PUBLISHER)
                .receiptCodeVerified(true).build();
        assertEquals("ACTOR_NOT_ALLOWED",
                ErrandFulfillmentTransitionPolicy.evaluate(publisher).reasonCode());
    }

    // ------------------------------------------------------------------ 自动完结资格

    @Test
    void autoCompletionRequiresDueDeadlineAndHealthyFacts() {
        TransitionContext.Builder due = base(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                ErrandOrderState.COMPLETED_AUTO)
                .actor(ActorKind.SYSTEM)
                .intendedMethod(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM)
                .deadlineDue(true)
                .evidenceSatisfied(true)
                .locationHealthy(true);

        // 基准上下文先固化：Builder 是可变对象，负向变体一律从它的 toBuilder 派生，
        // 否则 deadlineDue(false) 会永久污染共享 builder，后续断言全部误报 AUTO_COMPLETE_NOT_DUE。
        TransitionContext dueContext = due.build();
        assertTrue(ErrandFulfillmentTransitionPolicy.evaluate(dueContext).allowed());

        assertEquals("AUTO_COMPLETE_NOT_DUE",
                ErrandFulfillmentTransitionPolicy.evaluate(
                        dueContext.toBuilder().deadlineDue(false).build()).reasonCode());
        assertEquals(ErrandAutoCompletionBlockReason.EVIDENCE_INCOMPLETE.name(),
                ErrandFulfillmentTransitionPolicy.evaluate(
                        dueContext.toBuilder().evidenceSatisfied(false).build()).reasonCode());
        assertEquals(ErrandAutoCompletionBlockReason.LOCATION_ANOMALY.name(),
                ErrandFulfillmentTransitionPolicy.evaluate(
                        dueContext.toBuilder().locationHealthy(false).build()).reasonCode());
        assertEquals(ErrandAutoCompletionBlockReason.USER_DISPUTE.name(),
                ErrandFulfillmentTransitionPolicy.evaluate(
                        dueContext.toBuilder().disputeOpen(true).build()).reasonCode());
        assertEquals(ErrandAutoCompletionBlockReason.REFUND_PENDING.name(),
                ErrandFulfillmentTransitionPolicy.evaluate(
                        dueContext.toBuilder().refundInFlight(true).build()).reasonCode());
        assertEquals(ErrandAutoCompletionBlockReason.HIGH_RISK.name(),
                ErrandFulfillmentTransitionPolicy.evaluate(
                        dueContext.toBuilder().riskLevel(ErrandRiskLevel.HIGH).build()).reasonCode());

        // 高风险 + 明确豁免校验通过 → 允许
        assertTrue(ErrandFulfillmentTransitionPolicy.evaluate(
                dueContext.toBuilder().riskLevel(ErrandRiskLevel.HIGH).riskExempt(true).build()).allowed());

        // CRITICAL 即使声明豁免也不允许自动完结
        assertFalse(ErrandFulfillmentTransitionPolicy.evaluate(
                dueContext.toBuilder().riskLevel(ErrandRiskLevel.CRITICAL).riskExempt(true).build()).allowed());

        // 只有系统执行者可以自动完结
        assertEquals("ACTOR_NOT_ALLOWED",
                ErrandFulfillmentTransitionPolicy.evaluate(
                        dueContext.toBuilder().actor(ActorKind.RIDER).build()).reasonCode());
    }

    // ------------------------------------------------------------------ 异议

    @Test
    void publisherMayDisputeFromAwaitingConfirmation() {
        TransitionContext dispute = base(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                ErrandOrderState.DISPUTED).actor(ActorKind.PUBLISHER)
                .intendedMethod(null).build();
        TransitionDecision decision = ErrandFulfillmentTransitionPolicy.evaluate(dispute);
        assertTrue(decision.allowed());
        assertTrue(decision.requiresAudit());
    }

    @Test
    void riderCannotDispute() {
        TransitionContext dispute = base(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                ErrandOrderState.DISPUTED).actor(ActorKind.RIDER).intendedMethod(null).build();
        assertEquals("ACTOR_NOT_ALLOWED",
                ErrandFulfillmentTransitionPolicy.evaluate(dispute).reasonCode());
    }

    @Test
    void postCompletionDisputeMustStayInWindow() {
        TransitionContext open = base(ErrandOrderState.COMPLETED_AUTO,
                ErrandOrderState.POST_COMPLETION_DISPUTE)
                .actor(ActorKind.PUBLISHER).intendedMethod(null)
                .postSaleWindowOpen(true).build();
        assertTrue(ErrandFulfillmentTransitionPolicy.evaluate(open).allowed());

        TransitionContext closedWindow = open.toBuilder().postSaleWindowOpen(false).build();
        assertEquals("POST_SALE_WINDOW_CLOSED",
                ErrandFulfillmentTransitionPolicy.evaluate(closedWindow).reasonCode());
    }

    // ------------------------------------------------------------------ 管理员门槛

    @Test
    void adminManualCompletionRequiresCapabilityAndReason() {
        TransitionContext noCapability = base(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                ErrandOrderState.COMPLETED_ADMIN)
                .actor(ActorKind.ADMIN)
                .intendedMethod(ErrandCompletionMethod.ADMIN_MANUAL)
                .adminReason("客服救援").build();
        assertEquals("ADMIN_CAPABILITY_MISSING",
                ErrandFulfillmentTransitionPolicy.evaluate(noCapability).reasonCode());

        TransitionContext noReason = noCapability.toBuilder().adminCapabilityOk(true).adminReason(null).build();
        assertEquals("ADMIN_REASON_REQUIRED",
                ErrandFulfillmentTransitionPolicy.evaluate(noReason).reasonCode());

        TransitionContext ok = noCapability.toBuilder().adminCapabilityOk(true).build();
        assertTrue(ErrandFulfillmentTransitionPolicy.evaluate(ok).allowed());
    }

    // ------------------------------------------------------------------ 快照策略

    @Test
    void evidencePolicyDefaultsAndValidation() {
        ErrandFulfillmentPolicy snapshot = policy();
        assertEquals(ErrandEvidenceRequirement.REQUIRED, snapshot.evidenceFor(ErrandEvidenceStage.PICKUP)
                .requirement());
        assertEquals(48, snapshot.autoCompleteHours());
        assertEquals(5, snapshot.receiptCodeMaxAttempts());
        assertEquals(30, snapshot.phoneVisibleMinutes());
        assertEquals(7, snapshot.postSaleWindowDays());
    }
}
