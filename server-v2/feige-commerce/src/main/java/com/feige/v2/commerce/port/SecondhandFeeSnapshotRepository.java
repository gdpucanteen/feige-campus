package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/** Tenant-scoped immutable fee facts for secondhand orders. */
public interface SecondhandFeeSnapshotRepository {
    boolean insert(SecondhandFeeSnapshot snapshot);
    Optional<SecondhandFeeSnapshot> find(long tenantId, PublicId orderId);

    /**
     * 按新价重算后覆盖已冻结的费用快照（卖家降价专用）。
     *
     * <p>快照本应"创建即冻结"，但降价发生在付款前（订单聚合只允许 UNPAID 态 reprice），
     * 此时还没有任何资金按旧快照流出——若不重算，后续放款会按旧价的卖家净额比例切款，
     * 卖家少收、平台多截留。按 (tenantId, orderId) 定位行整行覆盖；不存在返回 false。
     */
    boolean update(SecondhandFeeSnapshot snapshot);

    /**
     * 管理端佣金对账列表（V2 PM 审查 C 新增）：按租户拉全部费用快照，倒序（最新订单在前）。
     *
     * <p>游标 = 上一页最后一行的 orderId（UUIDv7 字节序即时间序，与 C 端倒序键集翻页同口径）。
     * 本方法只读：费用事实只能由下单/降价写路径产生，管理端不提供改写。
     */
    CursorPage<SecondhandFeeSnapshot> listForAdmin(long tenantId, PublicId cursor, int limit);

    /**
     * 管理端佣金对账汇总（V2 PM 审查 C 新增）：按租户合计平台收入。
     *
     * <p>与 {@link #listForAdmin} 同租户谓词；不做时间窗过滤（运维对账默认看全部，
     * 时间窗切片由前端拉完列表后本地汇总，避免在此处引入又一个缓存口径）。
     * 返回 0L 表示该租户从未产生费用快照（费率默认 0 时不下快照）。
     */
    long sumPlatformRevenueMinor(long tenantId);
}
