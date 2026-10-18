package com.feige.v2.commerce.port;

import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.kernel.id.PublicId;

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
}
