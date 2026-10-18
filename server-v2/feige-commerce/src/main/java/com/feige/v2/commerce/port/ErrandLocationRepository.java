package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandLocationTrack;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 定位轨迹仓储端口。一个订单一条轨迹（PK order_id）；写入走 CAS（version），
 * 同一 provider event 的重复上报由应用层幂等键先行吸收。
 */
public interface ErrandLocationRepository {

    boolean insert(ErrandLocationTrack track);

    /** CAS：末点/状态随 version 推进；影响行数为 0 表示并发上报冲突，调用方重读后重放。 */
    boolean compareAndSet(ErrandLocationTrack next, long expectVersion);

    /**
     * 中转交接：把轨迹行的 {@code rider_id} 改挂到承接骑手（CAS 按 version）。
     *
     * <p>只动 rider_id/version/updated_at，同意事实、首末点与保留期全部保留——轨迹是订单的履约事实。
     * 影响行数为 0 表示并发上报冲突，调用方重读后重放。
     */
    boolean transferRider(ErrandLocationTrack next, long expectVersion);

    Optional<ErrandLocationTrack> find(long tenantId, PublicId orderId);

    /** 保留到期扫描：仍持有坐标且到期时间早于阈值的轨迹（清理任务逐条匿名化）。 */
    CursorPage<ErrandLocationTrack> findExpiredBefore(Instant threshold, String cursor, int limit);

    /** 过期检测扫描：ACTIVE 且末点时间早于阈值的轨迹（供 STALE 标记）。 */
    CursorPage<ErrandLocationTrack> findStaleBefore(Instant lastReportBefore, String cursor, int limit);

    /** 供清理任务使用的坐标擦除（匿名化）。 */
    boolean eraseCoordinates(long tenantId, PublicId orderId, long expectVersion);

    /**
     * 整行删除（骑手放弃接单时调用，P2-31）。
     *
     * <p>为什么不是 {@link #eraseCoordinates}：本表 PK 是 {@code order_id}，而
     * {@code ErrandLocationService#persistConsent} 用"行已存在"作为"同意已登记"的判据。
     * 骑手放弃接单后订单回到 {@code PAID} 池，下一位骑手接单时若这一行还在，它的同意与首点会被
     * 那道短路判据**整段跳过**——轨迹行会继续挂在已经离开的骑手名下（{@code rider_id} 是旧值），
     * "骑手同意并在哪里同意"这一事实就记错了人。所以这里删行而不是擦坐标。
     *
     * <p>删的只有这一条履约的定位事实（同意 + 首末点 + 异常标记），没有第二张点表会留下孤儿行。
     * 隐私口径上这也是更保守的一侧：一位不再承担该订单的骑手，其坐标没有继续留存的理由。
     */
    boolean deleteByOrder(long tenantId, PublicId orderId);
}
