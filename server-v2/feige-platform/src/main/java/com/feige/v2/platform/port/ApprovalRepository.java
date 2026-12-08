package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.ApprovalDecision;
import com.feige.v2.platform.operation.ApprovalRequest;

/**
 * 管理端审批单仓储（V129）。
 *
 * <p>两条必须落在 SQL 上的裁决：
 * <ol>
 *   <li>复核与执行的 {@code update} 都带 {@code version} CAS 且复核额外带 {@code state='PENDING'}；
 *       应用层"先读后写"不能替代它——两位复核人同时回车时，两边都会读到旧版本。</li>
 *   <li>表决行按 {@code (approval_id, actor_id)} 唯一键去重，重复表决返回 {@code false}，
 *       由调用方回滚整笔复核（包括刚刚加上的那一票）。</li>
 * </ol>
 */
public interface ApprovalRepository {

    /** 按租户读取：跨校审批单与不存在同形（404），不暴露"别校有这张单"。 */
    Optional<ApprovalRequest> find(long tenantId, PublicId approvalId);

    default Optional<ApprovalRequest> findForUpdate(long tenantId, PublicId approvalId) {
        throw new UnsupportedOperationException("Approval row locking is required");
    }

    record ExecutionReceipt(PublicId actor, String keyHash, String fingerprint, String json) {}
    default Optional<ExecutionReceipt> executionReceipt(long tenantId, PublicId approvalId) {
        return Optional.empty();
    }
    default void saveExecutionReceipt(long tenantId, PublicId approvalId, ExecutionReceipt receipt) {
        throw new UnsupportedOperationException("Approval receipt storage is required");
    }

    void insert(ApprovalRequest request);

    record ErrandCommitment(long orderVersion, String impactRevision, String decisionJson) {
        public boolean matches(long currentOrderVersion, String currentImpactRevision) {
            return orderVersion == currentOrderVersion
                    && java.util.Objects.equals(impactRevision, currentImpactRevision);
        }
    }

    default void insertErrandCommitment(ApprovalRequest request, ErrandCommitment commitment) {
        throw new UnsupportedOperationException("审批存储未配置跑腿承诺");
    }

    default Optional<ErrandCommitment> errandCommitment(long tenantId, PublicId approvalId) {
        return Optional.empty();
    }

    /** CAS 更新（仅 PENDING 可推进）；{@code version = expectedVersion} 命中才写。 */
    boolean update(ApprovalRequest request, long expectedVersion, Instant now);

    /**
     * 表决落一行；同单同人重复表决返回 {@code false}（唯一键），不抛异常——
     * 是否当冲突由调用方按事务边界决定。
     */
    boolean appendDecision(ApprovalDecision decision);

    List<ApprovalDecision> decisions(long tenantId, PublicId approvalId);

    /** 按申请时间倒序（id 即 UUIDv7 时间序）：新单在前，历史单向后翻。可按动作码与目标收窄。 */
    CursorPage<ApprovalRequest> page(long tenantId, ApprovalRequest.State state, String action,
                                     PublicId targetId, PublicId cursor, int limit);

    /**
     * 惰性过期：把该租户下已到期且仍为 PENDING/APPROVED 的单收敛为 EXPIRED。
     * 返回受影响行数，仅用于观测；调用方在读路径上执行。
     */
    int expireStale(long tenantId, Instant now);

    /** 执行动作时把 APPROVED 单按 CAS 推进到 EXECUTED；{@code state='APPROVED'} 是 WHERE 的一部分。 */
    boolean markExecuted(ApprovalRequest executed, long expectedVersion, Instant now);

    /**
     * 待复核存量：只数未过期的 PENDING（APPROVED 是待执行，不是待复核）。
     * 与概况卡片的 {@code pendingApprovalCount} 同一口径，侧栏角标不得比页面多。
     */
    long countPending(long tenantId, Instant now);
}
