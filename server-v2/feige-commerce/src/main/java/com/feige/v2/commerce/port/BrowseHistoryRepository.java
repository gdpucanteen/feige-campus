package com.feige.v2.commerce.port;

import java.time.Instant;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 浏览足迹仓储端口（V117）。
 *
 * <p>upsert：(user_id, listing_id) 唯一约束兜底。首次访问 first_at=last_at=now；
 * 再次访问只推进 last_at。列表按 last_at 倒序。
 */
public interface BrowseHistoryRepository {

    /** 记录一次浏览：首次插入，再次推进 last_at。 */
    void record(long tenantId, PublicId userId, PublicId listingId, Instant now);

    /** 我的足迹分页（按 last_at 倒序，每行一个 listing）。 */
    CursorPage<Record> pageByUser(PublicId userId, long tenantId, String cursor, int limit);

    /** 清空当前用户的全部足迹。 */
    int clearAll(PublicId userId, long tenantId);

    /**
     * 删除当前用户的单条足迹（按 listingId）。
     *
     * @return 是否确有行被删；幂等：行不存在返回 false（接口层同样以 204 收敛）
     */
    boolean remove(long tenantId, PublicId userId, PublicId listingId);

    /** 足迹行投影。 */
    record Record(PublicId id, PublicId listingId, Instant firstAt, Instant lastAt) {
    }
}
