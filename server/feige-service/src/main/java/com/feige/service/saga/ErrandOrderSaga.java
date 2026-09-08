package com.feige.service.saga;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.common.enums.ErrandOrderState;
import com.feige.common.utils.IdUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 跑腿订单 Saga 事务编排
 * <p>
 * <strong>注意: 此类当前为死代码，没有生产代码调用。</strong>
 * 跑腿订单创建走 ErrandOrderController → ErrandOrderService + 独立支付流程。
 * 保留此类供未来重构参考，但启用前需修复以下问题:
 *   - Step 2 应调用 PaymentService.createPayment() 而非直接 save PayRecord
 *   - 需与 PaymentCallbackConsumer 的履约逻辑协调
 * <p>
 * 完整流程:
 * 1. 创建跑腿订单 (Errand Service)
 * 2. 创建支付订单 (Payment Service)
 * 3. 等待用户支付 (异步)
 * 4. 支付成功后履约 (Errand Service)
 * 5. 激活打卡活动 (Social Service) — 可选
 * <p>
 * 补偿流程 (任一步骤失败时逆序执行):
 * 5. 取消打卡活动激活
 * 4. 取消跑腿订单履约
 * 3. N/A (等待支付无可补偿)
 * 2. 取消支付订单
 * 1. 取消跑腿订单
 */
@Deprecated
@Slf4j
@Service
public class ErrandOrderSaga {

    @Autowired
    private SagaOrchestrator sagaOrchestrator;

    @Autowired
    private ErrandOrderService errandOrderService;

    @Autowired
    private PaymentService paymentService;

    /**
     * 执行跑腿订单创建 + 支付订单创建的 Saga
     *
     * @param userId     用户 ID
     * @param schoolId   学校 ID
     * @param reward     跑腿费
     * @param description 订单描述
     * @return Saga 执行结果
     */
    public SagaResult createErrandOrderWithPayment(String userId, Integer schoolId,
                                                    BigDecimal reward, String description) {
        // 使用不可变数组存储中间状态, 供补偿操作使用
        final String[] orderIdHolder = new String[1];
        final String[] orderNumHolder = new String[1];

        List<SagaStep> steps = List.of(
            // Step 1: 创建跑腿订单
            SagaStep.of(
                "CREATE_ERRAND_ORDER",
                () -> {
                    log.info("Saga: 创建跑腿订单 userId={} schoolId={} reward={}", userId, schoolId, reward);
                    // BUG-P2-46修复: 调用 errandOrderService.publishErrand() 复用业务校验逻辑
                    // 原实现直接 new ErrandOrder() + save()，绕过了 reward 金额校验、用户发单限制、schoolId 校验等
                    ErrandOrder order = new ErrandOrder();
                    order.setPublisherId(userId);
                    order.setSchoolId(schoolId);
                    order.setOrderTitle(description.length() > 100 ? description.substring(0, 100) : description);
                    order.setOrderContent(description);
                    order.setOrderCost(reward);
                    order.setIsPublic(1);
                    ErrandOrder created = errandOrderService.publishErrand(order);
                    orderIdHolder[0] = created.getId();
                    log.info("Saga: 跑腿订单已创建 orderId={}", orderIdHolder[0]);
                },
                () -> {
                    log.info("Saga 补偿: 取消跑腿订单 orderId={}", orderIdHolder[0]);
                    if (orderIdHolder[0] != null) {
                        errandOrderService.updateErrandStatus(orderIdHolder[0], ErrandOrderState.CANCELLED.getCode());
                    }
                }
            ),
            // Step 2: 创建支付订单
            SagaStep.of(
                "CREATE_PAYMENT_ORDER",
                () -> {
                    log.info("Saga: 创建支付订单 userId={} amount={} orderType=errand", userId, reward);
                    // P1修复: 调用 PaymentService.createPayment() 正式接口创建支付订单
                    // 不再直接 save PayRecord，确保金额校验、订单号生成、预支付参数都走统一入口
                    String bizId = orderIdHolder[0] != null ? orderIdHolder[0] : IdUtils.generateOrderedId();
                    com.feige.service.domain.payment.service.PaymentService.PaymentResult payResult =
                        paymentService.createPayment(null, userId, "ERRAND", bizId, reward, description);

                    // 关联跑腿订单与支付订单号
                    if (orderIdHolder[0] != null) {
                        ErrandOrder errandOrder = errandOrderService.getById(orderIdHolder[0]);
                        if (errandOrder != null) {
                            errandOrder.setOrderPayNumber(payResult.payNumber());
                            errandOrder.setUpdateTime(LocalDateTime.now());
                            errandOrderService.updateById(errandOrder);
                        }
                    }
                    orderNumHolder[0] = payResult.payNumber();
                    log.info("Saga: 支付订单已创建 orderNum={}", orderNumHolder[0]);
                },
                () -> {
                    log.info("Saga 补偿: 取消支付订单 orderNum={}", orderNumHolder[0]);
                    if (orderNumHolder[0] != null) {
                        PayRecord record = paymentService.getOne(
                                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<PayRecord>()
                                        .eq(PayRecord::getOrderNum, orderNumHolder[0]), false);
                        if (record != null && record.getPayState() != null && record.getPayState() == 0) {
                            // 仅待支付状态才取消
                            // BUG-16配套修复: 原代码 setPayState(3) 注释写"已取消"，但 PayState 3=REFUNDING(退款中)，
                            // 会把待支付订单误标为退款中并与真实退款流程的 CAS 冲突。
                            // PayState 枚举目前没有"已取消"值，此处不再写入错误状态(含无效的本地 setUpdateTime)；
                            // 启用本 Saga 时应改为调用微信关单接口并新增 CANCELLED 终态。
                            log.warn("Saga 补偿: 待支付订单待关闭(PayState 无 CANCELLED 值，仅记录，需关单接口兜底): orderNum={}",
                                    orderNumHolder[0]);
                        }
                    }
                }
            )
        );

        return sagaOrchestrator.execute("ERRAND_ORDER_CREATE", steps);
    }

    /**
     * 执行支付完成后的履约 Saga
     *
     * @param orderNum  支付订单号
     * @param userId    用户 ID
     * @param orderType 订单类型
     */
    public SagaResult handlePaymentCompleted(String orderNum, String userId, String orderType) {
        List<SagaStep> steps = List.of(
            // Step 1: 履约跑腿订单
            SagaStep.of(
                "FULFILL_ERRAND_ORDER",
                () -> {
                    log.info("Saga: 履约跑腿订单 orderNum={} userId={}", orderNum, userId);
                    // 通过 orderPayNumber 查找跑腿订单并履约
                    ErrandOrder errandOrder = errandOrderService.getOne(
                            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ErrandOrder>()
                                    .eq(ErrandOrder::getOrderPayNumber, orderNum), false);
                    if (errandOrder != null) {
                        errandOrderService.updateErrandStatus(errandOrder.getId(), ErrandOrderState.PAID.getCode());
                        log.info("Saga: 跑腿订单已履约 orderId={}", errandOrder.getId());
                    } else {
                        log.warn("Saga: 未找到对应跑腿订单 orderNum={}", orderNum);
                    }
                },
                () -> {
                    log.info("Saga 补偿: 取消履约 orderNum={}", orderNum);
                    ErrandOrder errandOrder = errandOrderService.getOne(
                            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ErrandOrder>()
                                    .eq(ErrandOrder::getOrderPayNumber, orderNum), false);
                    if (errandOrder != null) {
                        // SEC-M02修复: 不再将 PAID 回退到 PENDING（可能导致重复履约）
                        // 改为标记为异常状态，由人工审核处理
                        errandOrderService.updateErrandStatus(errandOrder.getId(), ErrandOrderState.EXCEPTION.getCode());
                        log.warn("SEC-M02: 订单标记为异常状态(履约补偿), orderId={}", errandOrder.getId());
                    }
                }
            ),
            // Step 2: 激活打卡活动 (仅打卡订单)
            SagaStep.of(
                "ACTIVATE_CLOCKIN",
                () -> {
                    if ("clockin".equals(orderType)) {
                        log.info("Saga: 激活打卡活动 userId={}", userId);
                        // 通过 ClockInService 激活打卡 (后续微服务拆分后通过 Feign 调用)
                    }
                },
                () -> {
                    if ("clockin".equals(orderType)) {
                        log.info("Saga 补偿: 取消打卡激活 userId={}", userId);
                    }
                }
            )
        );

        return sagaOrchestrator.execute("PAYMENT_COMPLETED_FULFILL", steps);
    }
}
