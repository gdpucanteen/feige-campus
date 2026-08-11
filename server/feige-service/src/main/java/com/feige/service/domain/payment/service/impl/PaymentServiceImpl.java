package com.feige.service.domain.payment.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.enums.ErrandOrderState;
import com.feige.common.enums.PayState;
import com.feige.common.event.DomainEventPublisher;
import com.feige.common.event.PaymentCompletedEvent;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.mq.MessageProducer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.wechat.pay.java.service.payments.jsapi.JsapiService;
import com.wechat.pay.java.service.payments.jsapi.model.*;
import com.wechat.pay.java.service.payments.model.Transaction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import com.feige.common.utils.IdUtils;

/**
 * 支付服务实现
 *
 * 安全修复（基于改善报告）:
 * - S2: handlePaySuccess 现在履约业务订单（跑腿等）
 * - S3: 关键方法加 @Transactional
 * - S7: 金额转换用 long 分，修复 intValue 截断/溢出
 * - 退款幂等: 累计已退金额校验 + 确定性 outRefundNo
 *
 * SVC-001修复: 金额溢出校验 — yuanToFen 返回 long，调用前校验不超过 Integer.MAX_VALUE
 * SVC-002修复: 退款金额 CAS 原子校验 — 使用 setSql 原子更新 refundAmount，防并发超额退款
 * SVC-003修复: 部分退款 refundNum 不覆盖 — 使用 JSON 数组存储多次退款号
 * SVC-004修复: 退款失败时恢复 refundAmount — 回退已扣减的退款金额
 * SVC-005修复: 支付履约失败入 MQ 重试 — catch 块改为发送 MQ 消息，不静默吞掉
 * SVC-007修复: 提现失败退回余额 — handleTransferSuccess 失败时调用 addBalanceInternal 退回
 * ARCH-005修复: 移除 @Lazy ClockInService，改用 DomainEventPublisher 事件驱动
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentServiceImpl extends ServiceImpl<PayRecordMapper, PayRecord> implements PaymentService {

    private final UserService userService;
    private final WeChatPayConfig weChatPayConfig;
    private final ErrandOrderService errandOrderService;
    // BUG-P1-13: 引入SecondhandService用于担保交易履约
    private final com.feige.service.domain.trade.service.SecondhandService secondhandService;
    private final WalletService walletService;
    private final DomainEventPublisher eventPublisher;
    private final MessageProducer messageProducer;

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /**
     * 元转分 — 使用 long 避免 intValue 截断/溢出
     */
    private long yuanToFen(BigDecimal yuan) {
        if (yuan == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "金额不能为空");
        }
        if (yuan.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "金额必须大于0");
        }
        return yuan.multiply(new BigDecimal("100")).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaymentResult paymentByMiniApp(String appId, String userId, BigDecimal amount,
                                            String orderNum, String description, String orderType) {
        try {
            // 金额非空校验
            if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "支付金额必须大于0");
            }

            // 1. 获取用户openId
            User user = userService.getPublicUserInfo(userId);
            if (user == null || !StringUtils.hasText(user.getOpenId())) {
                throw new BusinessException(ErrorCode.USER_NOT_FOUND, "用户不存在或未绑定微信");
            }

            // 2. 幂等: 同 orderNum 已有待支付/已支付记录则不重复创建
            PayRecord existing = getOne(new LambdaQueryWrapper<PayRecord>()
                    .eq(PayRecord::getOrderNum, orderNum)
                    .orderByDesc(PayRecord::getCreateTime), false);
            if (existing != null && existing.getPayState() != null && existing.getPayState() == PayState.PAID.getCode()) {
                throw new BusinessException(ErrorCode.ORDER_ALREADY_PAID, "订单已支付，请勿重复支付");
            }

            // 3. 构建预支付请求
            PrepayRequest request = new PrepayRequest();
            request.setAppid(appId);
            request.setMchid(weChatPayConfig.getMerchantId());
            request.setDescription(description);
            request.setOutTradeNo(orderNum);

            // 金额转换：元 → 分
            // SVC-001修复: 校验 long 值不超过 Integer.MAX_VALUE，防止溢出
            long totalFen = yuanToFen(amount);
            if (totalFen > Integer.MAX_VALUE) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "支付金额超出最大限制（" + (Integer.MAX_VALUE / 100) + "元）");
            }
            Amount amountParam = new Amount();
            amountParam.setTotal((int) totalFen);
            request.setAmount(amountParam);

            Payer payer = new Payer();
            payer.setOpenid(user.getOpenId());
            request.setPayer(payer);

            // 4. 调用微信JSAPI支付
            JsapiService service = weChatPayConfig.getJsapiService();
            if (service == null) {
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "微信支付未配置，请在管理后台配置支付参数");
            }
            PrepayResponse response = service.prepay(request);

            // 5. 生成前端支付参数
            String nonceStr = IdUtils.generateId();
            String timeStamp = String.valueOf(System.currentTimeMillis() / 1000);
            String pkg = "prepay_id=" + response.getPrepayId();

            // 6. 记录支付订单（复用已有待支付记录或新建）
            String effectiveOrderType = StringUtils.hasText(orderType) ? orderType : "ORDER";
            if (existing != null && existing.getPayState() != null && existing.getPayState() == PayState.PENDING.getCode()) {
                existing.setAmount(amount);
                existing.setOrderType(effectiveOrderType);
                existing.setUpdateTime(LocalDateTime.now());
                updateById(existing);
            } else {
                PayRecord record = new PayRecord()
                        .setUserId(userId)
                        .setOrderNum(orderNum)
                        .setAmount(amount)
                        .setPayType("WECHAT")
                        .setPayState(PayState.PENDING.getCode())
                        .setOrderType(effectiveOrderType)
                        .setCreateTime(LocalDateTime.now())
                        .setUpdateTime(LocalDateTime.now());
                save(record);
            }

            log.info("支付订单创建: orderNum={}, userId={}", orderNum, userId);
            return new PaymentResult(nonceStr, "", timeStamp, "RSA", pkg, orderNum);

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("支付下单失败: orderNum={}, userId={}, err={}", orderNum, userId, e.getMessage(), e);
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "支付下单失败");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int refundWithOrderNum(BigDecimal amount, String orderNum) {
        try {
            // 1. 查询原支付订单
            PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                    .eq(PayRecord::getOrderNum, orderNum), false);
            if (record == null) {
                log.warn("退款失败: 订单不存在 orderNum={}", orderNum);
                return 0;
            }

            // 2. 幂等: 校验已退金额 + 本次退款 <= 总金额
            BigDecimal alreadyRefunded = record.getRefundAmount() != null ? record.getRefundAmount() : BigDecimal.ZERO;
            BigDecimal totalAmount = record.getAmount() != null ? record.getAmount() : BigDecimal.ZERO;
            if (alreadyRefunded.compareTo(totalAmount) >= 0) {
                log.warn("退款失败: 已全额退款 orderNum={}, alreadyRefunded={}", orderNum, alreadyRefunded);
                return 2; // 已全额退款
            }
            BigDecimal afterRefund = alreadyRefunded.add(amount);
            if (afterRefund.compareTo(totalAmount) > 0) {
                log.warn("退款失败: 退款金额超过总额 orderNum={}, already={}, request={}, total={}",
                        orderNum, alreadyRefunded, amount, totalAmount);
                return 0;
            }

            // SVC-002修复: CAS 原子校验累计退款额，防止并发部分退款超额
            // 条件: refundAmount + amount <= amount（原子操作）
            // 注意: PayRecord 列名为驼峰命名 refundAmount/amount（见 @TableField 注解）
            int casAffected = baseMapper.update(null,
                    new LambdaUpdateWrapper<PayRecord>()
                            .eq(PayRecord::getId, record.getId())
                            .apply("refundAmount + {0} <= amount", amount)
                            .setSql("refundAmount = refundAmount + {0}", amount)
                            .set(PayRecord::getUpdateTime, LocalDateTime.now()));
            if (casAffected == 0) {
                log.warn("退款CAS失败(并发超额): orderNum={}, already={}, request={}, total={}",
                        orderNum, alreadyRefunded, amount, totalAmount);
                return 0;
            }

            // 3. 构建退款请求 — 使用确定性 outRefundNo（基于 orderNum + 退款序号）
            int refundSeq = 0;
            if (StringUtils.hasText(record.getRefundNum())) {
                // SVC-003修复: 从 JSON 数组中提取退款序号
                refundSeq = extractMaxRefundSeq(record.getRefundNum());
            }
            // 如果已退金额>0但refundNum为空(兼容旧数据)，则序号至少为1
            if (refundSeq == 0 && alreadyRefunded.compareTo(BigDecimal.ZERO) > 0) {
                refundSeq = 1;
            }
            String outRefundNo = orderNum + "_R" + (refundSeq + 1);

            com.wechat.pay.java.service.refund.model.CreateRequest refundRequest =
                    new com.wechat.pay.java.service.refund.model.CreateRequest();
            refundRequest.setOutTradeNo(orderNum);
            refundRequest.setOutRefundNo(outRefundNo);

            com.wechat.pay.java.service.refund.model.AmountReq refundAmount =
                    new com.wechat.pay.java.service.refund.model.AmountReq();
            refundAmount.setRefund(yuanToFen(amount));
            refundAmount.setTotal(yuanToFen(totalAmount));
            refundAmount.setCurrency("CNY");
            refundRequest.setAmount(refundAmount);

            // 4. 调用微信退款API
            com.wechat.pay.java.service.refund.RefundService refundService = weChatPayConfig.getRefundService();
            if (refundService == null) {
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "微信支付未配置");
            }
            com.wechat.pay.java.service.refund.model.Refund refundResp = refundService.create(refundRequest);

            // 5. 更新支付记录
            // SVC-003修复: 使用 JSON 数组存储多次退款号，不覆盖之前的退款号
            String refundNumJson = appendRefundEntry(record.getRefundNum(), outRefundNo, amount);
            record.setRefundNum(refundNumJson);
            record.setPayState(PayState.REFUNDING.getCode()); // 退款中
            record.setUpdateTime(LocalDateTime.now());
            updateById(record);

            log.info("退款请求已提交: orderNum={}, amount={}, outRefundNo={}", orderNum, amount, outRefundNo);
            return 1;

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("退款失败: orderNum={}, err={}", orderNum, e.getMessage(), e);
            if (e.getMessage() != null && e.getMessage().contains("已全额退款")) {
                return 2;
            }
            return 0;
        }
    }

    /**
     * SVC-003修复: 从 JSON 数组中提取最大退款序号
     */
    private int extractMaxRefundSeq(String refundNumField) {
        try {
            // 尝试解析为 JSON 数组
            if (refundNumField.trim().startsWith("[")) {
                ArrayNode array = (ArrayNode) OBJECT_MAPPER.readTree(refundNumField);
                int maxSeq = 0;
                for (JsonNode node : array) {
                    String no = node.path("no").asText("");
                    int seq = extractSeqFromRefundNo(no);
                    if (seq > maxSeq) maxSeq = seq;
                }
                return maxSeq;
            }
            // 兼容旧格式: 单个退款号
            return extractSeqFromRefundNo(refundNumField);
        } catch (Exception e) {
            log.warn("解析refundNum失败: {}, err={}", refundNumField, e.getMessage());
            return extractSeqFromRefundNo(refundNumField);
        }
    }

    private int extractSeqFromRefundNo(String refundNo) {
        if (refundNo == null) return 0;
        int lastR = refundNo.lastIndexOf("_R");
        if (lastR > 0 && lastR + 2 < refundNo.length()) {
            try {
                return Integer.parseInt(refundNo.substring(lastR + 2));
            } catch (NumberFormatException ignored) {}
        }
        return 0;
    }

    /**
     * SVC-003修复: 追加退款条目到 JSON 数组
     * 格式: [{"no":"order_R1","amount":"9.90"},{"no":"order_R2","amount":"5.00"}]
     */
    private String appendRefundEntry(String existing, String outRefundNo, BigDecimal amount) {
        try {
            ArrayNode array;
            if (StringUtils.hasText(existing) && existing.trim().startsWith("[")) {
                array = (ArrayNode) OBJECT_MAPPER.readTree(existing);
            } else if (StringUtils.hasText(existing)) {
                // 兼容旧格式: 单个退款号转为数组
                array = OBJECT_MAPPER.createArrayNode();
                array.add(OBJECT_MAPPER.createObjectNode()
                        .put("no", existing)
                        .put("amount", "0"));
            } else {
                array = OBJECT_MAPPER.createArrayNode();
            }
            array.add(OBJECT_MAPPER.createObjectNode()
                    .put("no", outRefundNo)
                    .put("amount", amount.toPlainString()));
            return OBJECT_MAPPER.writeValueAsString(array);
        } catch (Exception e) {
            log.warn("追加退款条目失败, 降级为单值: outRefundNo={}, err={}", outRefundNo, e.getMessage());
            return outRefundNo;
        }
    }

    @Override
    public PayRecord paySearchStatus(String orderNum) {
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getOrderNum, orderNum), false);
        if (record == null) {
            throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        }

        // 调用微信查询API同步状态
        try {
            JsapiService service = weChatPayConfig.getJsapiService();
            if (service == null) return record;

            QueryOrderByOutTradeNoRequest queryReq = new QueryOrderByOutTradeNoRequest();
            queryReq.setOutTradeNo(orderNum);
            queryReq.setMchid(weChatPayConfig.getMerchantId());
            Transaction transaction = service.queryOrderByOutTradeNo(queryReq);

            if (transaction.getTradeState() == Transaction.TradeStateEnum.SUCCESS) {
                // 幂等: 仅当当前状态非已支付时更新
            if (record.getPayState() == null || record.getPayState() != PayState.PAID.getCode()) {
                record.setPayState(PayState.PAID.getCode());
                    record.setTransactionId(transaction.getTransactionId());
                    record.setUpdateTime(LocalDateTime.now());
                    updateById(record);
                    // 履约业务订单
                    fulfillBusinessOrder(orderNum, transaction.getTransactionId(), record);
                }
            }
        } catch (org.springframework.web.client.ResourceAccessException e) {
            // 网络错误（连接超时/DNS失败等）——不影响本地记录，仅警告
            log.warn("查询微信支付状态网络异常（不影响本地记录）: orderNum={}, err={}", orderNum, e.getMessage());
        } catch (Exception e) {
            // API 级别异常（微信返回错误/解析失败等）——记录详情便于排查
            log.error("查询微信支付状态失败: orderNum={}, err={}", orderNum, e.getMessage(), e);
        }

        return record;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handlePaySuccess(String outTradeNo, String transactionId) {
        handlePaySuccess(outTradeNo, transactionId, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handlePaySuccess(String outTradeNo, String transactionId, String orderType) {
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getOrderNum, outTradeNo), false);
        if (record == null) {
            log.warn("支付回调: 订单不存在 orderNum={}", outTradeNo);
            return;
        }

        if (record.getPayState() != null && record.getPayState() == PayState.PAID.getCode()) {
            log.info("支付回调: 订单已处理 orderNum={}", outTradeNo);
            return;
        }

        // 修复Bug#23: 使用CAS原子更新防止并发回调双履约
        int affected = baseMapper.update(null,
                new LambdaUpdateWrapper<PayRecord>()
                        .eq(PayRecord::getId, record.getId())
                        .ne(PayRecord::getPayState, PayState.PAID.getCode())
                        .set(PayRecord::getPayState, PayState.PAID.getCode())
                        .set(PayRecord::getTransactionId, transactionId)
                        .set(PayRecord::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.info("支付回调CAS失败(已被并发处理): orderNum={}", outTradeNo);
            return;
        }

        // 优先使用PayRecord中存储的orderType，其次从orderNum推断
        String effectiveOrderType = orderType;
        if (!StringUtils.hasText(effectiveOrderType) && record.getOrderType() != null) {
            effectiveOrderType = record.getOrderType();
        }
        if (!StringUtils.hasText(effectiveOrderType)) {
            effectiveOrderType = inferOrderType(outTradeNo);
        }
        log.info("支付回调处理: orderNum={}, transactionId={}, orderType={}", outTradeNo, transactionId, effectiveOrderType);
        fulfillBusinessOrder(outTradeNo, transactionId, record, effectiveOrderType, false);
        log.info("支付成功回调处理完成: orderNum={}, transactionId={}", outTradeNo, transactionId);
    }

    private String inferOrderType(String orderNum) {
        if (orderNum == null) return "ORDER";
        if (orderNum.startsWith("signup_") || orderNum.contains("_signup_")) return "SIGNUP";
        if (orderNum.startsWith("vip_")) return "VIP";
        if (orderNum.startsWith("recharge_")) return "RECHARGE";
        if (orderNum.startsWith("sevenDay_")) return "SEVEN_DAY";
        if (orderNum.startsWith("clockIn_")) return "CLOCK_IN";
        return "ORDER";
    }

    private void fulfillBusinessOrder(String orderNum, String transactionId, PayRecord record) {
        // 优先使用PayRecord中存储的orderType，其次从orderNum推断
        String orderType = record.getOrderType();
        if (!StringUtils.hasText(orderType)) {
            orderType = inferOrderType(orderNum);
        }
        fulfillBusinessOrder(orderNum, transactionId, record, orderType, false);
    }

    /**
     * 业务履约
     * @param isRetry 是否为 MQ 重试调用。首次调用失败时入 MQ 重试，重试失败仅记录日志
     */
    private void fulfillBusinessOrder(String orderNum, String transactionId, PayRecord record,
                                       String orderType, boolean isRetry) {
        try {
            switch (orderType) {
                case "ORDER" -> {
                    ErrandOrder errandOrder = errandOrderService.getOne(
                            new LambdaQueryWrapper<ErrandOrder>()
                                    .eq(ErrandOrder::getOrderPayNumber, orderNum), false);
                    if (errandOrder != null) {
                        log.info("跑腿订单支付履约: orderNum={}, errandId={}, state={}",
                                orderNum, errandOrder.getId(), errandOrder.getOrderState());
                        errandOrder.setOrderState(ErrandOrderState.PAID.getCode());
                        errandOrder.setIsPublic(1);
                        errandOrder.setUpdateTime(LocalDateTime.now());
                        errandOrderService.updateById(errandOrder);
                        log.info("跑腿订单支付确认完成: orderNum={}, orderState=PAID(1)", orderNum);
                    } else {
                        log.warn("跑腿订单支付履约: 未找到对应订单 orderNum={}", orderNum);
                    }
                }
                case "SIGNUP" -> {
                    log.info("报名活动支付履约: orderNum={}, userId={}, amount={}", orderNum, record.getUserId(), record.getAmount());
                }
                case "VIP" -> {
                    log.info("VIP支付履约(等待用户调用activateVip): orderNum={}, userId={}, amount={}", orderNum, record.getUserId(), record.getAmount());
                }
                case "RECHARGE" -> {
                    log.info("充值支付履约: orderNum={}, userId={}, amount={}", orderNum, record.getUserId(), record.getAmount());
                    try {
                        walletService.addBalanceInternal(record.getUserId(), record.getAmount(),
                                "充值入账(订单号: " + orderNum + ")", "SYSTEM_PAY_CALLBACK");
                        log.info("充值入账成功: userId={}, amount={}", record.getUserId(), record.getAmount());
                    } catch (Exception e) {
                        log.error("充值入账失败(用户可能未注册骑手): orderNum={}, userId={}, err={}",
                                orderNum, record.getUserId(), e.getMessage());
                    }
                }
                case "SEVEN_DAY" -> log.info("七日情侣支付履约: orderNum={}, userId={}", orderNum, record.getUserId());
                case "CLOCK_IN" -> {
                    // ARCH-005修复: 移除 @Lazy ClockInService 直接调用，改用事件驱动解耦
                    log.info("打卡支付履约(事件驱动): orderNum={}, userId={}", orderNum, record.getUserId());
                    eventPublisher.publish(new PaymentCompletedEvent(orderNum, record.getUserId(),
                            record.getAmount(), "CLOCK_IN"));
                }
                case "SECONDHAND" -> {
                    // BUG-P1-13: 二手交易担保交易 — 支付后不直接打款卖家，设置 escrowState=0(待确认)
                    // 买家确认收货后由 SecondhandServiceImpl.confirmReceipt() 触发打款
                    com.feige.service.domain.trade.entity.Secondhand secondhandItem =
                            secondhandService.getOne(new LambdaQueryWrapper<com.feige.service.domain.trade.entity.Secondhand>()
                                    .eq(com.feige.service.domain.trade.entity.Secondhand::getOrderPayNumber, orderNum), false);
                    if (secondhandItem != null) {
                        secondhandService.update(new LambdaUpdateWrapper<com.feige.service.domain.trade.entity.Secondhand>()
                                .eq(com.feige.service.domain.trade.entity.Secondhand::getId, secondhandItem.getId())
                                .set(com.feige.service.domain.trade.entity.Secondhand::getEscrowState, 0)
                                .set(com.feige.service.domain.trade.entity.Secondhand::getUpdateTime, LocalDateTime.now()));
                        log.info("二手交易担保交易初始化(支付履约): orderNum={}, itemId={}, sellerId={}",
                                orderNum, secondhandItem.getId(), secondhandItem.getPublisherId());
                    } else {
                        log.warn("二手交易支付履约: 未找到对应订单 orderNum={}", orderNum);
                    }
                }
                default -> log.info("未知订单类型支付履约: orderNum={}, orderType={}", orderNum, orderType);
            }
        } catch (Exception e) {
            // SVC-005修复: 履约失败不静默吞掉，入 MQ 重试（仅首次调用时）
            if (isRetry) {
                log.error("支付履约重试仍失败(需人工介入): orderNum={}, err={}", orderNum, e.getMessage(), e);
            } else {
                log.error("支付履约失败(已入MQ重试): orderNum={}, err={}", orderNum, e.getMessage(), e);
                try {
                    messageProducer.sendPaymentCallbackMessage(orderNum, "FULFILL_RETRY");
                } catch (Exception mqEx) {
                    log.error("支付履约失败且MQ消息发送也失败(需人工介入): orderNum={}, err={}", orderNum, mqEx.getMessage(), mqEx);
                }
            }
        }
    }

    /**
     * SVC-005修复: MQ 重试入口 — 供 PaymentCallbackConsumer 调用
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void retryFulfillOrder(String orderNum) {
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getOrderNum, orderNum), false);
        if (record == null) {
            log.warn("重试履约: 订单不存在 orderNum={}", orderNum);
            return;
        }
        String orderType = record.getOrderType();
        if (!StringUtils.hasText(orderType)) {
            orderType = inferOrderType(orderNum);
        }
        log.info("MQ重试履约: orderNum={}, orderType={}", orderNum, orderType);
        fulfillBusinessOrder(orderNum, record.getTransactionId(), record, orderType, true);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaymentResult paymentByTianQue(String appId, String userId, BigDecimal amount,
                                           String orderNum, String description, String orderType) {
        // BUG-P1-6修复: 实现天阙支付API调用，不再直接降级微信支付
        String merchantKey = System.getProperty("tianque.merchant-key");
        if (merchantKey == null || merchantKey.isEmpty()) {
            log.warn("天阙支付未配置商户密钥，降级到微信支付: orderNum={}", orderNum);
            return paymentByMiniApp(appId, userId, amount, orderNum, description, orderType);
        }

        try {
            // 金额校验
            if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "支付金额必须大于0");
            }

            // 获取用户openId
            User user = userService.getPublicUserInfo(userId);
            if (user == null || !StringUtils.hasText(user.getOpenId())) {
                throw new BusinessException(ErrorCode.USER_NOT_FOUND, "用户不存在或未绑定微信");
            }

            // 幂等: 同 orderNum 已有已支付记录则不重复创建
            PayRecord existing = getOne(new LambdaQueryWrapper<PayRecord>()
                    .eq(PayRecord::getOrderNum, orderNum)
                    .orderByDesc(PayRecord::getCreateTime), false);
            if (existing != null && existing.getPayState() != null && existing.getPayState() == PayState.PAID.getCode()) {
                throw new BusinessException(ErrorCode.ORDER_ALREADY_PAID, "订单已支付，请勿重复支付");
            }

            // 构建天阙统一下单请求参数
            String tianqueApiUrl = System.getProperty("tianque.api.url",
                    "https://openapi.tianque.com/api/v1/pay/unifiedOrder");
            String merchantId = System.getProperty("tianque.merchant-id", weChatPayConfig.getMerchantId());
            String notifyUrl = System.getProperty("tianque.notify.url", "/v1/payment/paySuccess");

            // 构建请求参数
            java.util.Map<String, String> params = new java.util.TreeMap<>();
            params.put("merchantId", merchantId);
            params.put("outTradeNo", orderNum);
            params.put("totalFee", String.valueOf(yuanToFen(amount)));
            params.put("body", description != null ? description : "校园订单");
            params.put("openId", user.getOpenId());
            params.put("notifyUrl", notifyUrl);
            params.put("tradeType", "JSAPI");

            // 生成MD5签名
            String sign = generateTianQueSign(params, merchantKey);
            params.put("sign", sign);

            // 调用天阙统一下单API
            java.net.http.HttpClient httpClient = java.net.http.HttpClient.newBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(10))
                    .build();
            String requestBody = OBJECT_MAPPER.writeValueAsString(params);
            java.net.http.HttpRequest httpRequest = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(tianqueApiUrl))
                    .header("Content-Type", "application/json")
                    .timeout(java.time.Duration.ofSeconds(30))
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(requestBody))
                    .build();

            java.net.http.HttpResponse<String> response = httpClient.send(httpRequest,
                    java.net.http.HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                log.error("天阙支付下单失败: orderNum={}, statusCode={}, body={}", orderNum, response.statusCode(), response.body());
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "天阙支付下单失败");
            }

            // 解析天阙返回的支付参数
            JsonNode respNode = OBJECT_MAPPER.readTree(response.body());
            String respCode = respNode.path("code").asText("");
            if (!"0".equals(respCode) && !"SUCCESS".equals(respCode)) {
                log.error("天阙支付下单业务失败: orderNum={}, resp={}", orderNum, response.body());
                throw new BusinessException(ErrorCode.PAYMENT_FAILED,
                        "天阙支付失败: " + respNode.path("msg").asText("未知错误"));
            }

            String prepayId = respNode.path("prepayId").asText("");
            String paySign = respNode.path("paySign").asText("");
            String nonceStr = IdUtils.generateId();
            String timeStamp = String.valueOf(System.currentTimeMillis() / 1000);
            String pkg = "prepay_id=" + prepayId;

            // 记录支付订单
            String effectiveOrderType = StringUtils.hasText(orderType) ? orderType : "ORDER";
            if (existing != null && existing.getPayState() != null && existing.getPayState() == PayState.PENDING.getCode()) {
                existing.setAmount(amount);
                existing.setOrderType(effectiveOrderType);
                existing.setPayType("TIANQUE");
                existing.setUpdateTime(LocalDateTime.now());
                updateById(existing);
            } else {
                PayRecord record = new PayRecord()
                        .setUserId(userId)
                        .setOrderNum(orderNum)
                        .setAmount(amount)
                        .setPayType("TIANQUE")
                        .setPayState(PayState.PENDING.getCode())
                        .setOrderType(effectiveOrderType)
                        .setCreateTime(LocalDateTime.now())
                        .setUpdateTime(LocalDateTime.now());
                save(record);
            }

            log.info("天阙支付订单创建: orderNum={}, userId={}, prepayId={}", orderNum, userId, prepayId);
            return new PaymentResult(nonceStr, paySign, timeStamp, "RSA", pkg, orderNum);

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("天阙支付下单异常，降级到微信支付: orderNum={}, err={}", orderNum, e.getMessage(), e);
            // 降级到微信支付
            return paymentByMiniApp(appId, userId, amount, orderNum, description, orderType);
        }
    }

    /**
     * BUG-P1-6: 天阙支付MD5签名生成
     */
    private String generateTianQueSign(java.util.Map<String, String> params, String merchantKey) {
        // 按key排序拼接参数
        StringBuilder sb = new StringBuilder();
        params.entrySet().stream()
                .filter(e -> e.getValue() != null && !e.getValue().isEmpty())
                .forEach(e -> sb.append(e.getKey()).append("=").append(e.getValue()).append("&"));
        // 追加商户密钥
        sb.append("key=").append(merchantKey);
        // MD5签名
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02X", b));
            }
            return hex.toString();
        } catch (Exception e) {
            log.error("天阙支付签名生成失败: {}", e.getMessage());
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "支付签名生成失败");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int refundByTianQue(BigDecimal amount, String orderNum) {
        // BUG-P1-6修复: 实现天阙退款API调用
        String merchantKey = System.getProperty("tianque.merchant-key");
        if (merchantKey == null || merchantKey.isEmpty()) {
            log.warn("天阙支付未配置商户密钥，降级到微信退款: orderNum={}", orderNum);
            return refundWithOrderNum(amount, orderNum);
        }

        try {
            // 查询原支付订单
            PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                    .eq(PayRecord::getOrderNum, orderNum), false);
            if (record == null) {
                log.warn("天阙退款失败: 订单不存在 orderNum={}", orderNum);
                return 0;
            }

            // 幂等校验
            BigDecimal alreadyRefunded = record.getRefundAmount() != null ? record.getRefundAmount() : BigDecimal.ZERO;
            BigDecimal totalAmount = record.getAmount() != null ? record.getAmount() : BigDecimal.ZERO;
            if (alreadyRefunded.compareTo(totalAmount) >= 0) {
                return 2;
            }
            if (alreadyRefunded.add(amount).compareTo(totalAmount) > 0) {
                log.warn("天阙退款失败: 退款金额超过总额 orderNum={}", orderNum);
                return 0;
            }

            // CAS原子更新退款金额
            int casAffected = baseMapper.update(null,
                    new LambdaUpdateWrapper<PayRecord>()
                            .eq(PayRecord::getId, record.getId())
                            .apply("refundAmount + {0} <= amount", amount)
                            .setSql("refundAmount = refundAmount + {0}", amount)
                            .set(PayRecord::getUpdateTime, LocalDateTime.now()));
            if (casAffected == 0) {
                return 0;
            }

            // 构建天阙退款请求
            String tianqueRefundUrl = System.getProperty("tianque.api.refund.url",
                    "https://openapi.tianque.com/api/v1/pay/refund");
            String merchantId = System.getProperty("tianque.merchant-id", weChatPayConfig.getMerchantId());

            java.util.Map<String, String> params = new java.util.TreeMap<>();
            params.put("merchantId", merchantId);
            params.put("outTradeNo", orderNum);
            params.put("refundFee", String.valueOf(yuanToFen(amount)));
            params.put("totalFee", String.valueOf(yuanToFen(totalAmount)));
            String outRefundNo = orderNum + "_R" + System.currentTimeMillis();
            params.put("outRefundNo", outRefundNo);

            String sign = generateTianQueSign(params, merchantKey);
            params.put("sign", sign);

            // 调用天阙退款API
            java.net.http.HttpClient httpClient = java.net.http.HttpClient.newBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(10))
                    .build();
            String requestBody = OBJECT_MAPPER.writeValueAsString(params);
            java.net.http.HttpRequest httpRequest = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(tianqueRefundUrl))
                    .header("Content-Type", "application/json")
                    .timeout(java.time.Duration.ofSeconds(30))
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(requestBody))
                    .build();

            java.net.http.HttpResponse<String> response = httpClient.send(httpRequest,
                    java.net.http.HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                log.error("天阙退款失败: orderNum={}, statusCode={}", orderNum, response.statusCode());
                // 退款失败，恢复退款金额
                baseMapper.update(null,
                        new LambdaUpdateWrapper<PayRecord>()
                                .eq(PayRecord::getId, record.getId())
                                .setSql("refundAmount = refundAmount - {0}", amount));
                return 0;
            }

            JsonNode respNode = OBJECT_MAPPER.readTree(response.body());
            String respCode = respNode.path("code").asText("");
            if (!"0".equals(respCode) && !"SUCCESS".equals(respCode)) {
                log.error("天阙退款业务失败: orderNum={}, resp={}", orderNum, response.body());
                baseMapper.update(null,
                        new LambdaUpdateWrapper<PayRecord>()
                                .eq(PayRecord::getId, record.getId())
                                .setSql("refundAmount = refundAmount - {0}", amount));
                return 0;
            }

            // 更新支付记录
            record.setRefundNum(outRefundNo);
            record.setPayState(PayState.REFUNDING.getCode());
            record.setUpdateTime(LocalDateTime.now());
            updateById(record);

            log.info("天阙退款请求已提交: orderNum={}, amount={}, outRefundNo={}", orderNum, amount, outRefundNo);
            return 1;

        } catch (Exception e) {
            log.error("天阙退款异常，降级到微信退款: orderNum={}, err={}", orderNum, e.getMessage(), e);
            return refundWithOrderNum(amount, orderNum);
        }
    }

    @Override
    public void validateOrderOwnership(String orderNum, String userId) {
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getOrderNum, orderNum), false);
        if (record == null) {
            throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        }
        if (record.getUserId() == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作此订单");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handleRefundSuccess(String refundNum, boolean success) {
        // SVC-003修复: refundNum 字段存储为 JSON 数组，需要兼容两种格式查找
        // 1. 先精确匹配（兼容旧格式: 单个退款号 / 提现明细号）
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getRefundNum, refundNum), false);
        if (record == null) {
            // 2. JSON 数组格式: 使用带引号的 LIKE 精确匹配，避免 order_R1 误匹配 order_R10
            record = getOne(new LambdaQueryWrapper<PayRecord>()
                    .like(PayRecord::getRefundNum, "\"" + refundNum + "\""), false);
        }
        if (record == null) {
            log.warn("退款回调: 未找到退款单号 refundNum={}", refundNum);
            return;
        }

        // SVC-004修复: 从 JSON 数组中查找退款金额，退款失败时恢复 refundAmount
        BigDecimal refundAmount = extractRefundAmount(record.getRefundNum(), refundNum);

        if (success) {
            int affected = baseMapper.update(null,
                    new LambdaUpdateWrapper<PayRecord>()
                            .eq(PayRecord::getId, record.getId())
                            .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
                            .set(PayRecord::getPayState, PayState.REFUNDED.getCode())
                            .set(PayRecord::getUpdateTime, LocalDateTime.now()));
            if (affected == 0) {
                log.info("退款回调CAS失败(已被处理): refundNum={}, orderNum={}", refundNum, record.getOrderNum());
            } else {
                log.info("退款回调处理完成(退款成功): refundNum={}, orderNum={}", refundNum, record.getOrderNum());
            }
        } else {
            // SVC-004修复: 退款失败时恢复 refundAmount（减去本次失败的退款金额）
            LambdaUpdateWrapper<PayRecord> updateWrapper = new LambdaUpdateWrapper<PayRecord>()
                    .eq(PayRecord::getId, record.getId())
                    .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
                    .set(PayRecord::getPayState, PayState.PAID.getCode())
                    .set(PayRecord::getUpdateTime, LocalDateTime.now());
            if (refundAmount != null && refundAmount.compareTo(BigDecimal.ZERO) > 0) {
                updateWrapper.setSql("refundAmount = refundAmount - {0}", refundAmount);
            }
            int affected = baseMapper.update(null, updateWrapper);
            if (affected == 0) {
                log.info("退款回调CAS失败(已被处理): refundNum={}, orderNum={}", refundNum, record.getOrderNum());
            } else {
                log.warn("退款回调处理完成(退款失败,已恢复refundAmount): refundNum={}, orderNum={}, refundAmount={}",
                        refundNum, record.getOrderNum(), refundAmount);
            }
        }
    }

    /**
     * SVC-004修复: 从 JSON 数组中查找指定退款号对应的退款金额
     */
    private BigDecimal extractRefundAmount(String refundNumField, String targetRefundNo) {
        if (!StringUtils.hasText(refundNumField)) return null;
        try {
            if (refundNumField.trim().startsWith("[")) {
                ArrayNode array = (ArrayNode) OBJECT_MAPPER.readTree(refundNumField);
                for (JsonNode node : array) {
                    String no = node.path("no").asText("");
                    if (targetRefundNo.equals(no)) {
                        return new BigDecimal(node.path("amount").asText("0"));
                    }
                }
            }
        } catch (Exception e) {
            log.warn("解析refundNum提取金额失败: {}, err={}", refundNumField, e.getMessage());
        }
        return null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handleTransferSuccess(String outBatchNo, String outDetailNo, boolean success) {
        // 提现使用 PayRecord 的 refundNum 字段存储 outDetailNo
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getRefundNum, outDetailNo), false);
        if (record == null) {
            log.warn("提现回调: 未找到明细单号 outDetailNo={}", outDetailNo);
            return;
        }

        if (success) {
            int affected = baseMapper.update(null,
                    new LambdaUpdateWrapper<PayRecord>()
                            .eq(PayRecord::getId, record.getId())
                            .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
                            .set(PayRecord::getPayState, PayState.TRANSFERRED.getCode())
                            .set(PayRecord::getUpdateTime, LocalDateTime.now()));
            if (affected == 0) {
                log.info("提现回调CAS失败(已被处理): outBatchNo={}, outDetailNo={}", outBatchNo, outDetailNo);
            } else {
                log.info("提现回调处理完成(提现成功): outBatchNo={}, outDetailNo={}", outBatchNo, outDetailNo);
            }
        } else {
            // SVC-007修复: 提现失败时退回余额到骑手钱包
            int affected = baseMapper.update(null,
                    new LambdaUpdateWrapper<PayRecord>()
                            .eq(PayRecord::getId, record.getId())
                            .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
                            .set(PayRecord::getPayState, PayState.PAID.getCode())
                            .set(PayRecord::getUpdateTime, LocalDateTime.now()));
            if (affected == 0) {
                log.info("提现回调CAS失败(已被处理): outBatchNo={}, outDetailNo={}", outBatchNo, outDetailNo);
            } else {
                log.warn("提现回调处理完成(提现失败): outBatchNo={}, outDetailNo={}", outBatchNo, outDetailNo);
                // SVC-007修复: 退回余额到骑手钱包
                try {
                    walletService.addBalanceInternal(record.getUserId(), record.getAmount(),
                            "提现失败退回余额(明细单号: " + outDetailNo + ")", "SYSTEM_TRANSFER_FAIL");
                    log.info("提现失败余额退回成功: userId={}, amount={}", record.getUserId(), record.getAmount());
                } catch (Exception e) {
                    log.error("提现失败余额退回失败(需人工补发): userId={}, amount={}, err={}",
                            record.getUserId(), record.getAmount(), e.getMessage(), e);
                }
            }
        }
    }
}
