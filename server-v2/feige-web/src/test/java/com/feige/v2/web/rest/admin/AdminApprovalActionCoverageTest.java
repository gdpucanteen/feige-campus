package com.feige.v2.web.rest.admin;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.platform.operation.AdminAuditService;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P1-03/P1-04（D2）：{@code requiresApproval=true} 的集合必须与审批中心可建单的动作词表
 * <b>逐字相等</b>——多一个就是"要求审批但无法建单"的假标记，少一个就是"资金动作绕过审批"。
 * 契约枚举、拦截器词表与执行侧 {@code ApprovalAction} 三处同源。
 */
class AdminApprovalActionCoverageTest {

    private static List<String> requiresApprovalActions() {
        return Arrays.stream(AdminAuditService.SensitiveAction.values())
                .filter(AdminAuditService.SensitiveAction::requiresApproval)
                .map(AdminAuditService.SensitiveAction::actionCode)
                .toList();
    }

    @Test
    @DisplayName("真审批集合 = ApprovalAction = 契约/词汇表（13 个资金决定，不多不少）")
    void approvalRequiredSetMatchesExecutableActions() {
        var executable = Arrays.stream(V2AdminApprovalController.ApprovalAction.values())
                .map(V2AdminApprovalController.ApprovalAction::actionCode)
                .toList();
        var vocabulary = AdminStateVocabulary.APPROVAL_ACTION;

        assertThat(requiresApprovalActions())
                .as("requiresApproval=true 的动作必须都能在审批中心建单")
                .containsExactlyInAnyOrderElementsOf(executable)
                .hasSize(13);
        assertThat(vocabulary)
                .as("契约/出参词表与执行侧动作目录逐字一致")
                .containsExactlyInAnyOrderElementsOf(executable);
    }

    @Test
    @DisplayName("非资金/审批中心无法表达的动作一律 false：骑手生命周期、风险标记、收货码、配置、余额调整")
    void nonMoneyActionsDoNotPretendToRequireApproval() {
        for (var action : List.of(AdminAuditService.SensitiveAction.BALANCE_ADJUST,
                AdminAuditService.SensitiveAction.RECEIPT_CODE_RESET,
                AdminAuditService.SensitiveAction.CONFIG_PUBLISH,
                AdminAuditService.SensitiveAction.CONFIG_ROLLBACK,
                AdminAuditService.SensitiveAction.ERRAND_RISK_MARK,
                AdminAuditService.SensitiveAction.ERRAND_RIDER_APPROVE,
                AdminAuditService.SensitiveAction.ERRAND_RIDER_SUSPEND,
                AdminAuditService.SensitiveAction.ERRAND_RIDER_DENY,
                AdminAuditService.SensitiveAction.ERRAND_RIDER_QUALIFY,
                AdminAuditService.SensitiveAction.ERRAND_RIDER_SERVICE_WINDOW,
                AdminAuditService.SensitiveAction.ERRAND_RIDER_SERVICE_ZONE)) {
            assertThat(action.requiresApproval())
                    .as("%s 无法在审批中心建单，不得保留假审批标记", action)
                    .isFalse();
        }
    }
}
