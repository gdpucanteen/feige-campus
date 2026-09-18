package com.feige.v2.platform.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.FeedbackTicket;

/**
 * {@code feedback_ticket} 仓储端口（V7）。
 *
 * <p>列对应：{@code id / tenant_id / account_id / kind / detail_ciphertext / contact_ciphertext /
 * state(OPEN/HANDLING/CLOSED) / handler_id / created_at / closed_at / version}。
 * 联系方式是密文列，只有显式的处理动作可以读取，列表接口不得回传。
 */
public interface FeedbackTicketRepository {

    boolean insert(FeedbackTicket ticket);

    Optional<FeedbackTicket> findById(PublicId id);

    boolean update(FeedbackTicket ticket, long expectedVersion);

    CursorPage<FeedbackTicket> listByState(long tenantId, String state, PublicId cursor, int limit);

    CursorPage<FeedbackTicket> listMine(PublicId accountId, PublicId cursor, int limit);
}
