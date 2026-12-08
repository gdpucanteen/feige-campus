package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy;
import com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/** SOFT_DELETE 策略的独立四眼审批。仅绑定当前学校当前策略修订。 */
public final class SecondhandLegacyPolicyApprovalService {

    private static final Duration REQUEST_TTL = Duration.ofDays(30);
    private static final Duration APPROVAL_TTL = Duration.ofDays(90);
    private static final int MAX_PAGE_SIZE = 100;

    private final SecondhandLegacyPolicyApprovalRepository approvals;
    private final SecondhandLegacyNoticePolicyService policies;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;

    public SecondhandLegacyPolicyApprovalService(SecondhandLegacyPolicyApprovalRepository approvals,
                                                SecondhandLegacyNoticePolicyService policies,
                                                UnitOfWork unitOfWork, TimeProvider time) {
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.policies = Objects.requireNonNull(policies, "policies");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
    }

    public SecondhandLegacyPolicyApprovalRepository.Approval request(ActiveTenant requester, long expectedRevision,
                                                                     String reason, String idempotencyKey) {
        Objects.requireNonNull(requester, "requester");
        String safeReason = requireReason(reason, 200);
        if (idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9_-]{8,64}")) {
            throw ErrorCode.VALIDATION_FAILED.of("审批申请必须携带合法的 Idempotency-Key");
        }
        String keyHash = sha256(idempotencyKey);
        String fingerprint = sha256(expectedRevision + "\n" + safeReason);
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            var current = policiesRepositorySnapshot(requester.tenantId());
            var replay = approvals.findByIdempotency(requester.tenantId(), requester.actorId(), keyHash);
            if (replay.isPresent()) {
                if (!replay.get().requestFingerprint().equals(fingerprint)) {
                    throw ErrorCode.CONFLICT.of("同一 Idempotency-Key 不能用于不同的审批申请内容");
                }
                return replay.get();
            }
            if (current.isEmpty() || current.get().revision() != expectedRevision
                    || !current.get().policy().enabled()
                    || current.get().policy().overdueAction()
                    != SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE) {
                throw ErrorCode.CONFLICT.of("只有当前已保存且启用的 SOFT_DELETE 策略修订可以申请审批");
            }
            if (approvals.hasPending(requester.tenantId(), expectedRevision, now)) {
                throw ErrorCode.CONFLICT.of("该策略修订已有未过期的待审批申请");
            }
            return approvals.insert(new SecondhandLegacyPolicyApprovalRepository.Approval(PublicId.random(),
                    requester.tenantId(), expectedRevision, requester.actorId(), safeReason, keyHash, fingerprint, now,
                    now.plus(REQUEST_TTL), SecondhandLegacyPolicyApprovalRepository.State.PENDING,
                    null, null, null, null, 0));
        });
    }

    private java.util.Optional<com.feige.v2.commerce.port.SecondhandLegacyNoticePolicyRepository.Snapshot>
            policiesRepositorySnapshot(long tenantId) {
        return policies.lockForApprovalRequest(tenantId);
    }

    public SecondhandLegacyPolicyApprovalRepository.Approval decide(ActiveTenant reviewer, PublicId approvalId,
                                                                    SecondhandLegacyPolicyApprovalRepository.Decision decision,
                                                                    String reason, String idempotencyKey) {
        Objects.requireNonNull(reviewer, "reviewer");
        Objects.requireNonNull(approvalId, "approvalId");
        Objects.requireNonNull(decision, "decision");
        String safeReason = requireReason(reason, 500);
        if (idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9_-]{8,64}")) {
            throw ErrorCode.VALIDATION_FAILED.of("审批决定必须携带合法的 Idempotency-Key");
        }
        String keyHash = sha256(idempotencyKey);
        String fingerprint = sha256(approvalId.value() + "\n" + decision.name() + "\n" + safeReason);
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            var current = approvals.findForUpdate(reviewer.tenantId(), approvalId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("审批申请不存在或不属于当前学校"));
            if (current.requestedBy().equals(reviewer.actorId())) {
                throw ErrorCode.ACCESS_DENIED.of("申请人不能审批自己的匿名内容保留策略");
            }
            var replay = approvals.findByDecisionIdempotency(reviewer.tenantId(), reviewer.actorId(), keyHash);
            if (replay.isPresent()) {
                if (replay.get().approvalId().equals(approvalId)
                        && replay.get().fingerprint().equals(fingerprint)) {
                    return current;
                }
                throw ErrorCode.CONFLICT.of("同一 Idempotency-Key 不能用于不同的审批决定");
            }
            if (current.state() != SecondhandLegacyPolicyApprovalRepository.State.PENDING
                    || !now.isBefore(current.expiresAt())) {
                throw ErrorCode.CONFLICT.of("审批申请已处理或已过期");
            }
            Instant validUntil = null;
            if (decision == SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE) {
                var policy = policies.versioned(reviewer.tenantId());
                if (!policy.configured() || policy.revision() != current.policyRevision()
                        || !policy.policy().enabled()
                        || policy.policy().overdueAction()
                        != SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE) {
                    throw ErrorCode.CONFLICT.of("策略已变更或停用，请基于当前策略重新申请审批");
                }
                validUntil = now.plus(APPROVAL_TTL);
            }
            if (!approvals.decideIdempotently(reviewer.tenantId(), approvalId, current.version(), reviewer.actorId(),
                    decision, safeReason, now, validUntil, keyHash, fingerprint)) {
                var concurrentReplay = approvals.findByDecisionIdempotency(reviewer.tenantId(), reviewer.actorId(), keyHash);
                if (concurrentReplay.isPresent() && concurrentReplay.get().approvalId().equals(approvalId)
                        && concurrentReplay.get().fingerprint().equals(fingerprint)) {
                    return approvals.find(reviewer.tenantId(), approvalId)
                            .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("幂等审批结果无法读取"));
                }
                if (concurrentReplay.isPresent()) {
                    throw ErrorCode.CONFLICT.of("同一 Idempotency-Key 不能用于不同的审批决定");
                }
                throw ErrorCode.CONFLICT.of("审批申请已被并发处理或已过期");
            }
            return approvals.find(reviewer.tenantId(), approvalId)
                    .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("审批事实写入后无法读取"));
        });
    }

    public CursorPage<SecondhandLegacyPolicyApprovalRepository.Approval> page(
            long tenantId, SecondhandLegacyPolicyApprovalRepository.State state, PublicId cursor, int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~100");
        return approvals.page(tenantId, state, cursor, limit, time.now());
    }

    private static String requireReason(String reason, int maxLength) {
        String value = reason == null ? "" : reason.trim();
        if (value.length() < 4 || value.length() > maxLength) {
            throw ErrorCode.VALIDATION_FAILED.of("操作理由长度必须在 4~" + maxLength + " 个字符之间");
        }
        return value;
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
