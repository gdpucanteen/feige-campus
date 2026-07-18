package com.feige.service.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.enums.ErrandOrderState;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.entity.ErrandOrder;
import com.feige.service.entity.PayRecord;
import com.feige.service.entity.User;
import com.feige.service.mapper.PayRecordMapper;
import com.feige.service.service.ErrandOrderService;
import com.feige.service.service.PaymentService;
import com.feige.service.service.UserService;
import com.feige.service.service.WalletService;
import com.feige.service.config.WeChatPayConfig;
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
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentServiceImpl extends ServiceImpl<PayRecordMapper, PayRecord> implements PaymentService {

    private final UserService userService;
    private final WeChatPayConfig weChatPayConfig;
    private final ErrandOrderService errandOrderService;
    private final WalletService walletService;
    // 打卡支付本地化: 注入ClockIn相关依赖
    private final com.feige.service.mapper.ClockInRecordMapper clockInRecordMapper;
    @org.springframework.context.annotation.Lazy
    private final com.feige.service.service.ClockInService clockInService;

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

            // 金额转换：元 → 分（修复: 用 long 避免截断/溢出）
            Amount amountParam = new Amount();
            amountParam.setTotal((int) yuanToFen(amount));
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

            // 3. 构建退款请求 — 使用确定性 outRefundNo（基于 orderNum + 退款序号）
            // Bug#27修复: 原refundSeq仅判断alreadyRefunded>0返回0或1，导致第三次部分退款
            // 的outRefundNo与第二次冲突。改为基于已退次数(从refundNum字段推断)+1
            // refundNum格式: "wx_refund_xxx_R1" → 提取序号；若无退款记录则序号为0
            int refundSeq = 0;
            if (StringUtils.hasText(record.getRefundNum())) {
                // 尝试从已有refundNum中提取退款序号
                String refundNumStr = record.getRefundNum();
                int lastR = refundNumStr.lastIndexOf("_R");
                if (lastR > 0 && lastR + 2 < refundNumStr.length()) {
                    try {
                        refundSeq = Integer.parseInt(refundNumStr.substring(lastR + 2));
                    } catch (NumberFormatException ignored) {}
                }
            }
            // 如果已退金额>0但refundNum为空(兼容旧数据)，则序号至少为1
            if (refundSeq == 0 && alreadyRefunded.compareTo(BigDecimal.ZERO) > 0) {
                refundSeq = 1;
            }
            com.wechat.pay.java.service.refund.model.CreateRequest refundRequest =
                    new com.wechat.pay.java.service.refund.model.CreateRequest();
            refundRequest.setOutTradeNo(orderNum);
            // 确定性幂等键: orderNum + "_R" + 退款序号
            String outRefundNo = orderNum + "_R" + (refundSeq + 1);
            refundRequest.setOutRefundNo(outRefundNo);

            com.wechat.pay.java.service.refund.model.AmountReq refundAmount =
                    new com.wechat.pay.java.service.refund.model.AmountReq();
            refundAmount.setRefund(yuanToFen(amount));
            refundAmount.setTotal(yuanToFen(totalAmount));
            refundAmount.setCurrency("CNY");
            refundRequest.setAmount(refundAmount);

            // 4. 调用微信退款API (使用RefundService而非JsapiService)
            com.wechat.pay.java.service.refund.RefundService refundService = weChatPayConfig.getRefundService();
            if (refundService == null) {
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "微信支付未配置");
            }
            com.wechat.pay.java.service.refund.model.Refund refundResp = refundService.create(refundRequest);

            // 5. 更新支付记录 — 状态改为"退款中"（非"已退款"，以异步回调为准）
            record.setRefundAmount(afterRefund);
            // Bug修复: 存储outRefundNo(确定性幂等键)而非refundResp.getRefundId()(微信内部ID)
            // 原因: 退款回调返回的是out_refund_no，handleRefundSuccess通过refundNum字段查找记录
            // 如果存储微信refundId，回调时无法匹配到记录
            record.setRefundNum(outRefundNo);
            record.setPayState(PayState.REFUNDING.getCode()); // 退款中（修复: 不再立即置"已退款"，等异步回调确认）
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
            // 网络错误（连接超时/DNS失败等）——不影嘢本地记录，仅警告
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
        // 仅当当前状态为非PAID时才更新（WHERE pay_state != 1）
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<PayRecord>()
                        .eq(PayRecord::getId, record.getId())
                        .ne(PayRecord::getPayState, PayState.PAID.getCode())
                        .set(PayRecord::getPayState, PayState.PAID.getCode())
                        .set(PayRecord::getTransactionId, transactionId)
                        .set(PayRecord::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.info("支付回调CAS失败(已被并发处理): orderNum={}", outTradeNo);
            return;
        }

        // 修复审查 #0-1: 优先使用PayRecord中存储的orderType，其次从orderNum推断
        String effectiveOrderType = orderType;
        if (!StringUtils.hasText(effectiveOrderType) && record.getOrderType() != null) {
            effectiveOrderType = record.getOrderType();
        }
        if (!StringUtils.hasText(effectiveOrderType)) {
            effectiveOrderType = inferOrderType(outTradeNo);
        }
        log.info("支付回调处理: orderNum={}, transactionId={}, orderType={}", outTradeNo, transactionId, effectiveOrderType);
        fulfillBusinessOrder(outTradeNo, transactionId, record, effectiveOrderType);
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
        fulfillBusinessOrder(orderNum, transactionId, record, orderType);
    }

    private void fulfillBusinessOrder(String orderNum, String transactionId, PayRecord record, String orderType) {
        try {
            switch (orderType) {
                case "ORDER" -> {
                    ErrandOrder errandOrder = errandOrderService.getOne(
                            new LambdaQueryWrapper<ErrandOrder>()
                                    .eq(ErrandOrder::getOrderPayNumber, orderNum), false);
                    if (errandOrder != null) {
                        log.info("跑腿订单支付履约: orderNum={}, errandId={}, state={}",
                                orderNum, errandOrder.getId(), errandOrder.getOrderState());
                        // 修复R1: 支付后设置 orderState=PAID，前端可区分已支付和未支付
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
                    // 报名支付: 记录日志，前端通过 paySearchStatus 轮询确认后调用报名确认
                    log.info("报名活动支付履约: orderNum={}, userId={}, amount={}", orderNum, record.getUserId(), record.getAmount());
                }
                case "VIP" -> {
                    // VIP支付: 记录日志，用户通过 activateVip(orderNum) 接口验证支付后激活
                    log.info("VIP支付履约(等待用户调用activateVip): orderNum={}, userId={}, amount={}", orderNum, record.getUserId(), record.getAmount());
                }
                case "RECHARGE" -> {
                    // 充值支付: 直接为用户钱包加余额
                    log.info("充值支付履约: orderNum={}, userId={}, amount={}", orderNum, record.getUserId(), record.getAmount());
                    try {
                        // 2.2修复: 使用addBalanceInternal替代adjustBalance
                        // adjustBalance在WalletController上有@PreAuthorize("hasRole('ADMIN')")
                        // 支付回调无ADMIN角色，调用adjustBalance会失败
                        // addBalanceInternal是内部方法，无权限要求，changeType=5(充值入账)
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
                    // 打卡支付本地化: 支付成功后自动确认打卡
                    log.info("打卡支付履约: orderNum={}, userId={}", orderNum, record.getUserId());
                    try {
                        // 查找打卡记录并确认
                        com.feige.service.entity.ClockInRecord clockInRecord = clockInRecordMapper.selectOne(
                                new LambdaQueryWrapper<com.feige.service.entity.ClockInRecord>()
                                        .eq(com.feige.service.entity.ClockInRecord::getPayOrderNum, orderNum));
                        if (clockInRecord != null) {
                            clockInService.confirmClockIn(clockInRecord.getUserId(),
                                    clockInRecord.getActivityId(), orderNum);
                            log.info("打卡支付履约完成: orderNum={}, activityId={}, dayIndex={}",
                                    orderNum, clockInRecord.getActivityId(), clockInRecord.getDayIndex());
                        } else {
                            log.warn("打卡支付履约: 未找到打卡记录 orderNum={}", orderNum);
                        }
                    } catch (Exception e) {
                        log.error("打卡支付履约失败(不影响支付记录): orderNum={}, err={}", orderNum, e.getMessage(), e);
                    }
                }
                default -> log.info("未知订单类型支付履约: orderNum={}, orderType={}", orderNum, orderType);
            }
        } catch (Exception e) {
            log.error("支付履约失败(不影响支付记录): orderNum={}, err={}", orderNum, e.getMessage(), e);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaymentResult paymentByTianQue(String appId, String userId, BigDecimal amount,
                                           String orderNum, String description, String orderType) {
        log.warn("天阙支付暂未实现，降级到微信支付: orderNum={}", orderNum);
        return paymentByMiniApp(appId, userId, amount, orderNum, description, orderType);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int refundByTianQue(BigDecimal amount, String orderNum) {
        log.warn("天阙退款暂未实现，降级到微信退款: orderNum={}", orderNum);
        return refundWithOrderNum(amount, orderNum);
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
        // 修复V9: 退款回调解析后更新支付记录状态
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getRefundNum, refundNum), false);
        if (record == null) {
            // 退款单号可能不存在于 PayRecord 中，尝试用 orderNum 匹配
            log.warn("退款回调: 未找到退款单号 refundNum={}", refundNum);
            return;
        }
        // Bug#29修复: 使用CAS原子更新防止并发回调重复处理
        if (success) {
            int affected = baseMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<PayRecord>()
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
            int affected = baseMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<PayRecord>()
                            .eq(PayRecord::getId, record.getId())
                            .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
                            .set(PayRecord::getPayState, PayState.PAID.getCode())
                            .set(PayRecord::getUpdateTime, LocalDateTime.now()));
            if (affected == 0) {
                log.info("退款回调CAS失败(已被处理): refundNum={}, orderNum={}", refundNum, record.getOrderNum());
            } else {
                log.warn("退款回调处理完成(退款失败): refundNum={}, orderNum={}", refundNum, record.getOrderNum());
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handleTransferSuccess(String outBatchNo, String outDetailNo, boolean success) {
        // 修复V9: 提现回调更新状态
        // 提现使用 PayRecord 的 refundNum 字段存储 outDetailNo
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getRefundNum, outDetailNo), false);
        if (record == null) {
            log.warn("提现回调: 未找到明细单号 outDetailNo={}", outDetailNo);
            return;
        }
        // Bug#30修复: 使用CAS原子更新防止并发回调重复处理
        if (success) {
            int affected = baseMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<PayRecord>()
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
            int affected = baseMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<PayRecord>()
                            .eq(PayRecord::getId, record.getId())
                            .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
                            .set(PayRecord::getPayState, PayState.PAID.getCode())
                            .set(PayRecord::getUpdateTime, LocalDateTime.now()));
            if (affected == 0) {
                log.info("提现回调CAS失败(已被处理): outBatchNo={}, outDetailNo={}", outBatchNo, outDetailNo);
            } else {
                log.warn("提现回调处理完成(提现失败): outBatchNo={}, outDetailNo={}", outBatchNo, outDetailNo);
            }
        }
    }
}
