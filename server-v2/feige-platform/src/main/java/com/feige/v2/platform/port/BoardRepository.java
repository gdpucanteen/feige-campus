package com.feige.v2.platform.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.Board;

/**
 * {@code board} 仓储端口（V7，TENANT_OWNED）。
 *
 * <p>唯一键 {@code uk_board_code (tenant_id, code)} 决定了"同名板块"的判重口径：
 * 冲突必须以 {@code CONFLICT} 浮出，而不是被实现吞成 boolean 之外的第三种沉默。
 */
public interface BoardRepository {

    /** @return false 表示同租户下 code 已存在（唯一键竞争失败）。 */
    boolean insert(Board board);

    /**
     * 编辑板块（V157）：按 {@code version} 做乐观锁，列集只写 name/description/verified_only/
     * sort_order/active 与 {@code version+1}；返回 false 表示版本已过期（0 行受影响）。
     */
    boolean update(Board board, long expectedVersion);

    Optional<Board> findById(PublicId id);

    Optional<Board> findByCode(long tenantId, String code);

    /**
     * 用户侧板块列表：租户内 {@code active=1} 的板块（INACTIVE 板块不进客户端导航），
     * 按 ID 升序游标翻页，与全域游标分页同口径。
     */
    CursorPage<Board> listActive(long tenantId, PublicId cursor, int limit);
}
