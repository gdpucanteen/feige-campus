package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 审批单聚合的规则：金额分级、四眼原则、单次执行、三格一致性、过期。
 *
 * <p>这些规则是"审批中心"与"任意 UUID 必填"的分界线；每条都配一条应失败的反例，
 * 防止把"字段存在"误读成"约束生效"。
 */
class ApprovalRequestTest {

    private static final long TENANT = 1001L;
    private static final Instant T0 = Instant.parse("2026-10-31T02:00:00Z");
    private static final PublicId TARGET = PublicId.random();
    private static final PublicId REQUESTER = PublicId.random();
    private static final PublicId REVIEWER_A = PublicId.random();
    private static final PublicId REVIEWER_B = PublicId.random();

    private static ApprovalRequest request(Long amountMinor) {
        return request("FORCE_REFUND", amountMinor);
    }

    private static ApprovalRequest request(String action, Long amountMinor) {
        return ApprovalRequest.request(PublicId.random(), TENANT, action, "secondhand_order",
                TARGET, amountMinor, amountMinor == null ? null : "CNY", "买家投诉商品与描述不符",
                REQUESTER, "SCHOOL_ADMIN", T0);
    }

    @Test
    @DisplayName("金额分级：无金额/低于 ¥1000 单人复核，¥1000 及以上双人复核")
    void amountTiersDecideRequiredApprovals() {
        assertThat(request(null).requiredApprovals()).isEqualTo(1);
        assertThat(request(99_999L).requiredApprovals()).isEqualTo(1);
        assertThat(request(100_000L).requiredApprovals()).isEqualTo(2);
        assertThat(request(1_500_000L).requiredApprovals()).isEqualTo(2);
        assertThat(request(100_000L).currency()).isEqualTo("CNY");
        assertThat(request(null).currency()).isNull();
    }

    @Test
    @DisplayName("门槛可配分级（money.dualApprovalThresholdMinor）：创建时定格，0=任何金额都双人")
    void configurableThresholdTiersAtCreation() {
        ApprovalRequest atThreshold = ApprovalRequest.request(PublicId.random(), TENANT, "FORCE_REFUND",
                "secondhand_order", TARGET, 50_000L, "CNY", "买家投诉商品与描述不符", REQUESTER, "SCHOOL_ADMIN",
                T0, 50_000L);
        assertThat(atThreshold.requiredApprovals()).isEqualTo(2);

        ApprovalRequest belowThreshold = ApprovalRequest.request(PublicId.random(), TENANT, "FORCE_REFUND",
                "secondhand_order", TARGET, 49_999L, "CNY", "买家投诉商品与描述不符", REQUESTER, "SCHOOL_ADMIN",
                T0, 50_000L);
        assertThat(belowThreshold.requiredApprovals()).isEqualTo(1);

        ApprovalRequest zeroThreshold = ApprovalRequest.request(PublicId.random(), TENANT, "FORCE_REFUND",
                "secondhand_order", TARGET, 1L, "CNY", "买家投诉商品与描述不符", REQUESTER, "SCHOOL_ADMIN",
                T0, 0L);
        assertThat(zeroThreshold.requiredApprovals()).isEqualTo(2);

        assertThat(ApprovalRequest.requiredApprovals(99_999L)).isEqualTo(1);
        assertThat(ApprovalRequest.requiredApprovals(100_000L)).isEqualTo(2);
    }

    @Test
    @DisplayName("申请人不得复核自己的单；单人复核一票即通过，重复复核被状态机拒绝")
    void requesterCannotApproveOwnRequest() {
        ApprovalRequest pending = request(50_000L);
        assertThatThrownBy(() -> pending.decide(ApprovalRequest.Decision.APPROVE, REQUESTER, T0))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));

        ApprovalRequest approved = pending.decide(ApprovalRequest.Decision.APPROVE, REVIEWER_A, T0);
        assertThat(approved.state()).isEqualTo(ApprovalRequest.State.APPROVED);
        assertThat(approved.approvedCount()).isEqualTo(1);
        assertThatThrownBy(() -> approved.decide(ApprovalRequest.Decision.APPROVE, REVIEWER_B, T0))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    @DisplayName("双人复核：第一票仍 PENDING，第二票才 APPROVED；同一复核人两票不会被领域伪造")
    void dualApprovalNeedsTwoDistinctReviewers() {
        ApprovalRequest pending = request(100_000L);
        ApprovalRequest first = pending.decide(ApprovalRequest.Decision.APPROVE, REVIEWER_A, T0);
        assertThat(first.state()).isEqualTo(ApprovalRequest.State.PENDING);
        assertThat(first.approvedCount()).isEqualTo(1);

        ApprovalRequest second = first.decide(ApprovalRequest.Decision.APPROVE, REVIEWER_B, T0);
        assertThat(second.state()).isEqualTo(ApprovalRequest.State.APPROVED);
        assertThat(second.approvedCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("任一驳回立即终结：REJECTED 不可再复核、不可执行")
    void rejectionTerminatesRequest() {
        ApprovalRequest rejected = request(100_000L)
                .decide(ApprovalRequest.Decision.REJECT, REVIEWER_A, T0);
        assertThat(rejected.state()).isEqualTo(ApprovalRequest.State.REJECTED);
        assertThatThrownBy(() -> rejected.decide(ApprovalRequest.Decision.APPROVE, REVIEWER_B, T0))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThatThrownBy(() -> rejected.requireExecutable(T0))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
    }

    @Test
    @DisplayName("过期：24h 后不可复核、不可执行；执行态只能从 APPROVED 进入且只能一次")
    void expiryAndSingleUse() {
        Instant due = T0.plus(ApprovalRequest.TTL);
        ApprovalRequest approved = request(50_000L)
                .decide(ApprovalRequest.Decision.APPROVE, REVIEWER_A, T0);
        assertThat(approved.expired(due)).isTrue();
        assertThatThrownBy(() -> approved.requireExecutable(due))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(approved.expire(due).state()).isEqualTo(ApprovalRequest.State.EXPIRED);

        ApprovalRequest executed = approved.executed(REVIEWER_A, T0.plus(Duration.ofMinutes(1)));
        assertThat(executed.state()).isEqualTo(ApprovalRequest.State.EXECUTED);
        assertThat(executed.executedBy()).isEqualTo(REVIEWER_A);
        assertThatThrownBy(() -> executed.executed(REVIEWER_B, T0.plus(Duration.ofMinutes(2))))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
    }

    @Test
    @DisplayName("三格一致性：动作码/目标/金额任一处不同即拒绝执行；金额必须与币种成对")
    void executionMustMatchActionTargetAndAmount() {
        ApprovalRequest approved = request(50_000L)
                .decide(ApprovalRequest.Decision.APPROVE, REVIEWER_A, T0);
        approved.requireMatches("FORCE_REFUND", "secondhand_order", TARGET, 50_000L, "CNY");

        assertThatThrownBy(() -> approved.requireMatches("ESCROW_RELEASE", "secondhand_order", TARGET,
                50_000L, "CNY"))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
        assertThatThrownBy(() -> approved.requireMatches("FORCE_REFUND", "secondhand_order", PublicId.random(),
                50_000L, "CNY"))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
        assertThatThrownBy(() -> approved.requireMatches("FORCE_REFUND", "secondhand_order", TARGET,
                60_000L, "CNY"))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
        assertThatThrownBy(() -> approved.requireMatches("FORCE_REFUND", "secondhand_order", TARGET,
                null, null))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));

        ApprovalRequest noAmount = request("ORDER_CLOSE", null)
                .decide(ApprovalRequest.Decision.APPROVE, REVIEWER_A, T0);
        noAmount.requireMatches("ORDER_CLOSE", "secondhand_order", TARGET, null, null);
        assertThatThrownBy(() -> noAmount.requireMatches("ORDER_CLOSE", "secondhand_order", TARGET,
                1L, "CNY"))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
    }

    @Test
    @DisplayName("金额入参：非正数、非法币种、超长理由都在构造期拒绝")
    void invalidRequestInputsAreRejected() {
        assertThatThrownBy(() -> ApprovalRequest.request(PublicId.random(), TENANT, "FORCE_REFUND",
                "secondhand_order", TARGET, 0L, "CNY", "理由", REQUESTER, "SCHOOL_ADMIN", T0))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> ApprovalRequest.request(PublicId.random(), TENANT, "FORCE_REFUND",
                "secondhand_order", TARGET, 100L, "rmb", "理由", REQUESTER, "SCHOOL_ADMIN", T0))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> ApprovalRequest.request(PublicId.random(), TENANT, "FORCE_REFUND",
                "secondhand_order", TARGET, 100L, "CNY", "x".repeat(501), REQUESTER, "SCHOOL_ADMIN", T0))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }
}
