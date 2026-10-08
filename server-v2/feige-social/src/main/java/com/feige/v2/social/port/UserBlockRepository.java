package com.feige.v2.social.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.UserBlock;

/**
 * 用户拉黑关系仓储端口（V55）。
 *
 * <p>幂等与方向语义：{@code (tenant, blocker, blocked)} 唯一，重复插入是幂等空操作；
 * {@code existsDirection} 供发送守卫区分"你拉黑了对方"与"对方拉黑了你"两种文案。
 */
public interface UserBlockRepository {

    /** @return false = 关系已存在（幂等重放，不产生新行） */
    boolean insertIfNew(UserBlock block);

    /** blocker → blocked 方向是否存在拉黑。 */
    boolean existsDirection(long tenantId, PublicId blockerId, PublicId blockedId);

    /** blocker → blocked 方向的拉黑关系（幂等拉黑返回既有行用）。 */
    Optional<UserBlock> findDirection(long tenantId, PublicId blockerId, PublicId blockedId);

    /** @return true = 确实删除了一行；false = 关系本就不存在（幂等） */
    boolean delete(long tenantId, PublicId blockerId, PublicId blockedId);

    /** 我拉黑的人（cursor = 上一页最后一条的 ID，ID 倒序）。 */
    CursorPage<UserBlock> listByBlocker(long tenantId, PublicId blockerId, String cursor, int limit);
}
