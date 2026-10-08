package com.feige.v2.social.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.UserRestrict;

/**
 * 用户限制关系仓储端口（V68，与 {@link UserBlockRepository} 同构）。
 *
 * <p>幂等与方向语义：{@code (tenant, restrictor, restricted)} 唯一，重复插入是幂等空操作。
 */
public interface UserRestrictRepository {

    /** @return false = 关系已存在（幂等重放，不产生新行） */
    boolean insertIfNew(UserRestrict restrict);

    /** restrictor → restricted 方向是否存在限制。 */
    boolean existsDirection(long tenantId, PublicId restrictorId, PublicId restrictedId);

    /** restrictor → restricted 方向的限制关系（幂等限制返回既有行用）。 */
    Optional<UserRestrict> findDirection(long tenantId, PublicId restrictorId, PublicId restrictedId);

    /** @return true = 确实删除了一行；false = 关系本就不存在（幂等） */
    boolean delete(long tenantId, PublicId restrictorId, PublicId restrictedId);

    /** 我限制的人（cursor = 上一页最后一条的 ID，ID 倒序）。 */
    CursorPage<UserRestrict> listByRestrictor(long tenantId, PublicId restrictorId, String cursor, int limit);

    /**
     * 我限制的人的全量 ID 集（会话列表过滤用）：限制清单在产品语义上是短清单（人工逐个限制），
     * 与 {@link UserBlockRepository} 的守卫查询同一量级，直接整集返回。
     */
    java.util.Set<PublicId> restrictedIdsOf(long tenantId, PublicId restrictorId);
}
