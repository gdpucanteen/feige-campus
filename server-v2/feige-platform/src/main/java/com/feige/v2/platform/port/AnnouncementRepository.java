package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.Announcement;

/**
 * {@code announcement} 仓储端口（V7）。
 *
 * <p>列对应：{@code id / tenant_id / title / body_ciphertext / audience(ALL/VERIFIED_ONLY) /
 * state(DRAFT/PUBLISHED/EXPIRED/WITHDRAWN) /
 * publish_at / expire_at / policy_version / created_by / version / created_at}。
 * 公告发布必须固化 {@code policy_version}，策略变更后旧公告要能被识别并重算可见性。
 */
public interface AnnouncementRepository {

    boolean insert(Announcement announcement);

    Optional<Announcement> findById(PublicId id);

    boolean update(Announcement announcement, long expectedVersion);

    /**
     * 当前时刻可展示的公告：state=PUBLISHED 且 publish_at ≤ now 且 expire_at 未过；
     * {@code verifiedViewer=false} 时只出 ALL，已认证读者/管理员才包含 VERIFIED_ONLY。
     */
    CursorPage<Announcement> listLive(long tenantId, Instant now, boolean verifiedViewer, PublicId cursor,
                                      int limit);

    CursorPage<Announcement> listByState(long tenantId, String state, PublicId cursor, int limit);

    /** 到期任务用：需要转 EXPIRED 的公告。 */
    java.util.List<Announcement> findExpired(Instant now, int limit);
}
