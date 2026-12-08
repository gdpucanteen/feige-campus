package com.feige.v2.platform.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.FeedbackTicket;

/**
 * {@code feedback_ticket} 仓储端口（V7；V36 补 reply_ciphertext / replied_at / idempotency_key）。
 *
 * <p>列对应：{@code id / tenant_id / account_id / kind / detail_ciphertext / contact_ciphertext /
 * reply_ciphertext / replied_at / state(OPEN/HANDLING/CLOSED) / handler_id / created_at / closed_at /
 * version}。联系方式是密文列，只有显式的处理动作可以读取，列表接口不得回传。
 */
public interface FeedbackTicketRepository {

    boolean insert(FeedbackTicket ticket);

    /**
     * 幂等提交：{@code idempotencyKey}（已按操作者 + 动作收窄的最终键串）落在
     * {@code uk_feedback_idem (tenant_id, account_id, idempotency_key)} 上。
     *
     * @return 空表示本次真正写入；非空是<b>同键的既有工单</b>（重放），调用方必须返回它而不是新建。
     *         {@code idempotencyKey} 为 null 表示调用方没有幂等诉求，退化为普通写入。
     */
    java.util.Optional<FeedbackTicket> insertIdempotent(FeedbackTicket ticket, String idempotencyKey);

    Optional<FeedbackTicket> findById(PublicId id);

    default Optional<FeedbackTicket> findByIdInTenant(long tenantId, PublicId id) {
        return findById(id).filter(ticket -> ticket.tenantId() == tenantId);
    }

    default Optional<FeedbackTicket> findByIdInTenantForUpdate(long tenantId, PublicId id) {
        return findByIdForUpdate(tenantId, id);
    }

    /**
     * 按主键读取并锁定工单，调用方必须处于事务内。用于与结案更新共享工单行锁。
     */
    Optional<FeedbackTicket> findByIdForUpdate(long tenantId, PublicId id);

    boolean update(FeedbackTicket ticket, long expectedVersion);

    CursorPage<FeedbackTicket> listByState(long tenantId, String state, PublicId cursor, int limit);

    CursorPage<FeedbackTicket> listMine(PublicId accountId, PublicId cursor, int limit);
}
