package com.feige.v2.platform.operation;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 管理端审批单聚合：申请 → 复核（单人/双人）→ 单次执行。
 *
 * <p><b>它解决的缺陷</b>：此前订单强操作只校验 {@code approvalId != null}，任意随机 UUID 都能
 * 通过"二次确认"，{@code operation_audit.approval_ref} 抄下的也只是这串 UUID。审批不是一格
 * 必填文本：它必须能回答"谁申请、针对哪一单、批了多少钱、谁复核、还剩几票、有没有被用过"。
 *
 * <p>三条不可让渡的规则：
 * <ol>
 *   <li><b>申请人不得复核自己的单</b>；双人复核时两位复核人必须不同（唯一键兜底）。</li>
 *   <li><b>执行时审批单必须仍处于 APPROVED 且版本未被改动</b>，执行动作按 CAS 把状态推进到
 *       EXECUTED，与业务动作同一事务——动作失败回滚，审批单不被烧掉；并发执行只有一笔能落下。</li>
 *   <li><b>动作、目标、金额三格必须与申请时逐字相同</b>。批了 ¥1000 的退款不能拿去执行 ¥5000，
 *       批了二手订单 A 的不能落到订单 B。</li>
 * </ol>
 */
public record ApprovalRequest(PublicId id, long tenantId, String action, String targetType, PublicId targetId,
                              Long amountMinor, String currency, String reason, int requiredApprovals,
                              int approvedCount, State state, PublicId requestedBy, String requestedRole,
                              Instant requestedAt, Instant expiresAt, Instant executedAt, PublicId executedBy,
                              long version) {

    public static final int MAX_ACTION_LENGTH = 64;
    public static final int MAX_TARGET_TYPE_LENGTH = 64;
    public static final int MAX_REASON_LENGTH = 500;
    public static final int MAX_COMMENT_LENGTH = 500;
    /** 审批单有效期：足够跨一次交接班，又不会让一张旧单在半年后被翻出来执行。 */
    public static final Duration TTL = Duration.ofHours(24);
    /** 双人复核门槛：¥1000 及以上（最小货币单位 100000 分）。改这里必须同步 V129 注释与契约描述。 */
    public static final long DUAL_APPROVAL_THRESHOLD_MINOR = 100_000L;

    public enum State {
        /** 待复核 */
        PENDING,
        /** 复核通过，等待执行（单次使用） */
        APPROVED,
        /** 任一复核人驳回 */
        REJECTED,
        /** 已被一次业务动作消费 */
        EXECUTED,
        /** 超过有效期未执行 */
        EXPIRED
    }

    public enum Decision {
        APPROVE, REJECT
    }

    public ApprovalRequest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(targetType, "targetType");
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(requestedBy, "requestedBy");
        Objects.requireNonNull(requestedRole, "requestedRole");
        Objects.requireNonNull(requestedAt, "requestedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }

    /** 金额分级：无金额或低于门槛 → 1 票；达到门槛 → 2 票。 */
    public static int requiredApprovals(Long amountMinor) {
        return requiredApprovals(amountMinor, DUAL_APPROVAL_THRESHOLD_MINOR);
    }

    /**
     * 门槛可配分级（money.dualApprovalThresholdMinor 热读）：thresholdMinor 为创建时生效的门槛（分），
     * 0=任何带金额的单都需双人复核；分级创建时定格，调门槛不回改在途单。
     */
    public static int requiredApprovals(Long amountMinor, long thresholdMinor) {
        return amountMinor != null && amountMinor >= thresholdMinor ? 2 : 1;
    }

    /**
     * 新建申请。金额与币种必须成对出现：{@code amountMinor=null} 表示该动作不涉及资金
     * （如强制关闭未成交订单），此时带币种只会让执行侧的对账多一格无意义差异。
     */
    public static ApprovalRequest request(PublicId id, long tenantId, String action, String targetType,
                                          PublicId targetId, Long amountMinor, String currency, String reason,
                                          PublicId requestedBy, String requestedRole, Instant now) {
        return request(id, tenantId, action, targetType, targetId, amountMinor, currency, reason,
                requestedBy, requestedRole, now, DUAL_APPROVAL_THRESHOLD_MINOR);
    }

    /**
     * 同上（门槛可配版本）：thresholdMinor 为本次创建时生效的双人复核金额门槛（分），
     * 由调用方热读 forum_setting 下发；分级在创建时定格进审批单。
     */
    public static ApprovalRequest request(PublicId id, long tenantId, String action, String targetType,
                                          PublicId targetId, Long amountMinor, String currency, String reason,
                                          PublicId requestedBy, String requestedRole, Instant now,
                                          long thresholdMinor) {
        Objects.requireNonNull(now, "now");
        requireText(action, MAX_ACTION_LENGTH, "审批动作码");
        requireText(targetType, MAX_TARGET_TYPE_LENGTH, "审批目标类型");
        requireText(requestedRole, 32, "申请人角色");
        String normalizedReason = requireText(reason, MAX_REASON_LENGTH, "申请理由");
        Long normalizedAmount = null;
        String normalizedCurrency = null;
        if (amountMinor != null) {
            if (amountMinor <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("审批金额必须为正（最小货币单位分）");
            }
            String candidate = currency == null || currency.isBlank() ? Money.CNY : currency.trim();
            try {
                normalizedCurrency = Money.ofMinor(amountMinor, candidate).currency();
            } catch (IllegalArgumentException invalid) {
                throw ErrorCode.VALIDATION_FAILED.of("审批金额币种不合法: " + currency, invalid);
            }
            normalizedAmount = amountMinor;
        }
        return new ApprovalRequest(id, tenantId, action.trim(), targetType.trim(), targetId,
                normalizedAmount, normalizedCurrency, normalizedReason,
                requiredApprovals(normalizedAmount, thresholdMinor), 0,
                State.PENDING, requestedBy, requestedRole, now, now.plus(TTL), null, null, 0L);
    }

    public boolean expired(Instant now) {
        return (state == State.PENDING || state == State.APPROVED) && !now.isBefore(expiresAt);
    }

    /**
     * 复核一票。申请人自审、过期单、非 PENDING 单一律拒绝；APPROVE 到票即 APPROVED，
     * 任一 REJECT 立即终结（不需要等另一人再表态）。
     */
    public ApprovalRequest decide(Decision decision, PublicId actorId, Instant now) {
        Objects.requireNonNull(decision, "decision");
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(now, "now");
        if (expired(now) || state == State.EXPIRED) {
            throw ErrorCode.CONFLICT.of("审批单已过期（有效期至 " + expiresAt + "），请重新发起申请");
        }
        if (state != State.PENDING) {
            throw ErrorCode.CONFLICT.of("审批单当前状态为 " + state + "，不可再复核");
        }
        if (requestedBy.equals(actorId)) {
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of(
                    "申请人不得复核自己的审批单（四眼原则），请由其他管理员复核");
        }
        if (decision == Decision.REJECT) {
            return with(approvedCount, State.REJECTED, executedAt, executedBy, version + 1);
        }
        int nextCount = approvedCount + 1;
        State nextState = nextCount >= requiredApprovals ? State.APPROVED : State.PENDING;
        return with(nextCount, nextState, executedAt, executedBy, version + 1);
    }

    /** 执行前校验：动作码、目标、金额必须与申请逐字一致。 */
    public void requireMatches(String expectedAction, String expectedTargetType, PublicId expectedTargetId,
                               Long expectedAmountMinor, String expectedCurrency) {
        if (!action.equals(expectedAction)) {
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of(
                    "审批单动作码为 " + action + "，与本次执行的 " + expectedAction + " 不一致");
        }
        if (!targetType.equals(expectedTargetType) || !targetId.equals(expectedTargetId)) {
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of(
                    "审批单指向 " + targetType + ":" + targetId.value() + "，与本次操作目标不一致");
        }
        String requiredCurrency = expectedAmountMinor == null ? null
                : (expectedCurrency == null || expectedCurrency.isBlank() ? Money.CNY : expectedCurrency.trim());
        if (!Objects.equals(amountMinor, expectedAmountMinor)
                || !Objects.equals(currency, requiredCurrency)) {
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of("审批单金额 "
                    + (amountMinor == null ? "未设置" : amountMinor + " " + currency)
                    + "，与本次操作的 " + (expectedAmountMinor == null ? "无金额" : expectedAmountMinor) + " 不一致");
        }
    }

    /** 执行前状态校验：只有 APPROVED 且未过期的单可用。 */
    public void requireExecutable(Instant now) {
        if (expired(now) || state == State.EXPIRED) {
            throw ErrorCode.CONFLICT.of("审批单已过期（有效期至 " + expiresAt + "），请重新发起申请");
        }
        if (state != State.APPROVED) {
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of("审批单当前状态为 " + state
                    + "，尚未通过复核或已被使用");
        }
    }

    /** 标记已执行（单次使用）；调用方必须与业务动作同事务，动作失败时整体回滚。 */
    public ApprovalRequest executed(PublicId actorId, Instant now) {
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(now, "now");
        requireExecutable(now);
        return with(approvedCount, State.EXECUTED, now, actorId, version + 1);
    }

    /** 读路径惰性收敛：到期的待复核/已通过单落成 EXPIRED。 */
    public ApprovalRequest expire(Instant now) {
        Objects.requireNonNull(now, "now");
        if (!expired(now)) {
            return this;
        }
        return with(approvedCount, State.EXPIRED, executedAt, executedBy, version + 1);
    }

    private ApprovalRequest with(int nextApprovedCount, State nextState, Instant nextExecutedAt,
                                 PublicId nextExecutedBy, long nextVersion) {
        return new ApprovalRequest(id, tenantId, action, targetType, targetId, amountMinor, currency, reason,
                requiredApprovals, nextApprovedCount, nextState, requestedBy, requestedRole, requestedAt,
                expiresAt, nextExecutedAt, nextExecutedBy, nextVersion);
    }

    private static String requireText(String value, int maxLength, String label) {
        if (value == null || value.trim().isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of(label + "不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw ErrorCode.VALIDATION_FAILED.of(label + "最长 " + maxLength + " 字符");
        }
        return trimmed;
    }
}
