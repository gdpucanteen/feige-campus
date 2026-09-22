package com.feige.v2.platform.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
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

    Optional<Board> findById(PublicId id);

    Optional<Board> findByCode(long tenantId, String code);
}
