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

    Optional<ErrandLocationTrack> find(long tenantId, PublicId orderId);

    /** 保留到期扫描：仍持有坐标且到期时间早于阈值的轨迹（清理任务逐条匿名化）。 */
    CursorPage<ErrandLocationTrack> findExpiredBefore(Instant threshold, String cursor, int limit);

    /** 过期检测扫描：ACTIVE 且末点时间早于阈值的轨迹（供 STALE 标记）。 */
    CursorPage<ErrandLocationTrack> findStaleBefore(Instant lastReportBefore, String cursor, int limit);

    /** 供清理任务使用的坐标擦除（匿名化）。 */
    boolean eraseCoordinates(long tenantId, PublicId orderId, long expectVersion);
}
