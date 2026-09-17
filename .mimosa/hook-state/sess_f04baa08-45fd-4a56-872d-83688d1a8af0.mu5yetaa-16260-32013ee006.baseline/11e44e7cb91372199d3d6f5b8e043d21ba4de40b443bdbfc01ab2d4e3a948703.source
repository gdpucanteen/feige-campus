package com.feige.service.domain.payment.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.payment.entity.PaymentCompensation;

import java.math.BigDecimal;
import java.util.List;

/**
 * 资金补偿服务接口 — P1-T1.3/T1.6/T1.7
 * 充值入账失败/二手放款失败/赞赏结算失败的补偿队列
 */
public interface PaymentCompensationService extends IService<PaymentCompensation> {

    /**
     * 记入补偿表
     * @param orderNum 订单号
     * @param userId 用户ID
     * @param amount 金额
     * @param compType 补偿类型: RECHARGE / ESCROW_RELEASE / ADMIRE_SETTLE
     * @param relatedId 关联业务ID
     * @param failReason 失败原因
     */
    void recordCompensation(String orderNum, String userId, BigDecimal amount,
                            String compType, String relatedId, String failReason);

    /**
     * 查询待补偿记录
     */
    List<PaymentCompensation> findPending(int limit);

    /**
     * 标记已补偿
     */
    void markCompensated(Long id);

    /**
     * 增加重试计数
     */
    void incrementRetryCount(Long id);
}
