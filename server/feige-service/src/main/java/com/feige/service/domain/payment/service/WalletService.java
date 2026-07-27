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

    /**
     * 管理员调整余额（需ADMIN权限，通过Controller层@PreAuthorize控制）
     */
    void adjustBalance(String userId, BigDecimal amount, String description, String operatorId);

    /**
     * 2.2修复: 内部余额入账（无ADMIN权限要求，供支付回调等系统内部调用使用）
     * 与adjustBalance的区别: changeType=5(充值入账)而非4(管理员调整)，日志标记为系统操作
     */
    void addBalanceInternal(String userId, BigDecimal amount, String description, String source);

    /**
     * 任务#19: 骑手收益排行榜
     */
    com.baomidou.mybatisplus.extension.plugins.pagination.Page<com.feige.service.domain.errand.entity.ErrandRider> getProfitRanking(Integer schoolId, int page, int pageSize);
}
