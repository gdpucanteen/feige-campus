package com.feige.service.domain.errand.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;

/**
 * 骑手余额流水服务（errand 限界上下文）
 * 对外暴露余额流水的写入与分页查询能力，供其他限界上下文（如 payment）通过服务调用，
 * 避免跨上下文直接访问 RiderBalanceRecordMapper。
 */
public interface RiderBalanceRecordService {

    /**
     * 保存一条余额流水记录
     */
    void save(RiderBalanceRecord record);

    /**
     * 按用户分页查询余额流水（按创建时间倒序）
     */
    Page<RiderBalanceRecord> pageByUser(int page, int pageSize, String userId);

    /** Sum of positive ledger entries for the user, independent of page size. */
    java.math.BigDecimal sumIncomeByUser(String userId);

    /**
     * 该订单是否已有接单收入流水（change_type=1）——骑手收入结算幂等判据（P0 修复），
     * 与 uk_rider_income_order(order_id, change_type) 唯一索引构成双防线。
     */
    boolean existsIncomeByOrderId(String orderId);
}
