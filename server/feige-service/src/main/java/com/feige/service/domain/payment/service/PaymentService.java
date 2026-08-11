package com.feige.service.domain.payment.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.payment.entity.PayRecord;

import java.math.BigDecimal;

/**
 * 支付服务接口
 * 对齐旧系统 PaymentService 核心功能
 */
public interface PaymentService extends IService<PayRecord> {

    /**
     * 小程序支付（跑腿/二手等通用支付）
     * @param appId 微信小程序appId
     * @param userId 用户ID
     * @param amount 支付金额（元）
     * @param orderNum 商户订单号
     * @param description 商品描述
     * @param orderType 订单类型: ORDER/SIGNUP/SEVEN_DAY/VIP/RECHARGE
     * @return 支付参数（nonceStr/paySign/timeStamp/signType/package/payNumber）
     */
    PaymentResult paymentByMiniApp(String appId, String userId, BigDecimal amount,
                                    String orderNum, String description, String orderType);

    /**
     * 退款
     * @param amount 退款金额
     * @param orderNum 原商户订单号
     * @return 0=失败 1=成功 2=已全额退款
     */
    int refundWithOrderNum(BigDecimal amount, String orderNum);

    /**
     * 查询订单支付状态
     * @param orderNum 商户订单号
     */
    PayRecord paySearchStatus(String orderNum);

    /**
     * 支付成功回调处理
     * @param outTradeNo 商户订单号
     * @param transactionId 微信支付交易号
     */
    void handlePaySuccess(String outTradeNo, String transactionId);

    /**
     * 支付成功回调处理 — 带订单类型路由
     * 修复审查 #0-1: 根据 orderType 路由到不同业务处理
     * @param outTradeNo 商户订单号
     * @param transactionId 微信支付交易号
     * @param orderType 订单类型: ORDER/SIGNUP/SEVEN_DAY/VIP/RECHARGE
     */
    void handlePaySuccess(String outTradeNo, String transactionId, String orderType);

    /**
     * 天阙支付（备用渠道）
     */
    PaymentResult paymentByTianQue(String appId, String userId, BigDecimal amount,
                                    String orderNum, String description, String orderType);

    /**
     * 天阙退款
     */
    int refundByTianQue(BigDecimal amount, String orderNum);

    /**
     * 验证订单归属权（安全修复：防止越权退款/查询）
     * @param orderNum 商户订单号
     * @param userId 当前登录用户ID
     * @throws BusinessException 如果订单不属于该用户
     */
    void validateOrderOwnership(String orderNum, String userId);

    /**
     * 退款回调处理 — 更新支付记录状态
     * 修复V9: 旧实现只验签不处理业务
     * @param refundNum 退款单号
     * @param success 退款是否成功
     */
    void handleRefundSuccess(String refundNum, boolean success);

    /**
     * 提现回调处理 — 更新提现状态
     * 修复V9: 旧实现只验签不处理业务
     * @param outBatchNo 商户批次单号
     * @param outDetailNo 商户明细单号
     * @param success 提现是否成功
     */
    void handleTransferSuccess(String outBatchNo, String outDetailNo, boolean success);

    /**
     * SVC-005修复: 重试业务履约 — 供MQ消费者调用
     * 支付成功后履约失败时，通过MQ重试
     * @param orderNum 商户订单号
     */
    void retryFulfillOrder(String orderNum);

    /**
     * 支付结果DTO
     */
    record PaymentResult(String nonceStr, String paySign, String timeStamp,
                          String signType, String pkg, String payNumber) {}
}
