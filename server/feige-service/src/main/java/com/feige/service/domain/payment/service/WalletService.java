package com.feige.service.domain.payment.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;

import java.math.BigDecimal;

/**
 * 钱包Service接口 — 骑手余额/提现管理
 */
public interface WalletService {

    /**
     * 获取骑手余额
     */
    BigDecimal getBalance(String userId);

    /**
     * 接单收入（订单完成时调用）
     */
    void addIncome(String userId, String orderId, BigDecimal amount, String description);

    /**
     * 提现申请
     */
    RiderBalanceRecord withdraw(String userId, BigDecimal amount, String description);

    /**
     * 余额流水列表
     */
    Page<RiderBalanceRecord> pageRecords(int page, int pageSize, String userId);

    /** Total positive ledger income for the user. */
    BigDecimal getIncomeTotal(String userId);

    /**
     * 管理员调整余额（需ADMIN权限，通过Controller层@PreAuthorize控制）
     */
    void adjustBalance(String userId, BigDecimal amount, String description, String operatorId);

    /**
     * P1-T1.5: 内部余额入账（写入用户通用钱包，不再寄生骑手表）
     * 供支付回调/二手放款/赞赏结算等系统内部调用使用
     * @param source 来源标记: SYSTEM_PAY_CALLBACK/SECONDHAND_ESCROW/ADMIRE_SETTLE
     */
    void addBalanceInternal(String userId, BigDecimal amount, String description, String source);

    /**
     * P1-T1.4: 骑手余额退回（写入骑手余额表，用于提现失败回滚）
     * 与 addBalanceInternal 的区别: 此方法写入 ErrandRider.balance，专门用于骑手提现失败退回
     */
    void restoreRiderBalance(String userId, BigDecimal amount, String description);

    /**
     * 任务#19: 骑手收益排行榜
     */
    com.baomidou.mybatisplus.extension.plugins.pagination.Page<com.feige.service.domain.errand.entity.ErrandRider> getProfitRanking(Integer schoolId, int page, int pageSize);
}
