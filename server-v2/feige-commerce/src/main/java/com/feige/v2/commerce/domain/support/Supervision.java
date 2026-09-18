package com.feige.v2.commerce.domain.support;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 受监督动作的凭证：任何"绕过当事人意愿"的状态迁移（超时自动确认、仲裁裁决执行、管理员强制操作、
 * 渠道回执落单）都必须携带本凭证进入同一状态机入口，V1 的旁路直改状态正是从这里堵住的。
 *
 * @param approvalRef 审批/裁决引用（仲裁案号、审批工单号）。管理员与系统执行者必填，
 *                    使"谁授权了这次强制迁移"成为聚合内可校验的事实，而不只是日志里的一句话
 */
public record Supervision(PublicId operatorId, ActorRole role, String reason, String approvalRef, Instant at) {

    public Supervision {
        operatorId = Objects.requireNonNull(operatorId, "operatorId");
        role = Objects.requireNonNull(role, "role");
        reason = Invariant.requireText(reason, ErrorCode.VALIDATION_FAILED, "受监督动作必须写明原因");
        at = Objects.requireNonNull(at, "at");
        if (approvalRef != null && approvalRef.isBlank()) {
            approvalRef = null;
        }
        if (requiresApproval(role) && approvalRef == null) {
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of(
                    role + " 执行的强制迁移必须携带审批或裁决引用");
        }
    }

    /** 当事人（买家/卖家/骑手）按自身意愿执行的动作：不需要审批引用。 */
    public static Supervision byParty(PublicId operatorId, ActorRole role, String reason, Instant at) {
        if (requiresApproval(role)) {
            throw ErrorCode.VALIDATION_FAILED.of(role + " 不是当事人，请使用带审批引用的入口");
        }
        return new Supervision(operatorId, role, reason, null, at);
    }

    /** 定时任务/回调消费等无人值守执行：以配置声明的系统执行者身份留痕。 */
    public static Supervision bySystem(PublicId systemOperatorId, String reason, String approvalRef, Instant at) {
        return new Supervision(systemOperatorId, ActorRole.FINANCE_OPERATOR, reason, approvalRef, at);
    }

    public boolean executedByAdmin() {
        return role.administrative();
    }

    public boolean hasApproval(String reference) {
        return approvalRef != null && approvalRef.equals(reference);
    }

    private static boolean requiresApproval(ActorRole role) {
        return role == ActorRole.SCHOOL_ADMIN || role == ActorRole.PLATFORM_ADMIN
                || role == ActorRole.FINANCE_OPERATOR || role == ActorRole.MODERATOR;
    }
}
