package com.feige.service.domain.payment.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.payment.entity.PayRecord;

import java.math.BigDecimal;

/**
 * 支付服务接口
 *
 * P1-T1.1: createPayment 替代 paymentByMiniApp，金额服务端为准
 * P1-T1.2: 退款增加业务状态校验
 * P1-T1.3: 充值入账失败落补偿表
 * P1-T1.7: 赞赏结算到作者钱包
 */
public interface PaymentService extends IService<PayRecord> {

    /**
     * P1-T1.1: 创建支付（金额服务端为准）
     * 对于有商品价格的业务（SECONDHAND），金额从服务端查询，忽略clientAmount
     * 对于用户指定金额的业务（RECHARGE/ADMIRE），使用clientAmount并校验
     *
     * @param appId 微信小程序appId
     * @param userId 用户ID
     * @param bizType 业务类型: SECONDHAND/RECHARGE/ADMIRE/ORDER/SIGNUP/VIP/SEVEN_DAY/CLOCK_IN
     * @param bizId 业务ID（二手商品ID等，可null）
     * @param clientAmount 客户端金额（仅RECHARGE/ADMIRE/ORDER等用户指定金额时使用，其他类型忽略）
     * @param description 商品描述
     * @return 支付参数
     */
    PaymentResult createPayment(String appId, String userId, String bizType, String bizId,
                                BigDecimal clientAmount, String description);

    /**
     * 内部服务方法 — 供其他 Service 直接调用（如 ClockInServiceImpl）
     * 金额和订单号由调用方（服务端）提供，不走 HTTP 端点
     */
    PaymentResult paymentByMiniApp(String appId, String userId, BigDecimal amount,
                                    String orderNum, String description, String orderType);

    /**
     * 内部服务方法 — 天阙渠道（供 Fallback）
     */
    PaymentResult paymentByTianQue(String appId, String userId, BigDecimal amount,
                                    String orderNum, String description, String orderType);

    /**
     * P1-T1.1: 天阙渠道创建支付（备用渠道）
     */
    PaymentResult createPaymentByTianQue(String appId, String userId, String bizType, String bizId,
                                         BigDecimal clientAmount, String description);

    /**
     * 退款 — P1-T1.; 2: 增加业务状态校验+事务联动
     * @param amount 退款金额
     * @param orderNum 原商户订单号
     * @return 0=失败 1=成功 2=已全额退款
     */
    int refundWithOrderNum(BigDecimal amount, String orderNum);

    /**
     * V3-R1-1修复: 退款重载 — 管理侧仲裁通道。
     * SECONDHAND 担保交易的业务状态校验白名单:
     * - 用户通道（2参重载，allowArbitrationEscrow=false）: 仅放行 escrowState in (0,3)；
     * - 管理侧仲裁通道（allowArbitrationEscrow=true）: 追加放行 escrowState=4(仲裁中)，
     *   仅供管理端仲裁定责退款（SecondhandServiceImpl.adminForceRefund）使用，
     *   用户侧入口（含 /v1/payment/refund 直退）在 escrow=4 时仍被拒绝。
     * @param allowArbitrationEscrow 是否放行 escrowState=4(仲裁中)
     * @return 0=失败 1=成功 2=已全额退款
     */
    int refundWithOrderNum(BigDecimal amount, String orderNum, boolean allowArbitrationEscrow);

    /**
     * 查询订单支付状态
     */
    PayRecord paySearchStatus(String orderNum);

    /**
     * 支付成功回调处理
     */
    void handlePaySuccess(String outTradeNo, String transactionId);

    /** Process a verified callback, including the amount reported by WeChat in yuan. */
    void handlePaySuccess(String outTradeNo, String transactionId, String orderType, BigDecimal notifiedAmount);

    /**
     * 支付成功回调处理 — 带订单类型路由
     */
    void handlePaySuccess(String outTradeNo, String transactionId, String orderType);

    /**
     * 天阙退款
     */
    int refundByTianQue(BigDecimal amount, String orderNum);

    /**
     * 验证订单归属权（安全修复：防止越权退款/查询）
     */
    void validateOrderOwnership(String orderNum, String userId);

    /**
     * 退款回调处理 — 更新支付记录状态
     */
    void handleRefundSuccess(String refundNum, boolean success);

    /** Process a refund callback with optional provider metadata for binding checks. */
    default void handleRefundSuccess(String refundNum, boolean success,
                                     BigDecimal notifiedAmount, String originalTradeNo) {
        handleRefundSuccess(refundNum, success);
    }

    /**
     * 提现回调处理 — 更新提现状态
     */
    void handleTransferSuccess(String outBatchNo, String outDetailNo, boolean success);

    /**
     * 重试业务履约 — 供MQ消费者调用
     */
    void retryFulfillOrder(String orderNum);

    /**
     * P1-T1.3/T1.6: 重试补偿（定时任务调用）
     * 重试充值入账/二手放款/赞赏结算失败的补偿记录
     */
    void retryCompensations();

    /**
     * D3-06修复(d): 跑腿履约对账 — 扫描"PayRecord 已 PAID 但跑腿单仍 PENDING"的订单重放履约。
     * 覆盖: 支付回调后履约 CAS 失败、履约异常且 MQ 补偿丢失、afterCommit 崩溃窗口（D3-08 的
     * "支付成功但履约未发生"场景）。按 orderPayNumber/relatedId 定位跑腿单后 CAS PENDING→PAID，天然幂等。
     *
     * @return 本轮成功推进的跑腿单数量
     */
    int reconcileErrandFulfillment();

    /**
     * P2-12修复: 超时关单 — 扫描创建超过阈值的 PENDING 支付单（仅 WECHAT 渠道且持有预订/认领的业务类型），
     * 先调微信 closeOrder 确认渠道侧不可能再支付，再 CAS 置 CLOSED 并释放二手预订(orderPayNumber 清空)
     * 与跑腿认领，防止"仅创建支付不付款"无限期锁死商品/订单。
     *
     * @return 本轮关单数量
     */
    int closeExpiredPendingPayments();

    /**
     * D3-08修复: 提现 REFUNDING 超时对账 — 扫描提现操作超 {@code WITHDRAW_STUCK_THRESHOLD_MINUTES}
     * 分钟仍停留 REFUNDING(3) 的提现单（orderType=WITHDRAW），逐条 log.error 告警需人工核对。
     * <p>
     * 覆盖: 提现转账 afterCommit 崩溃 / 微信商家转账终态回调丢失 — 提现单停留 REFUNDING、
     * 骑手余额保持冻结、无任何驱动方推进到终态（5=已提现 / 4=已退款回补）。
     * <p>
     * <b>保守设计: 仅告警，不自动操作资金</b> — 不回补余额、不改支付单状态、不落补偿表
     * （补偿表记录会被 {@link #retryCompensations()} 自动重放，等于自动操作资金）。
     * 人工核对路径见 docs/operations/KNOWN-ISSUES-AND-OPS.md 第 2.3 节 TRANSFER_RECONCILE。
     *
     * @return 本轮告警的提现单数量
     */
    int reconcileStuckRefundingWithdrawals();

    /**
     * D3-08修复: 二手担保未入账对账 — 扫描 orderState=2(已成交) 且 escrowState=0(托管中)
     * 超过 {@code ESCROW_UNSETTLED_THRESHOLD_DAYS} 天的订单，逐条 log.error 告警需人工介入。
     * <p>
     * 正常管线中 autoConfirmEscrow（每 30 分钟）会在成交满 7 天时自动推进 escrowState 0→1 并打款，
     * 打款失败另落 ESCROW_RELEASE 补偿链路；因此"escrow=0 停留超 7 天"意味着自动确认管线本身
     * 未推进该订单（任务失效/CAS 持续失败/数据异常），属需人工介入的异常。
     * <p>
     * <b>保守设计: 仅告警，不自动操作资金</b> — 不自动确认收货、不自动打款、不改订单状态。
     *
     * @return 本轮告警的订单数量
     */
    int reconcileEscrowUnsettledOrders();

    /**
     * 支付统计 — 供 Admin 管理后台调用
     * 返回今日收入、今日退款、待处理退款数、本月总收入
     * @return 统计结果Map
     */
    java.util.Map<String, Object> getPaymentStats();

    /**
     * T2.2: 创建虚拟支付订单（微信虚拟支付合规通道）
     * 虚拟商品（VIP/AI积分/赞赏）走微信虚拟支付，不走普通JSAPI支付。
     *
     * @param appId 微信小程序appId
     * @param userId 用户ID
     * @param bizType 业务类型: vip/ai_token/admire
     * @param bizId 业务ID（如赞赏目标ID）
     * @param clientAmount 金额（用户指定）
     * @param description 商品描述
     * @return 虚拟支付参数（供小程序 wx.requestVirtualPayment 使用）
     */
    VirtualPaymentResult createVirtualPayment(String appId, String userId, String bizType, String bizId,
                                               BigDecimal clientAmount, String description);

    /**
     * T2.2: 虚拟支付回调处理
     * 微信虚拟支付回调签名/格式与普通支付不同，需独立处理。
     *
     * @param outTradeNo 商户订单号
     * @param transactionId 微信交易号
     * @param orderType 订单类型
     */
    void handleVirtualPaySuccess(String outTradeNo, String transactionId, String orderType);

    /**
     * 支付结果DTO
     */
    record PaymentResult(String nonceStr, String paySign, String timeStamp,
                          String signType, String pkg, String payNumber) {}

    /**
     * T2.2: 虚拟支付结果DTO
     * 微信虚拟支付返回参数与普通JSAPI不同，需要额外字段。
     *
     * @param nonceStr 随机字符串
     * @param timeStamp 时间戳
     * @param signType 签名类型
     * @param paySign 签名
     * @param pkg package字符串
     * @param payNumber 商户订单号
     * @param channel 支付通道标识: "virtual"
     * @param virtualAmount 虚拟支付金额（单位: 微信虚拟支付分，1元=10分）
     * @param bizType 业务类型
     */
    record VirtualPaymentResult(String nonceStr, String paySign, String timeStamp,
                                 String signType, String pkg, String payNumber,
                                 String channel, int virtualAmount, String bizType) {}
}
