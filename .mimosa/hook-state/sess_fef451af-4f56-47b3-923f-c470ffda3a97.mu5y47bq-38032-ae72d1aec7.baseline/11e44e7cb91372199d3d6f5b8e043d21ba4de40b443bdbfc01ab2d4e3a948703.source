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
     * D3-07修复: 仅人工处理的补偿类型 — 不参与自动补偿重放（事件语义各异，自动执行有资金风险）。
     * <ul>
     *   <li>PAYMENT_DLX: 支付 MQ 死信落库（事件类型不定，需人工核对后处理）</li>
     *   <li>TRANSFER_RECONCILE: 提现疑似重复支出（真实双倍支出，必须人工对账）</li>
     *   <li>ESCROW_REFUND: V3-R1-2配套 — 二手托管退款渠道未受理（orderCost 与实付价差等），
     *       自动重试只会反复失败，必须人工核对价差后决定退款/放款</li>
     *   <li>VIP_REFUND_RESTORE: V8-R1修复(A-1)配套 — 退款失败回调恢复被吊销 VIP 失败
     *       （state 已被并发变更），恢复目标态依赖现场数据，必须人工核对后处理</li>
     *   <li>REFUND_SCORE_CLAWBACK: V8-R1修复(A-3) — 退款积分冲销失败（积分余额不足/异常，
     *       积分未清零），自动重放会绕过"不清零"语义反复失败，必须人工扣回</li>
     * </ul>
     * 这类记录由 retryCompensations 每轮限量老化（incrementRetryCount 封存），不自动执行，
     * 防止积压后占满 findPending 批次饿死真实资金补偿。
     */
    java.util.Set<String> MANUAL_ONLY_COMP_TYPES = java.util.Set.of("PAYMENT_DLX", "TRANSFER_RECONCILE", "ESCROW_REFUND",
            "VIP_REFUND_RESTORE", "REFUND_SCORE_CLAWBACK");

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
     * 查询待补偿记录（D3-07: 已排除 {@link #MANUAL_ONLY_COMP_TYPES} 仅人工类型，防止其积压饿死自动补偿）
     */
    List<PaymentCompensation> findPending(int limit);

    /**
     * D3-07: 查询仅人工类型的待处理补偿（按 createTime 升序限量返回），
     * 供 retryCompensations 每轮限量老化（递增重试计数直至封存），不做任何自动资金操作。
     */
    List<PaymentCompensation> findManualPending(int limit);

    /**
     * 标记已补偿
     */
    void markCompensated(Long id);

    /**
     * 增加重试计数
     */
    void incrementRetryCount(Long id);
}
