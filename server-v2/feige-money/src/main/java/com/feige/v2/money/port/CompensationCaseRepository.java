package com.feige.v2.money.port;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.domain.reconciliation.CompensationCase;
import com.feige.v2.money.domain.reconciliation.CompensationKind;

/**
 * 补偿工单仓储。差异检出与工单打开必须幂等（{@code dedupeKey} 唯一索引），
 * 否则每日重跑对账会刷出成千上万张重复工单，人工处理通道会被堵死。
 */
public interface CompensationCaseRepository {

    /**
     * 幂等开单：同 {@code dedupeKey} 已存在时返回既有工单，且不会覆盖其状态。
     * 调用方据此决定是否需要再发一次补偿事件（重复投递事件会淹没人工队列）。
     */
    OpenResult openIfAbsent(CompensationCase caseToOpen);

    Optional<CompensationCase> findById(PublicId caseId);

    default CompensationCase requireById(PublicId caseId) {
        return findById(caseId).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("补偿工单不存在: " + caseId));
    }

    Optional<CompensationCase> findByDedupeKey(CompensationKind kind, PublicId subjectId);

    List<CompensationCase> findBySubject(CompensationKind kind, PublicId subjectId);

    List<CompensationCase> findOpenByTenant(long tenantId, int limit);

    /**
     * 管理端工单分页（租户收窄、状态可选、ID 倒序 keyset）。
     * 默认空实现留给无分页语义的内存替身。
     */
    default com.feige.v2.kernel.pagination.CursorPage<CompensationCase> findPageByTenant(
            long tenantId, java.util.Set<CompensationCase.State> states, String cursor, int limit) {
        return com.feige.v2.kernel.pagination.CursorPage.empty();
    }

    /**
     * 条件更新（version CAS）：工单裁决必须基于读到的版本，防止两个管理员同时结单。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code OPTIMISTIC_LOCK_CONFLICT}
     */
    CompensationCase save(CompensationCase caseToUpdate, long expectedVersion);

    /** 开单结果：{@code createdThisCall == false} 表示同键工单早已存在。 */
    record OpenResult(CompensationCase compensationCase, boolean createdThisCall) {

        public OpenResult {
            Objects.requireNonNull(compensationCase, "compensationCase");
        }

        public PublicId caseId() {
            return compensationCase.caseId();
        }
    }
}
