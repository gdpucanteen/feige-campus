package com.feige.service.domain.payment.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.enums.ErrandOrderState;
import com.feige.common.enums.PayState;
import com.feige.common.event.DomainEventPublisher;
import com.feige.common.event.PaymentCompletedEvent;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.entity.PaymentCompensation;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.mq.MessageProducer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.wechat.pay.java.core.Config;
import com.wechat.pay.java.service.payments.jsapi.JsapiService;
import com.wechat.pay.java.service.payments.jsapi.model.*;
import com.wechat.pay.java.service.payments.model.Transaction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import com.feige.common.utils.IdUtils;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/**
 * 支付服务实现
 *
 * P1-T1.1: createPayment 金额服务端为准，删除客户端传金额参数
 * P1-T1.2: 退款增加业务状态校验(escrowState=0才可退)+事务联动(CAS 0→2)
 * P1-T1.3: 充值入账失败落补偿表，不静默吞异常
 * P1-T1.7: 赞赏结算到作者用户钱包
 *
 * Bug #84: 降级路径添加Redis幂等Key
 * Bug #85: 虚拟支付使用单例HttpClient
 * Bug #117: MQ发送移到afterCommit回调
 * Bug #229: System.getProperty改为@Value注入
 */
@Slf4j
@Service
public class PaymentServiceImpl extends ServiceImpl<PayRecordMapper, PayRecord> implements PaymentService {

    private final UserService userService;
    private final WeChatPayConfig weChatPayConfig;
    private final ErrandOrderService errandOrderService;
    private final com.feige.service.domain.trade.service.SecondhandService secondhandService;
    private final WalletService walletService;
    private final UserWalletService userWalletService;

    // P2: 二手结算模式（平台代持/微信分账/电商收付通）— 可缺省依赖（单测无需注入，默认平台代持）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.payment.service.SecondhandSettlementService settlementService;
    private final PaymentCompensationService paymentCompensationService;
    private final DomainEventPublisher eventPublisher;
    private final MessageProducer messageProducer;
    private final ObjectMapper objectMapper;
    private final VirtualPaymentComplianceService virtualPaymentComplianceService;
    private final StringRedisTemplate stringRedisTemplate;
    private final com.feige.service.domain.user.service.MinorProtectionService minorProtectionService;

    public PaymentServiceImpl(UserService userService,
                              WeChatPayConfig weChatPayConfig,
                              ErrandOrderService errandOrderService,
                              @Lazy com.feige.service.domain.trade.service.SecondhandService secondhandService,
                              WalletService walletService,
                              UserWalletService userWalletService,
                              PaymentCompensationService paymentCompensationService,
                              DomainEventPublisher eventPublisher,
                              MessageProducer messageProducer,
                              ObjectMapper objectMapper,
                              VirtualPaymentComplianceService virtualPaymentComplianceService,
                              StringRedisTemplate stringRedisTemplate,
                              com.feige.service.domain.user.service.MinorProtectionService minorProtectionService) {
        this.userService = userService;
        this.weChatPayConfig = weChatPayConfig;
        this.errandOrderService = errandOrderService;
        this.secondhandService = secondhandService;
        this.walletService = walletService;
        this.userWalletService = userWalletService;
        this.paymentCompensationService = paymentCompensationService;
        this.eventPublisher = eventPublisher;
        this.messageProducer = messageProducer;
        this.objectMapper = objectMapper;
        this.virtualPaymentComplianceService = virtualPaymentComplianceService;
        this.stringRedisTemplate = stringRedisTemplate;
        this.minorProtectionService = minorProtectionService;
    }

    /**
     * AI积分(资源点)充值履约依赖 — 字段注入避免改动既有构造器签名(多处单测按13参构造)。
     * AITokenService 不反向依赖支付模块，无循环依赖风险。
     */
    @org.springframework.beans.factory.annotation.Autowired
    private com.feige.service.domain.ai.service.AITokenService aiTokenService;

    /**
     * 功能A(组局付费真代收): 组局履约依赖 — 字段注入避免改动既有构造器签名(多处单测按13参构造)。
     * 无循环依赖: PartyServiceImpl 仅依赖 PayRecordService(经门面查支付记录)，
     * 不反向依赖 PaymentService。
     */
    @org.springframework.beans.factory.annotation.Autowired
    private com.feige.service.domain.social.service.PartyService partyService;

    /**
     * F-1修复(dim-consistency): SIGNUP 下单报价依赖 — 字段注入避免改动既有构造器签名(多处单测按13参构造)。
     * 无循环依赖: SignUpServiceImpl 仅依赖 PayRecordService 门面，不反向依赖 PaymentService。
     */
    @org.springframework.beans.factory.annotation.Autowired
    private com.feige.service.domain.social.service.SignUpService signUpService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.social.service.ClockInService clockInService;

    /**
     * V8-R1修复(dim-offensive A-1, P0): VIP 退款权益回收依赖 — 字段注入避免改动既有构造器签名(多处单测按13参构造)。
     * VipServiceImpl 构造器反向依赖 PaymentService(超额差额退款)，与 SecondhandService 同款
     * 循环依赖用 @Lazy 代理打破（同类既有先例: 构造器 @Lazy SecondhandService）。
     */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.feige.service.domain.user.service.VipService vipService;

    /**
     * V8-R1修复(dim-offensive A-3, P1): 退款积分冲销依赖 — 字段注入避免改动既有构造器签名。
     * ScoreRecordService 不反向依赖支付模块，无循环依赖。
     */
    @org.springframework.beans.factory.annotation.Autowired
    private com.feige.service.domain.social.service.ScoreRecordService scoreRecordService;

    /**
     * 可观测性审计 C2-1: 支付回调计数指标 — 字段注入(required=false)避免改动既有13参构造器。
     * 单测未注入时保持 null，打点处判空跳过，不影响业务语义。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.config.BusinessMetrics businessMetrics;

    @org.springframework.beans.factory.annotation.Value("${server.base-url:}")
    private String serverBaseUrl;

    @org.springframework.beans.factory.annotation.Value("${tianque.merchant-key:}")
    private String tianqueMerchantKey;

    @org.springframework.beans.factory.annotation.Value("${tianque.api.url:https://openapi.tianque.com/api/v1/pay/unifiedOrder}")
    private String tianqueApiUrl;

    @org.springframework.beans.factory.annotation.Value("${tianque.merchant-id:}")
    private String tianqueMerchantId;

    @org.springframework.beans.factory.annotation.Value("${tianque.notify.url:/v1/payment/paySuccess}")
    private String tianqueNotifyUrl;

    @org.springframework.beans.factory.annotation.Value("${tianque.api.refund.url:https://openapi.tianque.com/api/v1/pay/refund}")
    private String tianqueRefundUrl;

    @org.springframework.beans.factory.annotation.Value("${wechat.virtual.notify-url:}")
    private String virtualNotifyUrl;

    /**
     * Bug #85: 虚拟支付复用单例HttpClient（避免每次请求新建连接）
     */
    private static final java.net.http.HttpClient SHARED_HTTP_CLIENT =
            java.net.http.HttpClient.newBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(10))
                    .build();

    /**
     * D3-03: refundNum 安全长度上限（字符）。
     * 列宽已由 V33 迁移扩至 VARCHAR(512)，此处留出余量做写入前防御：
     * 拼接后超过该长度即降级为"仅存最新一笔"格式，避免任何渠道受理后的本地 UPDATE 溢出回滚。
     */
    private static final int REFUND_NUM_MAX_LEN = 500;

    // ==================== P1-T1.1: 创建支付（金额服务端为准） ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaymentResult createPayment(String appId, String userId, String bizType, String bizId,
                                       BigDecimal clientAmount, String description) {
        if (!StringUtils.hasText(bizType)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "业务类型不能为空");
        }

        // T2.2: 虚拟商品路由由 Controller 层完成（createPayment 返回 PaymentResult，
        // createVirtualPayment 返回 VirtualPaymentResult，类型不同）
        // 铁律 — 普通支付路径中虚拟商品零残留，Controller 按 bizType 路由到正确方法

        // P1-T1.1: 金额服务端为准，按 bizType 反查业务表得到服务端金额
        BigDecimal serverAmount;
        String orderNum = IdUtils.generateOrderedId();
        String relatedId = bizId;

        switch (bizType) {
            case "SECONDHAND" -> {
                if (!StringUtils.hasText(bizId)) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "二手商品ID不能为空");
                }
                var item = secondhandService.getById(bizId);
                if (item == null) {
                    throw new BusinessException(ErrorCode.NOT_FOUND, "二手商品不存在");
                }
                if (item.getOrderCost() == null || item.getOrderCost().compareTo(BigDecimal.ZERO) <= 0) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "二手商品价格异常");
                }
                // P0-2修复: 校验下单人与商品状态 — 只有下单人(orderState=1且applicantId=userId)才能付款
                if (item.getOrderState() == null || item.getOrderState() != 1) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "商品状态不允许支付（非待支付状态）");
                }
                if (!StringUtils.hasText(item.getApplicantId()) || !item.getApplicantId().equals(userId)) {
                    throw new BusinessException(ErrorCode.FORBIDDEN, "无权为他人订单支付");
                }
                serverAmount = item.getOrderCost();
                // 关联订单号到二手商品
                if (StringUtils.hasText(item.getOrderPayNumber())) {
                    PayRecord existingOrder = getOne(new LambdaQueryWrapper<PayRecord>()
                            .eq(PayRecord::getOrderNum, item.getOrderPayNumber()), false);
                    if (existingOrder != null && userId.equals(existingOrder.getUserId())) {
                        if (java.util.Objects.equals(PayState.PAID.getCode(), existingOrder.getPayState())) {
                            throw new BusinessException(ErrorCode.ORDER_ALREADY_PAID, "订单已支付，请勿重复操作");
                        }
                        if (java.util.Objects.equals(PayState.PENDING.getCode(), existingOrder.getPayState())) {
                            orderNum = item.getOrderPayNumber();
                        }
                    }
                }
                if (!orderNum.equals(item.getOrderPayNumber())) {
                    boolean claimed = secondhandService.update(new LambdaUpdateWrapper<com.feige.service.domain.trade.entity.Secondhand>()
                            .eq(com.feige.service.domain.trade.entity.Secondhand::getId, bizId)
                            .eq(com.feige.service.domain.trade.entity.Secondhand::getApplicantId, userId)
                            .isNull(com.feige.service.domain.trade.entity.Secondhand::getOrderPayNumber)
                            .set(com.feige.service.domain.trade.entity.Secondhand::getOrderPayNumber, orderNum));
                    if (!claimed) {
                        throw new BusinessException(ErrorCode.CONFLICT, "订单正在支付中，请勿重复提交");
                    }
                }
            }
            case "RECHARGE", "ADMIRE" -> {
                if (clientAmount == null || clientAmount.compareTo(BigDecimal.ZERO) <= 0) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "金额必须大于0");
                }
                if (clientAmount.compareTo(new BigDecimal("10000")) > 0) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "金额不能超过10000元");
                }
                serverAmount = clientAmount;
            }
            case "ERRAND" -> {
                // D3-06修复(a): 跑腿支付闭环第一环 — 下单时以 CAS 认领方式回写 ErrandOrder.orderPayNumber，
                // 支付回调 fulfillBusinessOrder 才能（按 orderPayNumber）定位并推进跑腿单 PENDING→PAID。
                // 此前全仓只有未接线的 Saga 写过该字段，跑腿单支付后永远停在 PENDING，接单大厅永久为空。
                if (!StringUtils.hasText(bizId)) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "跑腿订单ID不能为空");
                }
                var errand = errandOrderService.getById(bizId);
                if (errand == null) {
                    throw new BusinessException(ErrorCode.NOT_FOUND, "跑腿订单不存在");
                }
                if (errand.getOrderCost() == null || errand.getOrderCost().compareTo(BigDecimal.ZERO) <= 0) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "跑腿订单费用异常");
                }
                // 仅待支付(PENDING)订单可发起支付（CAS 同步约束，与超时取消任务互斥）
                if (errand.getOrderState() == null
                        || errand.getOrderState() != ErrandOrderState.PENDING.getCode()) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "跑腿订单状态不允许支付（非待支付状态）");
                }
                // 仅发布者本人可为订单支付
                if (!StringUtils.hasText(errand.getPublisherId()) || !errand.getPublisherId().equals(userId)) {
                    throw new BusinessException(ErrorCode.FORBIDDEN, "无权为他人订单支付");
                }
                serverAmount = errand.getOrderCost();
                // 幂等: 已有支付单号时复用原订单号（同二手模式），防止重复下单产生多个支付单
                if (StringUtils.hasText(errand.getOrderPayNumber())) {
                    PayRecord existingOrder = getOne(new LambdaQueryWrapper<PayRecord>()
                            .eq(PayRecord::getOrderNum, errand.getOrderPayNumber()), false);
                    if (existingOrder != null && userId.equals(existingOrder.getUserId())) {
                        if (java.util.Objects.equals(PayState.PAID.getCode(), existingOrder.getPayState())) {
                            throw new BusinessException(ErrorCode.ORDER_ALREADY_PAID, "订单已支付，请勿重复操作");
                        }
                        if (java.util.Objects.equals(PayState.PENDING.getCode(), existingOrder.getPayState())) {
                            orderNum = errand.getOrderPayNumber();
                        }
                    }
                }
                if (!orderNum.equals(errand.getOrderPayNumber())) {
                    // CAS 认领: 仅 PENDING 且未被认领时写入，防并发重复认领/串单
                    boolean claimed = errandOrderService.update(new LambdaUpdateWrapper<ErrandOrder>()
                            .eq(ErrandOrder::getId, bizId)
                            .eq(ErrandOrder::getOrderState, ErrandOrderState.PENDING.getCode())
                            .eq(ErrandOrder::getPublisherId, userId)
                            .isNull(ErrandOrder::getOrderPayNumber)
                            .set(ErrandOrder::getOrderPayNumber, orderNum));
                    if (!claimed) {
                        throw new BusinessException(ErrorCode.CONFLICT, "订单正在支付中，请勿重复提交");
                    }
                }
            }
            case "PARTY" -> {
                // V5-R1-4修复(P2): PARTY 无业务认领列（Party 表无 orderPayNumber，V36 注释明示），
                // 查询式幂等对并发双击不设防（两请求都查不到 PENDING 时各生成不同 orderNum、
                // 各建一笔可支付 PENDING 单）。加 Redis SETNX 互斥（30s TTL 兜底），
                // 事务结束后（afterCompletion）释放；拿不到锁提示已有进行中的支付。
                acquireCreateLock("PARTY", bizId, userId);
                // 功能A(组局付费真代收): 金额服务端取组局每人费用(price 语义=每人费用)，
                // 同用户同组局已有 PENDING 支付单时复用原订单号（幂等，避免重复下单）
                PartyPaymentQuote quote = quotePartyPayment(bizId, userId);
                if (StringUtils.hasText(quote.reusableOrderNum())) {
                    orderNum = quote.reusableOrderNum();
                }
                serverAmount = quote.perPersonAmount();
            }
            case "SIGNUP" -> {
                // F-1修复(dim-consistency): 报名活动押金服务端取价 — 客户端金额一律忽略，
                // 堵住 default 分支信任 clientAmount 的"0.01 元低价 PAID 单锁名额"资损口子。
                // 免费活动(deposit<=0)无需支付，直接拒绝建单（报名不走支付单）。
                // V5-R1-4同款: SIGNUP 无业务认领列，Redis SETNX 互斥防并发双击双单。
                acquireCreateLock("SIGNUP", bizId, userId);
                SignUpPaymentQuote quote = quoteSignUpPayment(bizId, userId);
                if (StringUtils.hasText(quote.reusableOrderNum())) {
                    orderNum = quote.reusableOrderNum();
                }
                serverAmount = quote.deposit();
            }
            default -> {
                if (clientAmount == null || clientAmount.compareTo(BigDecimal.ZERO) <= 0) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "金额必须大于0");
                }
                serverAmount = clientAmount;
            }
        }

        // 未成年人支付限制(r04-BUG-5 接线): 青少年模式下校验禁用时段与单笔/单日限额，仅未成年人生效
        validateMinorPayment(userId, serverAmount);

        return executeWeChatPayment(appId, userId, serverAmount, orderNum, description, bizType, relatedId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaymentResult createPaymentByTianQue(String appId, String userId, String bizType, String bizId,
                                                 BigDecimal clientAmount, String description) {
        // Bug #229: 使用@Value注入替代System.getProperty
        String merchantKey = tianqueMerchantKey;
        if (merchantKey == null || merchantKey.isEmpty()) {
            log.warn("天阙支付未配置商户密钥，降级到微信支付: bizType={}", bizType);
            // Bug #84: 降级路径添加Redis幂等Key，防止降级后重复创建订单
            // BUG-14修复: RECHARGE/ADMIRE 等无 bizId 的类型原先共享 "bizType:null:userId" 一个 key，
            // 且成功后不清理，导致降级期间同用户 24h 内第二次充值被误拒。
            // 改为: bizId 为空时使用随机串（幂等保护仅对有真实业务ID的类型有意义），成功后删除 key。
            String idempotentKey = "pay:idempotent:" + bizType + ":"
                    + (StringUtils.hasText(bizId) ? bizId : java.util.UUID.randomUUID()) + ":" + userId;
            Boolean absent = stringRedisTemplate.opsForValue().setIfAbsent(idempotentKey, "1", Duration.ofHours(24));
            if (Boolean.FALSE.equals(absent)) {
                throw new BusinessException(ErrorCode.ORDER_ALREADY_PAID, "订单正在处理中，请勿重复提交");
            }
            try {
                PaymentResult degradeResult = createPayment(appId, userId, bizType, bizId, clientAmount, description);
                // BUG-14修复: 成功后清除幂等标记，允许后续正常支付
                stringRedisTemplate.delete(idempotentKey);
                return degradeResult;
            } catch (Exception e) {
                // 降级失败时清除幂等标记，允许重试
                stringRedisTemplate.delete(idempotentKey);
                throw e;
            }
        }

        if (!StringUtils.hasText(bizType)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "业务类型不能为空");
        }

        // P1-T1.1: 金额服务端为准
        BigDecimal serverAmount;
        String orderNum = IdUtils.generateOrderedId();
        String relatedId = bizId;

        if ("SECONDHAND".equals(bizType)) {
            if (!StringUtils.hasText(bizId)) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "二手商品ID不能为空");
            }
            var item = secondhandService.getById(bizId);
            if (item == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "二手商品不存在");
            }
            // P0-2修复: 校验下单人与商品状态
            if (item.getOrderState() == null || item.getOrderState() != 1) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "商品状态不允许支付（非待支付状态）");
            }
            if (!StringUtils.hasText(item.getApplicantId()) || !item.getApplicantId().equals(userId)) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权为他人订单支付");
            }
            if (item.getOrderCost() == null || item.getOrderCost().compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "二手商品价格异常");
            }
            serverAmount = item.getOrderCost();
            if (StringUtils.hasText(item.getOrderPayNumber())) {
                PayRecord existingOrder = getOne(new LambdaQueryWrapper<PayRecord>()
                        .eq(PayRecord::getOrderNum, item.getOrderPayNumber()), false);
                if (existingOrder != null && userId.equals(existingOrder.getUserId())) {
                    if (java.util.Objects.equals(PayState.PAID.getCode(), existingOrder.getPayState())) {
                        throw new BusinessException(ErrorCode.ORDER_ALREADY_PAID, "订单已支付，请勿重复操作");
                    }
                    if (java.util.Objects.equals(PayState.PENDING.getCode(), existingOrder.getPayState())) {
                        orderNum = item.getOrderPayNumber();
                    }
                }
            }
            if (!orderNum.equals(item.getOrderPayNumber())) {
                boolean claimed = secondhandService.update(new LambdaUpdateWrapper<com.feige.service.domain.trade.entity.Secondhand>()
                        .eq(com.feige.service.domain.trade.entity.Secondhand::getId, bizId)
                        .eq(com.feige.service.domain.trade.entity.Secondhand::getApplicantId, userId)
                        .isNull(com.feige.service.domain.trade.entity.Secondhand::getOrderPayNumber)
                        .set(com.feige.service.domain.trade.entity.Secondhand::getOrderPayNumber, orderNum));
                if (!claimed) {
                    throw new BusinessException(ErrorCode.CONFLICT, "订单正在支付中，请勿重复提交");
                }
            }
        } else if ("ERRAND".equals(bizType)) {
            // D3-06修复(a): 天阙主路径同样完成跑腿单认领（金额服务端为准 + CAS 回写 orderPayNumber），
            // 下方降级到微信的路径复用已认领的 orderNum，不再二次认领
            if (!StringUtils.hasText(bizId)) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "跑腿订单ID不能为空");
            }
            var errand = errandOrderService.getById(bizId);
            if (errand == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "跑腿订单不存在");
            }
            if (errand.getOrderCost() == null || errand.getOrderCost().compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "跑腿订单费用异常");
            }
            if (errand.getOrderState() == null
                    || errand.getOrderState() != ErrandOrderState.PENDING.getCode()) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "跑腿订单状态不允许支付（非待支付状态）");
            }
            if (!StringUtils.hasText(errand.getPublisherId()) || !errand.getPublisherId().equals(userId)) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权为他人订单支付");
            }
            serverAmount = errand.getOrderCost();
            if (StringUtils.hasText(errand.getOrderPayNumber())) {
                PayRecord existingOrder = getOne(new LambdaQueryWrapper<PayRecord>()
                        .eq(PayRecord::getOrderNum, errand.getOrderPayNumber()), false);
                if (existingOrder != null && userId.equals(existingOrder.getUserId())) {
                    if (java.util.Objects.equals(PayState.PAID.getCode(), existingOrder.getPayState())) {
                        throw new BusinessException(ErrorCode.ORDER_ALREADY_PAID, "订单已支付，请勿重复操作");
                    }
                    if (java.util.Objects.equals(PayState.PENDING.getCode(), existingOrder.getPayState())) {
                        orderNum = errand.getOrderPayNumber();
                    }
                }
            }
            if (!orderNum.equals(errand.getOrderPayNumber())) {
                boolean claimed = errandOrderService.update(new LambdaUpdateWrapper<ErrandOrder>()
                        .eq(ErrandOrder::getId, bizId)
                        .eq(ErrandOrder::getOrderState, ErrandOrderState.PENDING.getCode())
                        .eq(ErrandOrder::getPublisherId, userId)
                        .isNull(ErrandOrder::getOrderPayNumber)
                        .set(ErrandOrder::getOrderPayNumber, orderNum));
                if (!claimed) {
                    throw new BusinessException(ErrorCode.CONFLICT, "订单正在支付中，请勿重复提交");
                }
            }
        } else if ("PARTY".equals(bizType)) {
            // 功能A(组局付费真代收): 天阙主路径同样以服务端组局每人费用为准，
            // 防止落入 default 分支后信任客户端金额（资损口子）；下方微信降级路径复用已报价 orderNum。
            // V5-R1-4修复: 与微信主路径同款 Redis SETNX 互斥，防并发双击双单
            acquireCreateLock("PARTY", bizId, userId);
            PartyPaymentQuote quote = quotePartyPayment(bizId, userId);
            if (StringUtils.hasText(quote.reusableOrderNum())) {
                orderNum = quote.reusableOrderNum();
            }
            serverAmount = quote.perPersonAmount();
        } else if ("SIGNUP".equals(bizType)) {
            // F-1修复(dim-consistency): 天阙主路径同样以服务端活动押金为准，
            // 防止落入 default 分支后信任客户端金额（与微信主路径同款互斥锁与报价）
            acquireCreateLock("SIGNUP", bizId, userId);
            SignUpPaymentQuote quote = quoteSignUpPayment(bizId, userId);
            if (StringUtils.hasText(quote.reusableOrderNum())) {
                orderNum = quote.reusableOrderNum();
            }
            serverAmount = quote.deposit();
        } else {
            if (clientAmount == null || clientAmount.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "金额必须大于0");
            }
            serverAmount = clientAmount;
        }

        // 未成年人支付限制(r04-BUG-5 接线): 覆盖天阙主路径与其后的微信降级路径
        validateMinorPayment(userId, serverAmount);

        try {
            return executeTianQuePayment(appId, userId, serverAmount, orderNum, description, bizType, relatedId, merchantKey);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("天阙支付异常，降级到微信支付: orderNum={}, err={}", orderNum, e.getMessage(), e);
            // The business order has already been claimed and its amount validated above.
            // Re-entering createPayment performs a second CAS claim and rejects this fallback.
            return executeWeChatPayment(appId, userId, serverAmount, orderNum, description, bizType, relatedId);
        }
    }

    /**
     * 内部服务方法 — 供其他 Service 直接调用（如 ClockInServiceImpl）
     * 金额和订单号由调用方（服务端）提供，不走 HTTP 端点
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaymentResult paymentByMiniApp(String appId, String userId, BigDecimal amount,
                                           String orderNum, String description, String orderType) {
        // 未成年人支付限制(r04-BUG-5 接线): 内部下单入口同样生效（打卡等虚拟商品）
        validateMinorPayment(userId, amount);
        return executeWeChatPayment(appId, userId, amount, orderNum, description, orderType, null);
    }

    /**
     * 内部服务方法 — 天阙渠道（供 Fallback）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaymentResult paymentByTianQue(String appId, String userId, BigDecimal amount,
                                           String orderNum, String description, String orderType) {
        // 未成年人支付限制(r04-BUG-5 接线)
        validateMinorPayment(userId, amount);
        // Bug #229: 使用@Value注入替代System.getProperty
        String merchantKey = tianqueMerchantKey;
        if (merchantKey == null || merchantKey.isEmpty()) {
            return paymentByMiniApp(appId, userId, amount, orderNum, description, orderType);
        }
        try {
            return executeTianQuePayment(appId, userId, amount, orderNum, description, orderType, null, merchantKey);
        } catch (Exception e) {
            log.error("天阙支付异常，降级到微信支付: orderNum={}, err={}", orderNum, e.getMessage(), e);
            return paymentByMiniApp(appId, userId, amount, orderNum, description, orderType);
        }
    }

    // ==================== T2.2: 虚拟支付合规通道 ====================

    /**
     * T2.2: 创建虚拟支付订单（微信虚拟支付合规通道）
     *
     * 虚拟商品（VIP/AI积分/赞赏）走微信虚拟支付，不走普通JSAPI支付。
     * 微信虚拟支付使用 /v3/ee/pay/transactions/native 接口下单，
     * 小程序端调用 wx.requestVirtualPayment（非 wx.requestPayment）。
     *
     * 金额规则:
     * - 微信虚拟支付金额单位为"分"（1元=100分），但虚拟支付要求使用"虚拟支付分"（1元=10分）
     * - 最低金额: 1元（10虚拟支付分），最高金额: 10000元（100000虚拟支付分）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public VirtualPaymentResult createVirtualPayment(String appId, String userId, String bizType, String bizId,
                                                      BigDecimal clientAmount, String description) {
        if (!StringUtils.hasText(bizType)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "业务类型不能为空");
        }

        String normalizedBizType = bizType.toLowerCase();
        if (!virtualPaymentComplianceService.isVirtual(normalizedBizType)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "非虚拟商品不允许走虚拟支付通道: bizType=" + bizType);
        }

        if (clientAmount == null || clientAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "金额必须大于0");
        }
        if (clientAmount.compareTo(new BigDecimal("10000")) > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "虚拟支付金额不能超过10000元");
        }

        // 未成年人支付限制(r04-BUG-5 接线): VIP/AI积分/赞赏等虚拟商品是未成年人保护核心场景
        validateMinorPayment(userId, clientAmount);

        User user = userService.getPublicUserInfo(userId);
        if (user == null || !StringUtils.hasText(user.getOpenId())) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND, "用户不存在或未绑定微信");
        }

        String orderNum = IdUtils.generateOrderedId();
        String relatedId = bizId;

        // 虚拟支付金额: 1元 = 10虚拟支付分
        int virtualAmount = clientAmount.multiply(new BigDecimal("10"))
                .setScale(0, RoundingMode.HALF_UP).intValueExact();

        try {
            // 构建微信虚拟支付下单请求
            // 微信虚拟支付 API: POST /v3/ee/pay/transactions/native
            String virtualPayUrl = "https://api.mch.weixin.qq.com/v3/ee/pay/transactions/native";

            String merchantId = weChatPayConfig.getMerchantId();
            String apiV3Key = weChatPayConfig.getApiV3Key();
            Config sdkConfig = weChatPayConfig.getSdkConfig();
            if (sdkConfig == null) {
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "微信支付SDK未初始化，无法创建虚拟支付订单");
            }

            // 构建请求体
            var requestBodyNode = objectMapper.createObjectNode();
            requestBodyNode.put("appid", appId);
            requestBodyNode.put("mchid", merchantId);
            requestBodyNode.put("description", description != null ? description : "虚拟商品");
            requestBodyNode.put("out_trade_no", orderNum);
            // P0修复: notify_url 必须是完整URL（微信回调不支持相对路径）
            // Bug #229: 使用@Value注入替代System.getProperty
            String notifyUrl = virtualNotifyUrl;
            if (!StringUtils.hasText(notifyUrl)) {
                notifyUrl = serverBaseUrl + "/v1/payment/virtual/callback";
            }
            requestBodyNode.put("notify_url", notifyUrl);

            var amountNode = requestBodyNode.putObject("amount");
            amountNode.put("total", virtualAmount);
            amountNode.put("currency", "CNY");

            var payerNode = requestBodyNode.putObject("payer");
            payerNode.put("openid", user.getOpenId());

            // P0修复: 使用SDK的HttpClient发送签名请求（而非手写非法Authorization头）
            String requestBody = objectMapper.writeValueAsString(requestBodyNode);

            // 使用SDK配置好的HttpClient（包含合法签名、超时等）
            com.wechat.pay.java.core.RSAAutoCertificateConfig rsaConfig =
                    (com.wechat.pay.java.core.RSAAutoCertificateConfig) sdkConfig;
            // Bug #85: 使用SDK配置好的HttpClient（签名、超时等由SDK管理）
            com.wechat.pay.java.core.http.HttpClient httpClient =
                    new com.wechat.pay.java.core.http.DefaultHttpClientBuilder()
                            .config(rsaConfig)
                            .build();

            com.wechat.pay.java.core.http.JsonRequestBody jsonBody =
                    new com.wechat.pay.java.core.http.JsonRequestBody.Builder()
                            .body(requestBody)
                            .build();

            com.wechat.pay.java.core.http.HttpRequest httpRequest =
                    new com.wechat.pay.java.core.http.HttpRequest.Builder()
                            .httpMethod(com.wechat.pay.java.core.http.HttpMethod.POST)
                            .url(virtualPayUrl)
                            .body(jsonBody)
                            .build();

            com.wechat.pay.java.core.http.HttpResponse<com.wechat.pay.java.core.http.JsonResponseBody> response =
                    httpClient.execute(httpRequest, com.wechat.pay.java.core.http.JsonResponseBody.class);

            JsonNode respNode = objectMapper.readTree(response.getServiceResponse().getBody());

            // respNode 已在上面赋值
            String prepayId = respNode.path("prepay_id").asText("");
            if (!StringUtils.hasText(prepayId)) {
                // V3-R1-5修复: 微信返回的 message 原文只进日志，不透给用户
                String channelMessage = respNode.path("message").asText("未知错误");
                log.error("虚拟支付下单被渠道拒绝: orderNum={}, channelMessage={}", orderNum, channelMessage);
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "虚拟支付下单失败，请稍后重试");
            }

            // 生成虚拟支付签名参数
            String nonceStr = IdUtils.generateOrderedId();
            String timeStamp = String.valueOf(System.currentTimeMillis() / 1000);
            String pkg = "prepay_id=" + prepayId;

            // 虚拟支付的签名方式与普通JSAPI不同，使用微信虚拟支付签名算法
            // 签名串: appId,timeStamp,nonceStr,prepayId
            String paySign = generateVirtualPaySign(appId, timeStamp, nonceStr, prepayId, apiV3Key);

            // 记录支付订单（标记 payType=VIRTUAL）
            PayRecord record = new PayRecord()
                    .setUserId(userId)
                    .setOrderNum(orderNum)
                    .setAmount(clientAmount)
                    .setPayType("VIRTUAL")
                    .setPayState(PayState.PENDING.getCode())
                    .setOrderType(bizType.toUpperCase())
                    .setRelatedId(relatedId)
                    .setCreateTime(LocalDateTime.now())
                    .setUpdateTime(LocalDateTime.now());
            save(record);

            log.info("T2.2: 虚拟支付订单创建: orderNum={}, userId={}, bizType={}, virtualAmount={}",
                    orderNum, userId, bizType, virtualAmount);

            return new VirtualPaymentResult(nonceStr, paySign, timeStamp, "RSA", pkg,
                    orderNum, "virtual", virtualAmount, bizType);

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("T2.2: 虚拟支付下单失败: orderNum={}, userId={}, err={}", orderNum, userId, e.getMessage(), e);
            // V3-R1-5修复: 渠道 SDK 异常原文只进日志，用户文案固定
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "虚拟支付下单失败，请稍后重试");
        }
    }

    /**
     * T2.2: 虚拟支付签名生成
     * 微信虚拟支付签名串: appId\ntimeStamp\nnonceStr\nprepayId\n
     * 使用商户APIv3密钥做HMAC-SHA256签名
     */
    private String generateVirtualPaySign(String appId, String timeStamp, String nonceStr,
                                           String prepayId, String apiV3Key) {
        try {
            String signStr = appId + "\n" + timeStamp + "\n" + nonceStr + "\n" + prepayId + "\n";
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(apiV3Key.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(signStr.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.Base64.getEncoder().encodeToString(hash);
        } catch (Exception e) {
            log.error("虚拟支付签名生成失败: {}", e.getMessage(), e);
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "虚拟支付签名生成失败");
        }
    }

    /**
     * T2.2: 虚拟支付回调处理
     * 虚拟支付回调与普通支付回调不同:
     * - 回调签名验证使用微信虚拟支付专属密钥
     * - 回调格式使用虚拟支付专属字段
     * - 业务履约逻辑复用 fulfillBusinessOrder（按 orderType 路由）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handleVirtualPaySuccess(String outTradeNo, String transactionId, String orderType) {
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getOrderNum, outTradeNo), false);
        if (record == null) {
            log.warn("T2.2: 虚拟支付回调: 订单不存在 orderNum={}", outTradeNo);
            return;
        }

        // 幂等: 已支付直接返回
        if (record.getPayState() != null && record.getPayState() == PayState.PAID.getCode()) {
            log.info("T2.2: 虚拟支付回调: 订单已处理 orderNum={}", outTradeNo);
            return;
        }

        // CAS 原子更新支付状态
        // BUG-5修复: 守卫由 ne(PAID) 改为 eq(PENDING) — 仅允许 PENDING→PAID 唯一合法跃迁，
        // 防止回调重投把 REFUNDING/REFUNDED 等终态非法回写为 PAID 并重复履约
        int affected = baseMapper.update(null,
                new LambdaUpdateWrapper<PayRecord>()
                        .eq(PayRecord::getId, record.getId())
                        .eq(PayRecord::getPayState, PayState.PENDING.getCode())
                        .set(PayRecord::getPayState, PayState.PAID.getCode())
                        .set(PayRecord::getTransactionId, transactionId)
                        .set(PayRecord::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.info("T2.2: 虚拟支付回调CAS失败(已被并发处理): orderNum={}", outTradeNo);
            return;
        }

        String effectiveOrderType = StringUtils.hasText(orderType) ? orderType : record.getOrderType();
        if (!StringUtils.hasText(effectiveOrderType)) {
            effectiveOrderType = inferOrderType(outTradeNo);
        }

        log.info("T2.2: 虚拟支付回调处理: orderNum={}, transactionId={}, orderType={}",
                outTradeNo, transactionId, effectiveOrderType);

        // 复用普通履约逻辑（按 orderType 路由到 VIP/ADMIRE/RECHARGE 等）
        fulfillBusinessOrder(outTradeNo, transactionId, record, effectiveOrderType, false);
        log.info("T2.2: 虚拟支付回调处理完成: orderNum={}", outTradeNo);
    }

    /**
     * 执行微信JSAPI支付
     */
    private PaymentResult executeWeChatPayment(String appId, String userId, BigDecimal amount,
                                                String orderNum, String description, String orderType, String relatedId) {
        try {
            if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "支付金额必须大于0");
            }

            User user = userService.getPublicUserInfo(userId);
            if (user == null || !StringUtils.hasText(user.getOpenId())) {
                throw new BusinessException(ErrorCode.USER_NOT_FOUND, "用户不存在或未绑定微信");
            }

            // 幂等: 同 orderNum 已有已支付记录则拒绝
            PayRecord existing = getOne(new LambdaQueryWrapper<PayRecord>()
                    .eq(PayRecord::getOrderNum, orderNum)
                    .orderByDesc(PayRecord::getCreateTime), false);
            if (existing != null && existing.getPayState() != null && existing.getPayState() == PayState.PAID.getCode()) {
                throw new BusinessException(ErrorCode.ORDER_ALREADY_PAID, "订单已支付，请勿重复支付");
            }

            PrepayRequest request = new PrepayRequest();
            request.setAppid(appId);
            request.setMchid(weChatPayConfig.getMerchantId());
            request.setDescription(description);
            request.setOutTradeNo(orderNum);

            long totalFen = yuanToFen(amount);
            if (totalFen > Integer.MAX_VALUE) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "支付金额超出最大限制");
            }
            Amount amountParam = new Amount();
            amountParam.setTotal((int) totalFen);
            request.setAmount(amountParam);

            Payer payer = new Payer();
            payer.setOpenid(user.getOpenId());
            request.setPayer(payer);

            // P2: 二手闲置微信分账模式 —— 下单时声明 profit_sharing=true，支付后资金冻结待分账
            if ("SECONDHAND".equals(orderType)
                    && settlementService != null
                    && com.feige.service.domain.payment.service.SecondhandSettlementService.MODE_PROFIT_SHARING
                            .equals(settlementService.getMode())) {
                SettleInfo settleInfo = new SettleInfo(); // payments.jsapi.model.SettleInfo
                settleInfo.setProfitSharing(true);
                request.setSettleInfo(settleInfo);
                log.info("二手分账模式: JSAPI下单声明profit_sharing=true, orderNum={}", orderNum);
            }

            JsapiService service = weChatPayConfig.getJsapiService();
            if (service == null) {
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "微信支付未配置");
            }
            PrepayResponse response = service.prepay(request);

            String nonceStr = IdUtils.generateOrderedId();
            String timeStamp = String.valueOf(System.currentTimeMillis() / 1000);
            String pkg = "prepay_id=" + response.getPrepayId();

            // 记录支付订单
            String effectiveOrderType = StringUtils.hasText(orderType) ? orderType : "ORDER";
            if (existing != null && existing.getPayState() != null && existing.getPayState() == PayState.PENDING.getCode()) {
                existing.setAmount(amount);
                existing.setOrderType(effectiveOrderType);
                existing.setRelatedId(relatedId);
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
                        .setRelatedId(relatedId)
                        .setCreateTime(LocalDateTime.now())
                        .setUpdateTime(LocalDateTime.now());
                save(record);
            }

            log.info("支付订单创建: orderNum={}, userId={}, bizType={}", orderNum, userId, effectiveOrderType);
            return new PaymentResult(nonceStr, "", timeStamp, "RSA", pkg, orderNum);

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("支付下单失败: orderNum={}, userId={}, err={}", orderNum, userId, e.getMessage(), e);
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "支付下单失败");
        }
    }

    /**
     * 执行天阙支付
     */
    private PaymentResult executeTianQuePayment(String appId, String userId, BigDecimal amount,
                                                String orderNum, String description, String orderType,
                                                String relatedId, String merchantKey) throws Exception {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "支付金额必须大于0");
        }

        User user = userService.getPublicUserInfo(userId);
        if (user == null || !StringUtils.hasText(user.getOpenId())) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND, "用户不存在或未绑定微信");
        }

        PayRecord existing = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getOrderNum, orderNum)
                .orderByDesc(PayRecord::getCreateTime), false);
        if (existing != null && existing.getPayState() != null && existing.getPayState() == PayState.PAID.getCode()) {
            throw new BusinessException(ErrorCode.ORDER_ALREADY_PAID, "订单已支付");
        }

        // Bug #229: 使用@Value注入替代System.getProperty
        String merchantId = StringUtils.hasText(tianqueMerchantId) ? tianqueMerchantId : weChatPayConfig.getMerchantId();
        String notifyUrl = tianqueNotifyUrl;

        java.util.Map<String, String> params = new java.util.TreeMap<>();
        params.put("merchantId", merchantId);
        params.put("outTradeNo", orderNum);
        params.put("totalFee", String.valueOf(yuanToFen(amount)));
        params.put("body", description != null ? description : "校园订单");
        params.put("openId", user.getOpenId());
        params.put("notifyUrl", notifyUrl);
        params.put("tradeType", "JSAPI");

        String sign = generateTianQueSign(params, merchantKey);
        params.put("sign", sign);

        // Bug #85: 使用共享单例HttpClient
        String requestBody = objectMapper.writeValueAsString(params);
        java.net.http.HttpRequest httpRequest = java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create(tianqueApiUrl))
                .header("Content-Type", "application/json")
                .timeout(java.time.Duration.ofSeconds(30))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(requestBody))
                .build();

        java.net.http.HttpResponse<String> response = SHARED_HTTP_CLIENT.send(httpRequest,
                java.net.http.HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "天阙支付下单失败");
        }

        JsonNode respNode = objectMapper.readTree(response.body());
        String respCode = respNode.path("code").asText("");
        if (!"0".equals(respCode) && !"SUCCESS".equals(respCode)) {
            throw new BusinessException(ErrorCode.PAYMENT_FAILED,
                    "天阙支付失败: " + respNode.path("msg").asText("未知错误"));
        }

        String prepayId = respNode.path("prepayId").asText("");
        String paySign = respNode.path("paySign").asText("");
        String nonceStr = IdUtils.generateOrderedId();
        String timeStamp = String.valueOf(System.currentTimeMillis() / 1000);
        String pkg = "prepay_id=" + prepayId;

        String effectiveOrderType = StringUtils.hasText(orderType) ? orderType : "ORDER";
        if (existing != null && existing.getPayState() != null && existing.getPayState() == PayState.PENDING.getCode()) {
            existing.setAmount(amount);
            existing.setOrderType(effectiveOrderType);
            existing.setRelatedId(relatedId);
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
                    .setRelatedId(relatedId)
                    .setCreateTime(LocalDateTime.now())
                    .setUpdateTime(LocalDateTime.now());
            save(record);
        }

        log.info("天阙支付订单创建: orderNum={}, userId={}", orderNum, userId);
        return new PaymentResult(nonceStr, paySign, timeStamp, "RSA", pkg, orderNum);
    }

    /**
     * P2-4说明: 天阙支付 API 强制要求 MD5 签名，这是第三方 API 的限制。
     * 虚拟支付已使用 HMAC-SHA256 (见 generateVirtualPaySign)。
     * 如天阙后续支持 HMAC-SHA256，应立即切换此方法以提升安全性。
     */
    private String generateTianQueSign(java.util.Map<String, String> params, String merchantKey) {
        StringBuilder sb = new StringBuilder();
        params.entrySet().stream()
                .filter(e -> e.getValue() != null && !e.getValue().isEmpty())
                .forEach(e -> sb.append(e.getKey()).append("=").append(e.getValue()).append("&"));
        sb.append("key=").append(merchantKey);
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02X", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "支付签名生成失败");
        }
    }

    // ==================== P1-T1.2: 退款（增加业务状态校验+事务联动） ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int refundWithOrderNum(BigDecimal amount, String orderNum) {
        // 用户通道: SECONDHAND escrow=4(仲裁中) 不放行（含 /v1/payment/refund 直退入口）
        return refundWithOrderNum(amount, orderNum, false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int refundWithOrderNum(BigDecimal amount, String orderNum, boolean allowArbitrationEscrow) {
        try {
            PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                    .eq(PayRecord::getOrderNum, orderNum), false);
            if (record == null) {
                log.warn("退款失败: 订单不存在 orderNum={}", orderNum);
                return 0;
            }

            // P1-T1.2: 退款三重校验
            // ① 调用人 == 订单 payerId（由 PaymentController.validateOrderOwnership 完成）
            // ② 业务状态允许退款（二手: 用户通道 escrowState in (0,3)；管理侧仲裁通道追加放行 4）
            validateBusinessStateForRefund(record, allowArbitrationEscrow);
            // ③ 幂等: 累计已退金额校验
            BigDecimal alreadyRefunded = record.getRefundAmount() != null ? record.getRefundAmount() : BigDecimal.ZERO;
            BigDecimal totalAmount = record.getAmount() != null ? record.getAmount() : BigDecimal.ZERO;
            if (alreadyRefunded.compareTo(totalAmount) >= 0) {
                return 2;
            }
            if (alreadyRefunded.add(amount).compareTo(totalAmount) > 0) {
                log.warn("退款失败: 退款金额超过总额 orderNum={}", orderNum);
                return 0;
            }

            // CAS 原子校验累计退款额
            int casAffected = baseMapper.update(null,
                    new LambdaUpdateWrapper<PayRecord>()
                            .eq(PayRecord::getId, record.getId())
                            .apply("refundAmount + {0} <= amount", amount)
                            .setSql("refundAmount = refundAmount + {0}", amount)
                            .set(PayRecord::getUpdateTime, LocalDateTime.now()));
            if (casAffected == 0) {
                log.warn("退款CAS失败(并发超额): orderNum={}", orderNum);
                return 0;
            }

            // BUG-1修复(P0): 非二手订单(RECHARGE/ADMIRE/CLOCK_IN)在 refundAmount CAS 命中后、
            // 发起微信退款前，先回收已入账资金，否则"充值→原路退款、钱包余额保留"可无限套现。
            // 钱包扣减与 refundAmount CAS、微信退款调用同处一个事务：
            // 下方微信退款调用失败抛异常时整体回滚，扣减随之撤销；异步退款失败由回调回补。
            recoverCreditedFundsForRefund(record, amount);

            int refundSeq = 0;
            if (StringUtils.hasText(record.getRefundNum())) {
                refundSeq = extractMaxRefundSeq(record.getRefundNum());
            }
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

            // D3-03修复(代码侧防御): 渠道受理之前预检拼接后的 refundNum 长度。
            // 此前 refundNum 列宽 VARCHAR(64) 装不下两笔退款 JSON（≈92 字符），
            // "微信已受理 → 本地 UPDATE 溢出 → 事务回滚"造成钱包扣减/额度回退但渠道照退（套现+双退窗口）。
            // 列宽已由 V33 迁移扩至 VARCHAR(512)，此处超限（多笔历史退款累积）降级为仅存最新一笔——
            // 其序号即最大序号，保证下一笔退款单号继续递增；旧条目金额由回调 notifiedAmount 兜底。
            String refundNumJson = appendRefundEntry(record.getRefundNum(), outRefundNo, amount);
            if (refundNumJson.length() > REFUND_NUM_MAX_LEN) {
                log.warn("refundNum 拼接后超长({} > {})，降级为仅存最新一笔: orderNum={}, outRefundNo={}",
                        refundNumJson.length(), REFUND_NUM_MAX_LEN, orderNum, outRefundNo);
                refundNumJson = appendRefundEntry(null, outRefundNo, amount);
            }

            com.wechat.pay.java.service.refund.RefundService refundService = weChatPayConfig.getRefundService();
            if (refundService == null) {
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "微信支付未配置");
            }
            refundService.create(refundRequest);

            // BUG-1配套修复: 改用定向 UPDATE 只写退款单号/状态/时间，
            // 避免 updateById(record) 把事务内过期实体上的旧 refundAmount 值回写，
            // 悄悄覆盖掉上方 CAS 刚累加的可退额度
            // D3-02修复(发起侧): 追加 payState in(PAID, REFUNDING) 守卫 — 允许多笔部分退款在途，
            // 但严禁把 REFUNDED/TRANSFERRED/CLOSED 等终态非法回写为 REFUNDING
            baseMapper.update(null, new LambdaUpdateWrapper<PayRecord>()
                    .eq(PayRecord::getId, record.getId())
                    .in(PayRecord::getPayState, PayState.PAID.getCode(), PayState.REFUNDING.getCode())
                    .set(PayRecord::getRefundNum, refundNumJson)
                    .set(PayRecord::getPayState, PayState.REFUNDING.getCode())
                    .set(PayRecord::getUpdateTime, LocalDateTime.now()));

            // P1-T1.2: 退款成功后事务内联动 — 二手担保交易 escrowState CAS 0→2
            linkRefundToBusiness(record);

            log.info("退款请求已提交: orderNum={}, amount={}, outRefundNo={}", orderNum, amount, outRefundNo);
            return 1;

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            // P0修复: 微信退款调用失败时必须重抛，触发@Transactional回滚
            // 否则CAS已累加的refundAmount不会回滚，订单进入"假已退"状态
            log.error("退款失败(CAS已回滚): orderNum={}, err={}", orderNum, e.getMessage(), e);
            // V3-R1-5修复: 渠道退款异常原文只进日志，用户文案固定
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "退款失败，请稍后重试");
        }
    }

    /**
     * P1-T1.2: 校验业务状态是否允许退款（用户通道 — 二手 escrow=4(仲裁中) 不放行）
     */
    private void validateBusinessStateForRefund(PayRecord record) {
        validateBusinessStateForRefund(record, false);
    }

    /**
     * P1-T1.2: 校验业务状态是否允许退款
     * <ul>
     *   <li>二手交易: D3-01修复 — 用户通道放行 escrowState in (0, 3)。
     *       0=托管中可退；3=退款申请中本就是待退款态（requestRefund 将 escrow 置 3 后，
     *       卖家同意/超时自动/管理员强制三个退款入口都要经过本校验，原先只放行 0 造成
     *       "买家一申请退款，全链路退款自锁、货款永久滞留"）。1=已放款/2=已退款 拒绝。</li>
     *   <li>跑腿订单(ERRAND/ORDER): D3-05修复 — 订单已进入履约流程（已支付待接单/已接单/已完成/
     *       申诉中/异常）拒绝退款，防止骑手已入账劳务费后买家原路退回白嫖服务；仅待支付/已取消可退。</li>
     * </ul>
     * V3-R1-1修复: escrowState=4(仲裁中) 仅对管理侧仲裁退款通道放行（allowArbitrationEscrow=true，
     * 当前唯一调用方 SecondhandServiceImpl.adminForceRefund）。安全性论证（无双退面）:
     * <ol>
     *   <li>用户侧三个交易入口均无法把 escrow=4 送进支付层: requestRefund 仅放行 escrowState=0
     *       （CAS 0→3）、approveRefund 仅放行 escrowState=3（3→2）、autoApproveRefund 定时扫描
     *       条件为 eq(escrowState,3) —— state=4 被三者天然排除；</li>
     *   <li>escrowState=4 的唯一写入方是 requestArbitration（CAS 3→4），进入 4 后订单只能由
     *       管理端 adminForceRelease / adminForceRefund 定责出口，后者以 allowArbitrationEscrow=true
     *       调用本层，因此放行 4 不会扩大用户侧可退状态集合；</li>
     *   <li>用户侧 /v1/payment/refund 直退通道（payer 自助退款，调用人=订单 payerId 即买家）
     *       走 2 参重载（allowArbitrationEscrow=false），escrow=4 时仍被拒绝 —— 否则买家可在
     *       仲裁期间自助原路退款、管理员仲裁放款后再向卖家打款，形成双份支出。</li>
     * </ol>
     */
    private void validateBusinessStateForRefund(PayRecord record, boolean allowArbitrationEscrow) {
        String orderType = record.getOrderType();
        if (orderType == null) orderType = inferOrderType(record.getOrderNum());

        if ("SECONDHAND".equals(orderType)) {
            var item = secondhandService.getOne(new LambdaQueryWrapper<com.feige.service.domain.trade.entity.Secondhand>()
                    .eq(com.feige.service.domain.trade.entity.Secondhand::getOrderPayNumber, record.getOrderNum()), false);
            if (item != null && item.getEscrowState() != null) {
                int escrowState = item.getEscrowState();
                // P0修复(审计V9-R0-1): escrow=0(托管中)且卖家已发货时，用户直退通道必须关闭——
                // 否则买家可在"发货后、确认收货前"直退：货已发出、货款原路退回，且 linkRefundToBusiness
                // 会把 escrow 置终态(2)，卖家再无任何追索入口（adminForceRelease 只受理 0/3/4）。
                // 已发货的退款诉求只能走售后动线 requestRefund(0→3)→卖家同意/3天超时自动/仲裁。
                // 本校验点 escrow=0 只可能来自用户直退通道（approveRefund/autoApproveRefund 均在
                // escrow=3 进入、adminForceRefund 在 escrow=4 进入），故不影响其他退款入口。
                if (escrowState == 0 && StringUtils.hasText(item.getDeliveryNo())) {
                    log.warn("二手担保交易直退被拒绝(卖家已发货): orderNum={}, escrowState=0, deliveryNo={}",
                            record.getOrderNum(), item.getDeliveryNo());
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                            "卖家已发货，请先申请售后（卖家同意或平台仲裁后退款）");
                }
                boolean allowed = escrowState == 0 || escrowState == 3
                        || (allowArbitrationEscrow && escrowState == 4);
                if (!allowed) {
                    // V3-R1-5配套: 内部状态码只进日志，用户消息为通用文案
                    log.warn("二手担保交易退款被业务状态校验拒绝: orderNum={}, escrowState={}, arbitrationChannel={}",
                            record.getOrderNum(), escrowState, allowArbitrationEscrow);
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                            "当前担保交易状态不允许退款，已放款请走仲裁流程");
                }
            }
        } else if ("ERRAND".equals(orderType) || "ORDER".equals(orderType)) {
            ErrandOrder errand = null;
            if (StringUtils.hasText(record.getRelatedId())) {
                errand = errandOrderService.getById(record.getRelatedId());
            }
            if (errand == null) {
                errand = errandOrderService.getOne(new LambdaQueryWrapper<ErrandOrder>()
                        .eq(ErrandOrder::getOrderPayNumber, record.getOrderNum()), false);
            }
            if (errand != null && errand.getOrderState() != null) {
                int state = errand.getOrderState();
                boolean refundable = state == ErrandOrderState.PENDING.getCode()
                        || state == ErrandOrderState.CANCELLED.getCode();
                if (!refundable) {
                    // 已支付待接单(PAID)需先取消订单(可退)，已接单/已完成/申诉中属履约中或已交付，拒绝原路退款
                    // V3-R1-5配套: 状态码不透出给用户，只进日志
                    log.warn("跑腿订单退款被业务状态校验拒绝: orderNum={}, orderState={}", record.getOrderNum(), state);
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                            "跑腿订单已进入履约流程，不支持原路退款"
                                    + (state == ErrandOrderState.PAID.getCode() ? "，请先取消订单后再申请退款" : "，请走取消/申诉流程"));
                }
            }
        } else if ("PARTY".equals(orderType)) {
            // V5-R1-1修复(P1): 组局付费真代收 — 用户自助退款通道防"白嫖席位"。
            // 已占名额（PartyJoin state≠0，即已加入该组局）的付款人一律拒绝用户通道原路退款：
            // 否则可"支付→回调占名额→全额原路退款→席位保留"，组织者一分收不到而名额被占；
            // 已扣款的退出/退款诉求走组织者协商或管理端人工通道（与本用户通道区分）。
            // 未占名额（支付成功但回调履约前/履约被拒的竞态）允许退 — 钱款尚未换取权益。
            // 注意: 系统主动通道（fulfillBusinessOrder 满员自动退款）能走到这里时用户必然未加入，
            // 不受本校验约束。partyService 缺失(仅手工 new 的单测场景)时放行，保持原行为。
            String partyId = record.getRelatedId();
            if (StringUtils.hasText(partyId) && partyService != null
                    && partyService.hasJoined(partyId, record.getUserId())) {
                log.warn("组局支付退款被业务状态校验拒绝(已加入组局, 席位已占): orderNum={}, partyId={}, userId={}",
                        record.getOrderNum(), partyId, record.getUserId());
                throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                        "已加入组局，如需退出请联系组织者或发起退款申诉");
            }
        } else if ("SIGNUP".equals(orderType)) {
            // V8-R1修复(dim-offensive A-2, P1): 付费活动押金 — 与 PARTY hasJoined 同款守卫
            // (F-1/D3-01 修复批次漏网类型)。该用户该活动存在有效报名（SignUpInfo state in(0,1):
            // 0=已报名/未核销, 1=已核销）时拒绝用户通道原路退款，堵住
            // "付押金锁名额→原路退款→名额不减/核销码仍有效"的押金机制绕过路径。
            // state=2(已取消)或从未报名 → 放行：取消报名不自动退款，取消后经本通道退押金是预期动线；
            // state=1(已核销=已入场消费)与 state=0 同等拒绝。
            // signUpService 缺失(仅手工 new 的单测场景)时放行，保持原行为(与 PARTY 的 partyService 判空同口径)。
            String activityId = record.getRelatedId();
            if (StringUtils.hasText(activityId) && signUpService != null
                    && signUpService.hasSignedUp(activityId, record.getUserId())) {
                log.warn("活动押金退款被业务状态校验拒绝(报名有效, 名额已占): orderNum={}, activityId={}, userId={}",
                        record.getOrderNum(), activityId, record.getUserId());
                throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                        "已报名该活动，请先取消报名后再申请退款");
            }
        }
    }

    /**
     * BUG-1: 已入账资金回收句柄 — 退款发起失败/降级时按此回补钱包。
     * changeType = -1 表示 AI_TOKEN 资源点回收（回补走 aiTokenService 而非用户钱包）。
     */
    private record WalletRecovery(String targetUserId, int changeType, String orderNum, BigDecimal amount) {}

    private static final int CHANGE_TYPE_AI_TOKEN = -1;

    /**
     * BUG-1修复(P0): 退款前回收已入账资金。
     * <ul>
     *   <li>RECHARGE: 微信付款已在回调时入账到用户通用钱包，退款必须先按退款额 CAS 扣回钱包，
     *       余额不足则直接拒绝退款（防止"充值→退款"余额保留式套现）。</li>
     *   <li>ADMIRE: 赞赏款已在履约时结算给作者(relatedId)，退款需从作者钱包 CAS 扣回。</li>
     *   <li>CLOCK_IN: 打卡奖励已通过事件发放且无法安全回收，直接禁止退款。</li>
     *   <li>AI_TOKEN: D3-04修复 — 资源点已在履约时入账(1元=100点)，可消耗真实 API 成本。
     *       退款前按退款额原子扣回资源点（复用 consumeToken 同款 CAS 条件），余额不足直接拒绝退款；
     *       与 CLOCK_IN 的禁退先例保持同等防御等级，堵住"充值资源点→原路退款→资源点保留"套现。</li>
     *   <li>VIP: V8-R1修复(dim-offensive A-1, P0) — 会员本身是已履约产物，全额退款前 CAS 吊销
     *       当前有效会员(state 1→3 已退款)；无有效会员拒绝退款。部分退款(激活后多付差额)放行不吊销。</li>
     *   <li>SECONDHAND/ERRAND/ORDER 等: 款项未入任何钱包（担保托管/履约状态由
     *       validateBusinessStateForRefund 把关），无需回收。</li>
     * </ul>
     * 幂等性: 本方法在 refundAmount CAS 命中之后、发起渠道退款之前执行，与退款调用同处一个事务；
     * 微信退款调用抛异常时整体回滚。天阙渠道的降级/HTTP失败路径用返回的
     * {@link WalletRecovery} 句柄做定点回补（见 {@link #rollbackWalletRecovery}）；
     * 异步退款失败由回调经 {@link #restoreWalletForFailedRefund} 回补。
     *
     * @return 回收句柄（无钱包回收时为 null）
     */
    private WalletRecovery recoverCreditedFundsForRefund(PayRecord record, BigDecimal amount) {
        String orderType = StringUtils.hasText(record.getOrderType())
                ? record.getOrderType() : inferOrderType(record.getOrderNum());
        switch (orderType) {
            case "RECHARGE" -> {
                boolean deducted = userWalletService.deductBalance(record.getUserId(), amount, 7,
                        record.getOrderNum(), "充值退款扣回(订单: " + record.getOrderNum() + ")");
                if (!deducted) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                            "钱包余额不足以退回充值金额，无法退款");
                }
                return new WalletRecovery(record.getUserId(), 1, record.getOrderNum(), amount);
            }
            case "ADMIRE" -> {
                String authorId = record.getRelatedId();
                if (StringUtils.hasText(authorId)) {
                    boolean deducted = userWalletService.deductBalance(authorId, amount, 7,
                            record.getOrderNum(), "赞赏退款扣回(订单: " + record.getOrderNum() + ")");
                    if (!deducted) {
                        throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                                "赞赏收款方钱包余额不足，无法退款");
                    }
                    return new WalletRecovery(authorId, 3, record.getOrderNum(), amount);
                }
                return null;
            }
            case "CLOCK_IN" -> {
                // 审计P1-20修复: 原一刀切禁退形成"钱已收、服务未履约、退款被拒"闭环。
                // 改为按履约事实判定: 用户在该活动下尚无任何成功打卡(state≥1)→未履约，放行退款；
                // 已产生真实打卡→奖励无法安全回收，维持禁退。核验异常按已履约拒绝(宁拒误退)。
                if (clockInService == null) {
                    throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "打卡服务不可用，无法核验履约状态");
                }
                boolean fulfilled = true;
                if (org.springframework.util.StringUtils.hasText(record.getRelatedId())) {
                    try {
                        var records = clockInService.getMyRecords(record.getUserId(), record.getRelatedId());
                        fulfilled = records != null && records.stream()
                                .anyMatch(r -> r.getState() != null && r.getState() >= 1);
                    } catch (Exception verifyEx) {
                        log.warn("打卡履约核验失败，保守拒绝退款: orderNum={}, err={}",
                                record.getOrderNum(), verifyEx.getMessage());
                    }
                } else {
                    log.warn("打卡订单缺少关联活动ID，保守拒绝退款: orderNum={}", record.getOrderNum());
                }
                if (fulfilled) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                            "打卡订单已产生打卡记录，奖励无法回收，不支持退款");
                }
                log.info("打卡订单退款放行(零履约): orderNum={}, userId={}", record.getOrderNum(), record.getUserId());
                return null; // 款项未入钱包，无回收句柄
            }
            case "AI_TOKEN" -> {
                // D3-04修复: 资源点充值退款必须先扣回已入账资源点，余额不足拒绝退款
                if (aiTokenService == null) {
                    throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "资源点服务不可用，无法退款");
                }
                int tokens = yuanToTokens(amount);
                boolean deducted = aiTokenService.refundDeductTokens(record.getUserId(), tokens, record.getOrderNum());
                if (!deducted) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                            "资源点余额不足以扣回本次退款(需扣回 " + tokens + " 点)，无法退款");
                }
                return new WalletRecovery(record.getUserId(), CHANGE_TYPE_AI_TOKEN, record.getOrderNum(), amount);
            }
            case "VIP" -> {
                // V8-R1修复(dim-offensive A-1, P0): VIP 退款必须回收权益本身 — 此前仅回收钱包资金，
                // "付费激活→原路退款→永久保留VIP"循环是最后一个"支付即资损"通道。
                // 仅<b>全额退款</b>（本次退款后累计可退额度被退满）触发吊销: SVC-039 超额支付差额退款
                // 发生在激活之后且必为部分退款，不得误伤刚激活的会员。
                // a) 有当前有效 VIP(state=1 且未过期) → VipService CAS 吊销(state 1→3 已退款)，退款放行；
                //    吊销与 refundAmount CAS、微信退款调用同事务，渠道调用失败整体回滚；
                //    异步退款失败由回调经 restoreWalletForFailedRefund → restoreVipRevokedForRefund 恢复。
                // b) 无 → 拒绝退款("未找到有效VIP"): 兼防"会员已过期消费完毕→再退款"反向套利，
                //    与"退款在途并发激活"竞态双取。
                // 防重: 同一支付单只能退满一次（refundAmount CAS `refundAmount+Δ≤amount` 兜底），
                // 吊销本身 CAS state 1→3 幂等。
                // 注意: record.refundAmount 是 refundAmount CAS 累加前的旧值，需加回本次 amount 判断是否退满。
                BigDecimal alreadyRefunded = record.getRefundAmount() != null ? record.getRefundAmount() : BigDecimal.ZERO;
                BigDecimal totalAmount = record.getAmount() != null ? record.getAmount() : BigDecimal.ZERO;
                if (alreadyRefunded.add(amount).compareTo(totalAmount) < 0) {
                    return null; // 部分退款(激活后多付差额退回)不涉及权益回收
                }
                if (vipService == null) {
                    throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "会员服务不可用，无法退款");
                }
                boolean revoked = vipService.revokeVipForRefund(record.getUserId(), record.getRelatedId());
                if (!revoked) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "未找到有效VIP，无法退款");
                }
                return null; // 款项未进入钱包；权益吊销即回收，无 WalletRecovery 句柄
            }
            default -> {
                // SECONDHAND/ERRAND/ORDER/SIGNUP/SEVEN_DAY 等: 款项未进入钱包，无需回收
                return null;
            }
        }
    }

    /**
     * BUG-1: 回补已从钱包/资源点账户扣回的资金（天阙退款 HTTP 失败/异常降级路径定点回补）。
     * 回补失败时向上抛出异常触发整体回滚，避免出现"额度已回退但钱包未回补"的中间态。
     */
    private void rollbackWalletRecovery(WalletRecovery recovery) {
        if (recovery == null) {
            return;
        }
        if (recovery.changeType() == CHANGE_TYPE_AI_TOKEN) {
            // D3-04配套: AI_TOKEN 资源点回补
            if (aiTokenService == null) {
                throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "资源点服务不可用，无法回补资源点");
            }
            aiTokenService.refundRestoreTokens(recovery.targetUserId(),
                    yuanToTokens(recovery.amount()), recovery.orderNum());
            return;
        }
        userWalletService.addBalance(recovery.targetUserId(), recovery.amount(), recovery.changeType(),
                recovery.orderNum(), "退款发起失败回补已扣回资金(订单: " + recovery.orderNum() + ")");
    }

    /**
     * BUG-1配套: 微信退款异步失败回调时，退回 BUG-1 已从钱包/资源点扣回的入账资金
     * （充值仍视为有效入账 / 赞赏仍归作者 / 资源点返还）。
     * <p>
     * D3-02修复: 回补改为<b>退款流水粒度</b>（幂等键 refund:fail:restore:{outRefundNo}），
     * 与订单级 REFUNDING→PAID 状态 CAS 解耦 — 同一订单两笔在途部分退款都失败时，
     * 第二笔的回补不再因状态 CAS 未命中而丢失钱包扣减（原实现"扣了多少补不回"）。
     * 回补失败落补偿表（REFUND_FAIL_RESTORE / AI_TOKEN_REFUND_RESTORE），
     * 由 retryCompensations 按记录重放，保证"扣了多少补多少"。
     */
    private void restoreWalletForFailedRefund(PayRecord record, BigDecimal amount, String refundFlowNo) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        String orderType = StringUtils.hasText(record.getOrderType())
                ? record.getOrderType() : inferOrderType(record.getOrderNum());
        String targetUserId;
        int changeType;
        boolean aiToken = false;
        boolean vipRestore = false;
        switch (orderType) {
            case "RECHARGE" -> {
                targetUserId = record.getUserId();
                changeType = 1; // 充值入账
            }
            case "ADMIRE" -> {
                targetUserId = record.getRelatedId();
                changeType = 3; // 赞赏结算
            }
            case "AI_TOKEN" -> {
                // D3-04配套: 退款失败时回补已扣回的资源点（不推进 totalRecharge）
                targetUserId = record.getUserId();
                changeType = CHANGE_TYPE_AI_TOKEN;
                aiToken = true;
            }
            case "VIP" -> {
                // V8-R1配套(A-1): 全额退款发起时已 CAS 吊销 VIP(state 1→3)，
                // 渠道异步退款失败则必须恢复该会员，否则"钱没退、会员没了"。
                // restoreVipRevokedForRefund 仅处理 state=3 记录（幂等；部分退款流水从未来到过吊销，无副作用）。
                targetUserId = record.getUserId();
                changeType = 0; // 占位 — VIP 走专门恢复分支，不经 addBalance
                vipRestore = true;
            }
            default -> {
                return;
            }
        }
        if (!StringUtils.hasText(targetUserId)) {
            return;
        }
        // 流水粒度幂等守卫: 每笔退款失败回调只回补一次（覆盖同一 outRefundNo 的回调重投/并发重放）
        String guardKey = "refund:fail:restore:" + (StringUtils.hasText(refundFlowNo)
                ? refundFlowNo : record.getOrderNum() + ":" + amount.toPlainString());
        boolean guardAcquired = false;
        try {
            Boolean first = stringRedisTemplate.opsForValue().setIfAbsent(guardKey, "1", Duration.ofDays(7));
            guardAcquired = Boolean.TRUE.equals(first);
            if (Boolean.FALSE.equals(first)) {
                log.info("退款失败钱包回补幂等拦截(该退款流水已处理): refundFlowNo={}, orderNum={}",
                        refundFlowNo, record.getOrderNum());
                return;
            }
        } catch (Exception redisEx) {
            // Redis 不可用时降级为直接执行（与修复前行为一致，仅首笔失败被状态 CAS 保护；重投风险接受并告警）
            log.warn("退款失败钱包回补幂等占位 Redis 不可用，降级为直接执行: key={}, err={}",
                    guardKey, redisEx.getMessage());
        }
        if (guardAcquired && TransactionSynchronizationManager.isSynchronizationActive()) {
            // 事务回滚时归还守卫键（回补与回调同事务，回滚后需允许下一次回调重试）
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == TransactionSynchronization.STATUS_ROLLED_BACK) {
                        try {
                            stringRedisTemplate.delete(guardKey);
                        } catch (Exception e) {
                            log.warn("退款失败回补守卫键回滚清理失败: key={}", guardKey);
                        }
                    }
                }
            });
        }
        try {
            if (vipRestore) {
                // V8-R1配套: 恢复被退款流程吊销的 VIP（仅 state=3 记录会被 CAS 恢复，重复回调幂等）
                if (vipService == null) {
                    throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "会员服务不可用，无法恢复VIP");
                }
                if (!vipService.restoreVipRevokedForRefund(record.getRelatedId())) {
                    throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE,
                            "VIP恢复未完成(记录被并发变更，需人工核对): vipId=" + record.getRelatedId());
                }
            } else if (aiToken) {
                if (aiTokenService == null) {
                    throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "资源点服务不可用，无法回补资源点");
                }
                aiTokenService.refundRestoreTokens(targetUserId, yuanToTokens(amount), record.getOrderNum());
            } else {
                userWalletService.addBalance(targetUserId, amount, changeType, record.getOrderNum(),
                        "退款失败回补入账(订单: " + record.getOrderNum() + ")");
            }
            log.info("退款失败钱包回补成功: userId={}, amount={}, orderNum={}, refundFlowNo={}",
                    targetUserId, amount, record.getOrderNum(), refundFlowNo);
        } catch (Exception e) {
            log.error("退款失败钱包回补异常，按流水粒度落补偿表: userId={}, amount={}, orderNum={}, refundFlowNo={}, err={}",
                    targetUserId, amount, record.getOrderNum(), refundFlowNo, e.getMessage(), e);
            try {
                paymentCompensationService.recordCompensation(
                        StringUtils.hasText(refundFlowNo) ? refundFlowNo : record.getOrderNum(),
                        targetUserId, amount,
                        aiToken ? "AI_TOKEN_REFUND_RESTORE" : (vipRestore ? "VIP_REFUND_RESTORE" : "REFUND_FAIL_RESTORE"),
                        aiToken ? null : (vipRestore ? record.getRelatedId() : String.valueOf(changeType)),
                        "退款失败钱包回补失败(退款流水: " + refundFlowNo + "): " + e.getMessage());
            } catch (Exception compEx) {
                log.error("退款失败钱包回补补偿记录也失败(需人工介入): orderNum={}, refundFlowNo={}, err={}",
                        record.getOrderNum(), refundFlowNo, compEx.getMessage(), compEx);
            }
        }
    }

    /**
     * P1-T1.2: 退款成功后联动业务状态
     * 二手担保交易: escrowState CAS in(0,3)→2(已退款) — D3-01修复:
     * 3(退款申请中)同为本就是待退款态，linkRefund 由退款主流程统一联动，
     * 卖家同意/超时自动/管理员强制三个入口语义一致（入口侧 CAS 未命中时按"已是已退款态"幂等放行）。
     */
    private void linkRefundToBusiness(PayRecord record) {
        String orderType = record.getOrderType();
        if (orderType == null) orderType = inferOrderType(record.getOrderNum());

        if ("SECONDHAND".equals(orderType)) {
            secondhandService.update(new LambdaUpdateWrapper<com.feige.service.domain.trade.entity.Secondhand>()
                    .eq(com.feige.service.domain.trade.entity.Secondhand::getOrderPayNumber, record.getOrderNum())
                    .in(com.feige.service.domain.trade.entity.Secondhand::getEscrowState, 0, 3)
                    .set(com.feige.service.domain.trade.entity.Secondhand::getEscrowState, 2)
                    .set(com.feige.service.domain.trade.entity.Secondhand::getUpdateTime, LocalDateTime.now()));
            log.info("二手担保交易退款联动: escrowState in(0,3)→2, orderNum={}", record.getOrderNum());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int refundByTianQue(BigDecimal amount, String orderNum) {
        // Bug #229: 使用@Value注入替代System.getProperty
        String merchantKey = tianqueMerchantKey;
        if (merchantKey == null || merchantKey.isEmpty()) {
            return refundWithOrderNum(amount, orderNum);
        }

        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getOrderNum, orderNum), false);
        if (record == null) return 0;

        // P1-T1.2: 天阙退款同样校验业务状态
        // BUG-8配套: 校验异常直接向上抛出触发整体回滚，不再被 catch 吞掉后绕过校验降级
        validateBusinessStateForRefund(record);

        BigDecimal alreadyRefunded = record.getRefundAmount() != null ? record.getRefundAmount() : BigDecimal.ZERO;
        BigDecimal totalAmount = record.getAmount() != null ? record.getAmount() : BigDecimal.ZERO;
        if (alreadyRefunded.compareTo(totalAmount) >= 0) return 2;
        if (alreadyRefunded.add(amount).compareTo(totalAmount) > 0) return 0;

        int casAffected = baseMapper.update(null,
                new LambdaUpdateWrapper<PayRecord>()
                        .eq(PayRecord::getId, record.getId())
                        .apply("refundAmount + {0} <= amount", amount)
                        .setSql("refundAmount = refundAmount + {0}", amount)
                        .set(PayRecord::getUpdateTime, LocalDateTime.now()));
        if (casAffected == 0) return 0;

        // BUG-1修复(P0): 天阙渠道退款同样先回收已入账资金（RECHARGE/ADMIRE/CLOCK_IN 与微信渠道一致）
        WalletRecovery walletRecovery = recoverCreditedFundsForRefund(record, amount);

        // Bug #229: 使用@Value注入替代System.getProperty
        String merchantId = StringUtils.hasText(tianqueMerchantId) ? tianqueMerchantId : weChatPayConfig.getMerchantId();
        String outRefundNo = orderNum + "_R" + System.currentTimeMillis();

        try {
            java.util.Map<String, String> params = new java.util.TreeMap<>();
            params.put("merchantId", merchantId);
            params.put("outTradeNo", orderNum);
            params.put("refundFee", String.valueOf(yuanToFen(amount)));
            params.put("totalFee", String.valueOf(yuanToFen(totalAmount)));
            params.put("outRefundNo", outRefundNo);
            params.put("sign", generateTianQueSign(params, merchantKey));

            // Bug #85: 使用共享单例HttpClient
            String requestBody = objectMapper.writeValueAsString(params);
            java.net.http.HttpRequest httpRequest = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(tianqueRefundUrl))
                    .header("Content-Type", "application/json")
                    .timeout(java.time.Duration.ofSeconds(30))
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(requestBody))
                    .build();
            java.net.http.HttpResponse<String> response = SHARED_HTTP_CLIENT.send(httpRequest,
                    java.net.http.HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                rollbackRefundAmountCas(record.getId(), amount);
                rollbackWalletRecovery(walletRecovery);
                return 0;
            }

            JsonNode respNode = objectMapper.readTree(response.body());
            String respCode = respNode.path("code").asText("");
            if (!"0".equals(respCode) && !"SUCCESS".equals(respCode)) {
                rollbackRefundAmountCas(record.getId(), amount);
                rollbackWalletRecovery(walletRecovery);
                return 0;
            }
        } catch (Exception e) {
            // BUG-8修复: 天阙 HTTP 调用异常时，必须先回退上方 CAS 已累加的 refundAmount 再降级，
            // 否则同事务内降级重新读取的 alreadyRefunded 已含本次金额:
            // ① 全额退款场景微信退款不会发起但额度被永久占用（退款被永久阻断）;
            // ② 部分退款且天阙实际已受理（超时后成功）时会造成天阙+微信双重退款。
            // BUG-1配套: 同步回补已从钱包扣回的入账资金，降级到微信退款时会重新扣回。
            rollbackRefundAmountCas(record.getId(), amount);
            rollbackWalletRecovery(walletRecovery);
            log.error("天阙退款异常，已回退额度后降级到微信退款: orderNum={}, err={}", orderNum, e.getMessage(), e);
            return refundWithOrderNum(amount, orderNum);
        }

        // BUG-1配套修复: 定向 UPDATE 替代 updateById(record)，
        // 避免过期实体把 CAS 刚累加的 refundAmount 覆盖回旧值
        baseMapper.update(null, new LambdaUpdateWrapper<PayRecord>()
                .eq(PayRecord::getId, record.getId())
                .set(PayRecord::getRefundNum, outRefundNo)
                .set(PayRecord::getPayState, PayState.REFUNDING.getCode())
                .set(PayRecord::getUpdateTime, LocalDateTime.now()));

        // P1-T1.2: 天阙退款也联动业务状态
        linkRefundToBusiness(record);

        log.info("天阙退款已提交: orderNum={}, amount={}", orderNum, amount);
        return 1;
    }

    /**
     * BUG-8修复: 回退 refundAmount 的 CAS 累加（带下限保护，避免回退出负数）。
     * 用于天阙退款 HTTP 失败/异常分支，与累加处于同一事务。
     */
    private void rollbackRefundAmountCas(Long recordId, BigDecimal amount) {
        baseMapper.update(null, new LambdaUpdateWrapper<PayRecord>()
                .eq(PayRecord::getId, recordId)
                .apply("refundAmount >= {0}", amount)
                .setSql("refundAmount = refundAmount - {0}", amount)
                .set(PayRecord::getUpdateTime, LocalDateTime.now()));
    }

    // ==================== 支付查询 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PayRecord paySearchStatus(String orderNum) {
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getOrderNum, orderNum), false);
        if (record == null) {
            throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        }

        try {
            JsapiService service = weChatPayConfig.getJsapiService();
            if (service == null) return record;

            QueryOrderByOutTradeNoRequest queryReq = new QueryOrderByOutTradeNoRequest();
            queryReq.setOutTradeNo(orderNum);
            queryReq.setMchid(weChatPayConfig.getMerchantId());
            Transaction transaction = service.queryOrderByOutTradeNo(queryReq);

            if (transaction.getTradeState() == Transaction.TradeStateEnum.SUCCESS) {
                // BUG-4修复(P0): 读-判-写(无事务)改为与 handlePaySuccess 相同的
                // @Transactional + CAS（仅 PENDING→PAID 为合法跃迁），CAS 命中才履约。
                // 修复两点:
                // ① 与并发微信回调竞态时不再双重履约（RECHARGE/ADMIRE 钱包双重入账）;
                // ② 订单处于 REFUNDING/REFUNDED/TRANSFERRED 时状态不再被回写为 PAID、
                //    不再二次履约并破坏退款终态 CAS。
                int affected = baseMapper.update(null,
                        new LambdaUpdateWrapper<PayRecord>()
                                .eq(PayRecord::getId, record.getId())
                                .eq(PayRecord::getPayState, PayState.PENDING.getCode())
                                .set(PayRecord::getPayState, PayState.PAID.getCode())
                                .set(PayRecord::getTransactionId, transaction.getTransactionId())
                                .set(PayRecord::getUpdateTime, LocalDateTime.now()));
                if (affected > 0) {
                    record.setPayState(PayState.PAID.getCode());
                    record.setTransactionId(transaction.getTransactionId());
                    fulfillBusinessOrder(orderNum, transaction.getTransactionId(), record);
                } else {
                    log.info("回查CAS未命中(已被回调处理或非待支付状态)，跳过履约: orderNum={}, currentState={}",
                            orderNum, record.getPayState());
                }
            }
        } catch (org.springframework.web.client.ResourceAccessException e) {
            log.warn("查询微信支付状态网络异常: orderNum={}, err={}", orderNum, e.getMessage());
        } catch (Exception e) {
            log.error("查询微信支付状态失败: orderNum={}, err={}", orderNum, e.getMessage(), e);
        }

        return record;
    }

    // ==================== 支付回调处理 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handlePaySuccess(String outTradeNo, String transactionId) {
        handlePaySuccess(outTradeNo, transactionId, null, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handlePaySuccess(String outTradeNo, String transactionId, String orderType) {
        handlePaySuccess(outTradeNo, transactionId, orderType, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handlePaySuccess(String outTradeNo, String transactionId, String orderType, BigDecimal notifiedAmount) {
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getOrderNum, outTradeNo), false);
        if (record == null) {
            log.warn("支付回调: 订单不存在 orderNum={}", outTradeNo);
            return;
        }

        if (notifiedAmount != null && (record.getAmount() == null
                || record.getAmount().compareTo(notifiedAmount) != 0)) {
            log.error("支付回调金额不匹配，拒绝履约: orderNum={}, localAmount={}, notifiedAmount={}",
                    outTradeNo, record.getAmount(), notifiedAmount);
            // C2-1(可观测性审计): 回调失败打点（金额校验拒绝属回调处理失败）
            if (businessMetrics != null) {
                businessMetrics.incrementPaymentCallback(false);
            }
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "支付金额校验失败");
        }

        if (record.getPayState() != null && record.getPayState() == PayState.PAID.getCode()) {
            log.info("支付回调: 订单已处理 orderNum={}", outTradeNo);
            return;
        }

        // BUG-5修复(P1): 守卫由 ne(PAID) 改为 eq(PENDING) — 仅允许 PENDING→PAID 唯一合法跃迁。
        // 回调会重投: 若重投回调在退款已发起(REFUNDING)/已退款(REFUNDED)/提现单之后到达，
        // 原 ne(PAID) 守卫均通过 → 状态回跃 PAID 并重新履约(RECHARGE/ADMIRE 再次入账)，
        // 且破坏退款/提现流程的终态 CAS。
        int affected = baseMapper.update(null,
                new LambdaUpdateWrapper<PayRecord>()
                        .eq(PayRecord::getId, record.getId())
                        .eq(PayRecord::getPayState, PayState.PENDING.getCode())
                        .set(PayRecord::getPayState, PayState.PAID.getCode())
                        .set(PayRecord::getTransactionId, transactionId)
                        .set(PayRecord::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.info("支付回调CAS失败(已被并发处理): orderNum={}", outTradeNo);
            return;
        }

        String effectiveOrderType = orderType;
        if (!StringUtils.hasText(effectiveOrderType) && record.getOrderType() != null) {
            effectiveOrderType = record.getOrderType();
        }
        if (!StringUtils.hasText(effectiveOrderType)) {
            effectiveOrderType = inferOrderType(outTradeNo);
        }
        log.info("支付回调处理: orderNum={}, transactionId={}, orderType={}", outTradeNo, transactionId, effectiveOrderType);
        fulfillBusinessOrder(outTradeNo, transactionId, record, effectiveOrderType, false);
        log.info("支付成功回调处理完成: orderNum={}", outTradeNo);
        // C2-1(可观测性审计): 支付成功回调打点 — 供支付成功率/回调停滞告警使用
        if (businessMetrics != null) {
            businessMetrics.incrementPaymentCallback(true);
        }
    }

    /**
     * 功能A(组局付费真代收) — PARTY 下单报价（金额服务端为准）:
     * 校验组局存在/进行中/在线收费(payType 为在线收费且 price>0)/未满员/非发起人本人/未重复支付；
     * 幂等: 同用户同组局已有 PENDING 支付单时返回原订单号供复用（Party 表无 orderPayNumber
     * 认领列，以 PayRecord(userId, orderType='PARTY', relatedId=partyId) 查询为准），
     * 已有 PAID 记录则拒绝重复支付（引导直接 join，joinParty 侧有 hasPaidRecord 校验放行）。
     * V5-R1-6修复(P2): 仅"在线收费"组局可走在线支付 — 存量 price>0 旧数据（旧文案"AA制"/"到店AA"
     * 等，price 原语义为展示性费用）按线下结算处理，直接拒绝建支付单防止误收款。
     */
    private PartyPaymentQuote quotePartyPayment(String bizId, String userId) {
        if (!StringUtils.hasText(bizId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "组局ID不能为空");
        }
        var party = partyService.getById(bizId);
        if (party == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "组局不存在");
        }
        if (party.getStatus() == null || party.getStatus() != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "组局状态不允许支付（已关闭或已结束）");
        }
        if (!party.isOnlinePaid()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该组局无需在线支付（非付费组局）");
        }
        // 满员预检: 付款后回调无法占名额，直接在支付前拒绝（最终以 joinParty 的 CAS 为准）
        int maxNum = party.getNum() != null ? party.getNum() : 0;
        int currentJoin = party.getNumJoin() != null ? party.getNumJoin() : 0;
        if (maxNum > 0 && currentJoin >= maxNum) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该组局人数已满");
        }
        if (partyService.hasJoined(bizId, userId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已加入该组局，无需重复支付");
        }
        if (StringUtils.hasText(party.getUserId()) && party.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "不能为自己的组局支付报名费");
        }
        // 支付记录幂等检查: PAID → 拒绝重复支付；PENDING → 复用原订单号
        List<PayRecord> history = this.list(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getUserId, userId)
                .eq(PayRecord::getOrderType, "PARTY")
                .eq(PayRecord::getRelatedId, bizId)
                .orderByDesc(PayRecord::getCreateTime));
        String reusableOrderNum = null;
        if (history != null) {
            for (PayRecord rec : history) {
                if (java.util.Objects.equals(PayState.PAID.getCode(), rec.getPayState())) {
                    throw new BusinessException(ErrorCode.ORDER_ALREADY_PAID, "已支付过该组局报名费，请直接加入");
                }
                if (reusableOrderNum == null
                        && java.util.Objects.equals(PayState.PENDING.getCode(), rec.getPayState())
                        && StringUtils.hasText(rec.getOrderNum())) {
                    reusableOrderNum = rec.getOrderNum();
                }
            }
        }
        return new PartyPaymentQuote(party.getPrice(), reusableOrderNum);
    }

    /** PARTY 下单报价: 服务端每人费用 + 可复用的待支付订单号（无则为 null） */
    private record PartyPaymentQuote(BigDecimal perPersonAmount, String reusableOrderNum) {}

    /**
     * F-1修复(dim-consistency) — SIGNUP 下单报价（金额服务端为准）:
     * 校验活动存在/报名中(state=0)/未截止/非免费活动(deposit>0)/未重复报名；
     * 幂等: 同用户同活动已有 PENDING 支付单时返回原订单号供复用（对齐 quotePartyPayment，
     * SignUpActivity 无认领列，以 PayRecord(userId, orderType='SIGNUP', relatedId=activityId) 为准），
     * 已有 PAID 记录则拒绝重复支付（金额等额时引导直接报名；金额不等额的历史单不被认可，
     * 允许重新按当前押金下单 — 与 signUp 侧 hasPaidRecordWithAmount 的等额口径一致）。
     * 金额一律取服务端 activity.deposit，客户端金额忽略。
     */
    private SignUpPaymentQuote quoteSignUpPayment(String bizId, String userId) {
        if (!StringUtils.hasText(bizId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "活动ID不能为空");
        }
        var activity = signUpService.getById(bizId);
        if (activity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "报名活动不存在");
        }
        if (activity.getState() != 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "活动状态不允许支付（已关闭或已结束）");
        }
        // 截止预检: 截止后付款报名必被拒，避免"付款后无资格"的滞留资金（最终以 signUp 的校验为准）
        if (activity.getDeadline() != null && activity.getDeadline().isBefore(LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "报名已截止，无需支付");
        }
        // 免费活动无需支付，报名不走支付单 — 直接拒绝建单防误收款
        if (activity.getDeposit() == null || activity.getDeposit().signum() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该活动为免费活动，无需支付");
        }
        if (signUpService.hasSignedUp(bizId, userId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已报名该活动，无需重复支付");
        }
        // 支付记录幂等检查: PAID(等额) → 拒绝重复支付；PENDING → 复用原订单号
        List<PayRecord> history = this.list(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getUserId, userId)
                .eq(PayRecord::getOrderType, "SIGNUP")
                .eq(PayRecord::getRelatedId, bizId)
                .orderByDesc(PayRecord::getCreateTime));
        String reusableOrderNum = null;
        if (history != null) {
            for (PayRecord rec : history) {
                boolean amountMatches = rec.getAmount() != null
                        && rec.getAmount().compareTo(activity.getDeposit()) == 0;
                if (java.util.Objects.equals(PayState.PAID.getCode(), rec.getPayState()) && amountMatches) {
                    throw new BusinessException(ErrorCode.ORDER_ALREADY_PAID, "已支付过该活动报名费，请直接报名");
                }
                if (reusableOrderNum == null
                        && java.util.Objects.equals(PayState.PENDING.getCode(), rec.getPayState())
                        && StringUtils.hasText(rec.getOrderNum())) {
                    reusableOrderNum = rec.getOrderNum();
                }
            }
        }
        return new SignUpPaymentQuote(activity.getDeposit(), reusableOrderNum);
    }

    /** SIGNUP 下单报价: 服务端活动押金 + 可复用的待支付订单号（无则为 null） */
    private record SignUpPaymentQuote(BigDecimal deposit, String reusableOrderNum) {}

    /**
     * V5-R1-4修复(P2): 下单并发互斥锁（PARTY/SIGNUP 共用 — 两业务均无 orderPayNumber 认领列，
     * SECONDHAND/ERRAND 同款 CAS 认领不可用，查询式幂等对并发双击不设防（两请求都查不到
     * PENDING → 各建一笔可支付 PENDING 单）。Redis SETNX（key=pay:create:{bizType}:{bizId}:{userId}，
     * 30s TTL 兜底进程崩溃残留），事务结束后（commit/rollback 均触发 afterCompletion）释放，
     * 正常"取消支付后立即重试"不受 30s 窗口影响。Redis 异常时降级放行（可用性优先，
     * 查询式幂等 quote 仍兜底单线程重复下单）。
     */
    private void acquireCreateLock(String bizType, String bizId, String userId) {
        if (!StringUtils.hasText(bizId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "业务ID不能为空");
        }
        String lockKey = "pay:create:" + bizType + ":" + bizId + ":" + userId;
        try {
            Boolean absent = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, "1", Duration.ofSeconds(30));
            if (Boolean.FALSE.equals(absent)) {
                log.warn("支付下单并发互斥命中(存在进行中的下单请求): key={}", lockKey);
                throw new BusinessException(ErrorCode.CONFLICT, "已存在进行中的支付");
            }
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        try {
                            stringRedisTemplate.delete(lockKey);
                        } catch (Exception e) {
                            log.warn("支付下单锁释放失败(30s TTL 兜底过期): key={}", lockKey);
                        }
                    }
                });
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception redisEx) {
            log.warn("支付下单锁获取异常(Redis不可用?), 降级放行: key={}, err={}", lockKey, redisEx.getMessage());
        }
    }

    /**
     * V5-R1-3配套: 组局履约被永久拒绝（满员/已关闭）后的自动原路退款 — 系统主动通道，
     * 调用既有 2 参用户通道 refundWithOrderNum（此时用户未加入，"已加入拒退"校验天然通过；
     * PARTY 无钱包入账，recoverCreditedFundsForRefund 走 default 无需回收）。
     * 退款未受理/异常时落 PARTY_REFUND_MANUAL 补偿记录（findPending 重放范围外的人工类型，
     * 保证运营台账可见，杜绝"仅一行 warn 无台账"的漏退客诉）。
     */
    private void autoRefundPartyPayment(String orderNum, PayRecord record, String partyId) {
        if (record.getAmount() == null || record.getAmount().signum() <= 0) {
            log.error("组局自动退款中止(支付单金额缺失, 需人工介入): orderNum={}, partyId={}", orderNum, partyId);
            recordPartyRefundCompensation(orderNum, record, partyId, "支付单金额缺失，无法自动退款");
            return;
        }
        try {
            int result = refundWithOrderNum(record.getAmount(), orderNum);
            if (result == 1) {
                log.info("组局履约失败自动退款已受理: orderNum={}, partyId={}, amount={}",
                        orderNum, partyId, record.getAmount());
            } else if (result != 2) {
                // 0=额度CAS失败/渠道未受理 — 落台账防漏退；2=已全额退过，幂等无需再退
                recordPartyRefundCompensation(orderNum, record, partyId,
                        "自动退款未受理(refundWithOrderNum 返回 " + result + ")");
            }
        } catch (Exception refundEx) {
            log.error("组局自动退款异常, 落补偿表(需人工介入): orderNum={}, partyId={}, err={}",
                    orderNum, partyId, refundEx.getMessage(), refundEx);
            recordPartyRefundCompensation(orderNum, record, partyId, "自动退款异常: " + refundEx.getMessage());
        }
    }

    /** 组局退款人工台账记录（构造失败仅告警，不抛出 — 避免掩盖主流程异常路径） */
    private void recordPartyRefundCompensation(String orderNum, PayRecord record, String partyId, String reason) {
        try {
            paymentCompensationService.recordCompensation(orderNum, record.getUserId(), record.getAmount(),
                    "PARTY_REFUND_MANUAL", partyId, "组局履约失败退款未完成(需人工核对是否原路退回): " + reason);
        } catch (Exception compEx) {
            log.error("组局退款补偿记录失败(需人工介入): orderNum={}, partyId={}, err={}",
                    orderNum, partyId, compEx.getMessage(), compEx);
        }
    }

    private String inferOrderType(String orderNum) {
        if (orderNum == null) return "ORDER";
        if (orderNum.startsWith("signup_") || orderNum.contains("_signup_")) return "SIGNUP";
        if (orderNum.startsWith("vip_")) return "VIP";
        if (orderNum.startsWith("recharge_")) return "RECHARGE";
        if (orderNum.startsWith("sevenDay_")) return "SEVEN_DAY";
        if (orderNum.startsWith("clockIn_")) return "CLOCK_IN";
        if (orderNum.startsWith("admire_")) return "ADMIRE";
        // 收尾修复: AI积分(资源点)充值订单类型推断（此前缺失 → 履约落入 default 分支不入账）
        String lowerOrderNum = orderNum.toLowerCase();
        if (lowerOrderNum.startsWith("ai_token") || lowerOrderNum.startsWith("aitoken")) return "AI_TOKEN";
        return "ORDER";
    }

    private void fulfillBusinessOrder(String orderNum, String transactionId, PayRecord record) {
        String orderType = record.getOrderType();
        if (!StringUtils.hasText(orderType)) {
            orderType = inferOrderType(orderNum);
        }
        fulfillBusinessOrder(orderNum, transactionId, record, orderType, false);
    }

    /**
     * 业务履约 — P1-T1.3/T1.7: 充值/赞赏失败落补偿表，不静默吞异常
     */
    private void fulfillBusinessOrder(String orderNum, String transactionId, PayRecord record,
                                       String orderType, boolean isRetry) {
        try {
            switch (orderType) {
                case "ORDER", "ERRAND" -> {
                    // D3-06修复(b): 跑腿订单履约 — 支付成功后按 orderPayNumber（relatedId 兜底）
                    // CAS 将跑腿单 PENDING→PAID 并写入支付单号，接单大厅(pageErrandList 仅展示 PAID)才能看到。
                    // 失败落补偿表(ERRAND_FULFILL)由 retryCompensations 重放，配合对账定时任务双兜底。
                    fulfillErrandOrder(orderNum, record, orderType, isRetry);
                }
                case "SIGNUP" -> log.info("报名活动支付履约: orderNum={}", orderNum);
                case "PARTY" -> {
                    // 功能A(组局付费真代收): 支付成功回调 → 真正占名额加入组局（先支付后占位，与 SIGNUP 对称）。
                    // joinParty 内部校验 PAID 记录(同事务可见本回调刚写入的 PAID) + CAS 容量 + uk_party_user 唯一键兜底:
                    //   - 回调/MQ 重投: 用户已加入 → joinParty 抛业务异常（幂等命中，吞掉不重试、不退款）
                    //   - 满员/已关闭等永久性业务拒绝: 自动原路退款（V5-R1-3修复），失败落补偿表兜底
                    //   - 其余异常上抛 → 复用下方通用 catch 的 MQ FULFILL_RETRY 重试管线
                    String partyId = record.getRelatedId();
                    if (!StringUtils.hasText(partyId)) {
                        log.error("组局支付履约失败(支付单缺少relatedId, 需人工核对): orderNum={}, userId={}",
                                orderNum, record.getUserId());
                        return;
                    }
                    try {
                        partyService.joinParty(partyId, record.getUserId());
                        log.info("组局支付履约成功(占名额): orderNum={}, partyId={}, userId={}",
                                orderNum, partyId, record.getUserId());
                    } catch (BusinessException e) {
                        // V5-R1-3修复(P2): 满员/已关闭等永久拒绝不再仅 log.warn — 付款人已扣款必须可回，
                        // 自动按用户通道原路退款（refundWithOrderNum 2参重载；退款本校验"已加入拒退"在
                        // 此场景天然通过——能被拒绝履约说明未占名额）。先做幂等甄别: "已加入"属回调重投命中，
                        // 若退款则成"席位+退款双得"白嫖，必须保留原吞掉语义。
                        boolean alreadyJoined = false;
                        try {
                            alreadyJoined = partyService.hasJoined(partyId, record.getUserId());
                        } catch (Exception idemEx) {
                            log.warn("组局履约幂等甄别失败，保守走人工台账不自动退款: orderNum={}, err={}",
                                    orderNum, idemEx.getMessage());
                            recordPartyRefundCompensation(orderNum, record, partyId,
                                    "履约被拒绝且幂等甄别异常，未自动退款(需人工核对): " + e.getMessage());
                            return;
                        }
                        if (alreadyJoined) {
                            log.info("组局支付履约幂等命中(用户已加入, 不退款不重试): orderNum={}, partyId={}, userId={}",
                                    orderNum, partyId, record.getUserId());
                            return;
                        }
                        log.warn("组局支付履约被业务拒绝(满员/已关闭等永久拒绝), 自动原路退款: orderNum={}, partyId={}, userId={}, reason={}",
                                orderNum, partyId, record.getUserId(), e.getMessage());
                        autoRefundPartyPayment(orderNum, record, partyId);
                    }
                }
                case "VIP" -> log.info("VIP支付履约: orderNum={}", orderNum);
                case "RECHARGE" -> {
                    // P1-T1.3: 充值入账，失败落补偿表（不吞异常）
                    try {
                        walletService.addBalanceInternal(record.getUserId(), record.getAmount(),
                                "充值入账(订单号: " + orderNum + ")", "SYSTEM_PAY_CALLBACK");
                        log.info("充值入账成功: userId={}, amount={}", record.getUserId(), record.getAmount());
                    } catch (Exception e) {
                        log.error("充值入账失败，已落补偿表: orderNum={}, userId={}, err={}",
                                orderNum, record.getUserId(), e.getMessage(), e);
                        paymentCompensationService.recordCompensation(
                                orderNum, record.getUserId(), record.getAmount(),
                                "RECHARGE", null, e.getMessage());
                    }
                }
                case "SEVEN_DAY" -> log.info("七日情侣支付履约: orderNum={}", orderNum);
                case "CLOCK_IN" -> {
                    log.info("打卡支付履约(事件驱动): orderNum={}", orderNum);
                    eventPublisher.publish(new PaymentCompletedEvent(orderNum, record.getUserId(),
                            record.getAmount(), "CLOCK_IN"));
                }
                case "SECONDHAND" -> {
                    var secondhandItem = secondhandService.getOne(
                            new LambdaQueryWrapper<com.feige.service.domain.trade.entity.Secondhand>()
                                    .eq(com.feige.service.domain.trade.entity.Secondhand::getOrderPayNumber, orderNum), false);
                    if (secondhandItem != null) {
                        // P0-1/P0-3修复: 单次CAS UPDATE同时完成:
                        //   1. escrowState → 0(待确认)
                        //   2. orderState 1→2(已售/待收货)
                        //   3. finishTime=now(启动7天自动确认倒计时)
                        // 条件: escrowState为null或-1(未初始化)且orderState=1(已预订/待支付)
                        // 这消除了finishTime永远不写入的死锁问题
                        boolean affected = secondhandService.update(new LambdaUpdateWrapper<com.feige.service.domain.trade.entity.Secondhand>()
                                .eq(com.feige.service.domain.trade.entity.Secondhand::getId, secondhandItem.getId())
                                .eq(com.feige.service.domain.trade.entity.Secondhand::getOrderState, 1)
                                .and(w -> w.isNull(com.feige.service.domain.trade.entity.Secondhand::getEscrowState)
                                        .or().eq(com.feige.service.domain.trade.entity.Secondhand::getEscrowState, -1))
                                .set(com.feige.service.domain.trade.entity.Secondhand::getEscrowState, 0)
                                .set(com.feige.service.domain.trade.entity.Secondhand::getOrderState, 2)
                                .set(com.feige.service.domain.trade.entity.Secondhand::getFinishTime, LocalDateTime.now())
                                .set(com.feige.service.domain.trade.entity.Secondhand::getUpdateTime, LocalDateTime.now()));
                        if (affected) {
                            log.info("二手交易担保初始化+状态联动: orderNum={}, itemId={}, orderState 1→2, finishTime已设置",
                                    orderNum, secondhandItem.getId());
                            // P2: 结算模式挂点① —— 微信分账模式下登记分账接收方/待分账状态
                            if (settlementService != null) {
                                settlementService.onSecondhandPaid(secondhandItem.getId(),
                                        secondhandItem.getPublisherId(), transactionId);
                            }
                        } else {
                            // 可能是 escrowState 已有值（重复回调）或 orderState 不是 1（已被其他流程处理）
                            log.warn("二手交易担保初始化跳过(CAS未命中): orderNum={}, currentOrderState={}, currentEscrowState={}",
                                    orderNum, secondhandItem.getOrderState(), secondhandItem.getEscrowState());
                        }
                    }
                }
                case "ADMIRE" -> {
                    // P1-T1.7: 赞赏结算到作者用户钱包
                    String authorId = record.getRelatedId();
                    if (authorId != null && record.getAmount() != null) {
                        try {
                            userWalletService.addBalance(authorId, record.getAmount(), 3,
                                    orderNum, "赞赏结算(订单: " + orderNum + ")");
                            log.info("赞赏结算成功: authorId={}, amount={}", authorId, record.getAmount());
                        } catch (Exception e) {
                            log.error("赞赏结算失败，已落补偿表: orderNum={}, authorId={}, err={}",
                                    orderNum, authorId, e.getMessage(), e);
                            paymentCompensationService.recordCompensation(
                                    orderNum, authorId, record.getAmount(),
                                    "ADMIRE_SETTLE", authorId, e.getMessage());
                        }
                    }
                }
                case "AI_TOKEN" -> {
                    // 收尾修复(P0资金): AI积分(资源点)充值履约 — 此前 switch 无该分支，
                    // 用户购买 AI 积分支付成功后不入账。换算: 1元=100资源点，
                    // 与小程序充值页套餐基准一致(package_misc/pages/recharge: 100点=1元/500点=5元)。
                    // rechargeToken 以 orderNum 为幂等键，重复回调不会重复入账。
                    try {
                        int tokens = yuanToTokens(record.getAmount());
                        aiTokenService.rechargeToken(record.getUserId(), tokens, orderNum);
                        log.info("AI积分充值入账成功: userId={}, amount={}元, tokens={}, orderNum={}",
                                record.getUserId(), record.getAmount(), tokens, orderNum);
                    } catch (Exception e) {
                        log.error("AI积分充值入账失败，已落补偿表: orderNum={}, userId={}, err={}",
                                orderNum, record.getUserId(), e.getMessage(), e);
                        paymentCompensationService.recordCompensation(
                                orderNum, record.getUserId(), record.getAmount(),
                                "AI_TOKEN", null, e.getMessage());
                    }
                }
                default -> log.info("未知订单类型支付履约: orderNum={}, orderType={}", orderNum, orderType);
            }
        } catch (Exception e) {
            if (isRetry) {
                log.error("支付履约重试仍失败(需人工介入): orderNum={}, err={}", orderNum, e.getMessage(), e);
            } else {
                log.error("支付履约失败(已入MQ重试): orderNum={}, err={}", orderNum, e.getMessage(), e);
                // Bug #117: MQ发送移到事务提交后执行（afterCommit），确保DB事务已提交才发MQ
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override
                            public void afterCommit() {
                                try {
                                    messageProducer.sendPaymentCallbackMessage(orderNum, "FULFILL_RETRY");
                                } catch (Exception mqEx) {
                                    log.error("支付履约失败且MQ也失败(需人工介入): orderNum={}", orderNum, mqEx.getMessage(), mqEx);
                                }
                            }
                        });
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void retryFulfillOrder(String orderNum) {
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getOrderNum, orderNum), false);
        if (record == null) return;
        String orderType = record.getOrderType();
        if (!StringUtils.hasText(orderType)) {
            orderType = inferOrderType(orderNum);
        }
        fulfillBusinessOrder(orderNum, record.getTransactionId(), record, orderType, true);
    }

    /**
     * D3-06修复(b): 跑腿订单支付履约。
     * 按 orderPayNumber 定位跑腿单（relatedId 兜底，兼容 createPayment 认领前已建支付单的历史路径），
     * CAS 将跑腿单 PENDING→PAID 并回写支付单号。找不到跑腿单或推进失败时落 ERRAND_FULFILL 补偿记录，
     * 由 retryCompensations 与对账定时任务双重兜底，不再静默丢弃（此前 switch 无 ERRAND 分支、
     * default 仅打日志，支付成功后跑腿单永远停在 PENDING，接单大厅永久为空）。
     */
    private void fulfillErrandOrder(String orderNum, PayRecord record, String orderType, boolean isRetry) {
        ErrandOrder errand = errandOrderService.getOne(new LambdaQueryWrapper<ErrandOrder>()
                .eq(ErrandOrder::getOrderPayNumber, orderNum), false);
        if (errand == null && StringUtils.hasText(record.getRelatedId())) {
            errand = errandOrderService.getById(record.getRelatedId());
        }
        if (errand == null) {
            log.error("跑腿订单履约失败(未找到对应跑腿订单): orderNum={}, relatedId={}, orderType={}, isRetry={}",
                    orderNum, record.getRelatedId(), orderType, isRetry);
            // relatedId 为空的泛化 ORDER 支付单（历史/非跑腿用途）仅告警不入补偿队列，避免噪音;
            // 带关联ID却查不到跑腿单的才落补偿供人工核对
            if (StringUtils.hasText(record.getRelatedId())) {
                recordErrandFulfillCompensation(orderNum, record, record.getRelatedId(),
                        "未找到对应跑腿订单(需人工核对): orderType=" + orderType);
            }
            return;
        }
        if (tryAdvanceErrandToPaid(orderNum, errand.getId())) {
            log.info("跑腿订单支付履约成功: orderNum={}, errandId={}", orderNum, errand.getId());
            return;
        }
        // CAS 未命中: 幂等命中（已 PAID 且支付单号一致，重复回调/MQ 重试）视为成功
        ErrandOrder latest = errandOrderService.getById(errand.getId());
        if (latest != null && java.util.Objects.equals(ErrandOrderState.PAID.getCode(), latest.getOrderState())
                && orderNum.equals(latest.getOrderPayNumber())) {
            log.info("跑腿订单履约幂等命中(已是已支付状态): orderNum={}, errandId={}", orderNum, errand.getId());
            return;
        }
        int currentState = latest == null ? -1 : latest.getOrderState();
        log.error("跑腿订单履约CAS未命中且非幂等命中，落补偿表: orderNum={}, errandId={}, currentState={}",
                orderNum, errand.getId(), currentState);
        recordErrandFulfillCompensation(orderNum, record, errand.getId(),
                "跑腿订单支付履约推进失败(当前状态: " + currentState + ")");
    }

    /**
     * 跑腿履约补偿记录（记录构造失败仅告警，不抛出 — 避免掩盖主流程异常路径）
     */
    private void recordErrandFulfillCompensation(String orderNum, PayRecord record,
                                                 String relatedId, String reason) {
        if (!StringUtils.hasText(record.getUserId()) || record.getAmount() == null) {
            log.error("跑腿履约失败且支付单缺少 userId/amount，无法落补偿记录(需人工核对): orderNum={}, relatedId={}",
                    orderNum, relatedId);
            return;
        }
        try {
            paymentCompensationService.recordCompensation(orderNum, record.getUserId(), record.getAmount(),
                    "ERRAND_FULFILL", relatedId, reason);
        } catch (Exception compEx) {
            log.error("跑腿履约补偿记录失败(需人工介入): orderNum={}, err={}", orderNum, compEx.getMessage(), compEx);
        }
    }

    /**
     * CAS: 跑腿单 PENDING→PAID 并回写支付单号（仅待支付订单可推进）。
     * 履约/补偿重放/对账定时任务共用，天然幂等。
     */
    private boolean tryAdvanceErrandToPaid(String orderNum, String errandId) {
        return errandOrderService.update(new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, errandId)
                .eq(ErrandOrder::getOrderState, ErrandOrderState.PENDING.getCode())
                .set(ErrandOrder::getOrderState, ErrandOrderState.PAID.getCode())
                .set(ErrandOrder::getOrderPayNumber, orderNum)
                .set(ErrandOrder::getIsPublic, 1)
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
    }

    // ==================== P1-T1.3/T1.6: 补偿重试 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void retryCompensations() {
        // D3-07修复: findPending 已排除仅人工类型(PAYMENT_DLX/TRANSFER_RECONCILE)，
        // 死信积压不再占满每批 50 条饿死真实资金补偿重放
        List<PaymentCompensation> pending = paymentCompensationService.findPending(50);
        for (PaymentCompensation comp : pending) {
            try {
                switch (comp.getCompType()) {
                    case "RECHARGE" -> {
                        walletService.addBalanceInternal(comp.getUserId(), comp.getAmount(),
                                "充值入账补偿重试(订单: " + comp.getOrderNum() + ")", "SYSTEM_PAY_CALLBACK");
                        paymentCompensationService.markCompensated(comp.getId());
                        log.info("充值补偿重试成功: orderNum={}", comp.getOrderNum());
                    }
                    case "ESCROW_RELEASE" -> {
                        walletService.addBalanceInternal(comp.getUserId(), comp.getAmount(),
                                "二手放款补偿重试(订单: " + comp.getOrderNum() + ")", "SECONDHAND_ESCROW");
                        paymentCompensationService.markCompensated(comp.getId());
                        log.info("二手放款补偿重试成功: orderNum={}", comp.getOrderNum());
                    }
                    case "ADMIRE_SETTLE" -> {
                        userWalletService.addBalance(comp.getUserId(), comp.getAmount(), 3,
                                comp.getOrderNum(), "赞赏结算补偿重试(订单: " + comp.getOrderNum() + ")");
                        paymentCompensationService.markCompensated(comp.getId());
                        log.info("赞赏结算补偿重试成功: orderNum={}", comp.getOrderNum());
                    }
                    case "AI_TOKEN" -> {
                        // 收尾修复: AI积分充值补偿重试（与履约分支同 orderNum 幂等键，重放安全）。
                        // D3-10修复配套: rechargeToken 幂等键在"入账结果不明"时保留，重放会被幂等拦截跳过，
                        // 不再出现删除幂等键后的补偿重放双倍入账
                        aiTokenService.rechargeToken(comp.getUserId(), yuanToTokens(comp.getAmount()),
                                comp.getOrderNum());
                        paymentCompensationService.markCompensated(comp.getId());
                        log.info("AI积分补偿重试成功: orderNum={}", comp.getOrderNum());
                    }
                    case "TRANSFER_REFUND" -> {
                        walletService.restoreRiderBalance(comp.getUserId(), comp.getAmount(),
                                "提现失败退回补偿重试(明细单号: " + comp.getOrderNum() + ")");
                        paymentCompensationService.markCompensated(comp.getId());
                        log.info("提现退回补偿重试成功: orderNum={}", comp.getOrderNum());
                    }
                    case "ERRAND_FULFILL" -> {
                        // D3-06修复: 跑腿履约补偿重放 — CAS PENDING→PAID（幂等，与履约/对账共用同一推进方法）
                        if (StringUtils.hasText(comp.getRelatedId())
                                && tryAdvanceErrandToPaid(comp.getOrderNum(), comp.getRelatedId())) {
                            paymentCompensationService.markCompensated(comp.getId());
                            log.info("跑腿履约补偿重试成功: orderNum={}", comp.getOrderNum());
                        } else {
                            ErrandOrder latest = StringUtils.hasText(comp.getRelatedId())
                                    ? errandOrderService.getById(comp.getRelatedId()) : null;
                            if (latest != null
                                    && java.util.Objects.equals(ErrandOrderState.PAID.getCode(), latest.getOrderState())
                                    && comp.getOrderNum().equals(latest.getOrderPayNumber())) {
                                paymentCompensationService.markCompensated(comp.getId());
                                log.info("跑腿履约补偿幂等命中(订单已支付): orderNum={}", comp.getOrderNum());
                            } else {
                                log.error("跑腿履约补偿重试失败(订单不可推进，需人工核对): compId={}, orderNum={}, relatedId={}",
                                        comp.getId(), comp.getOrderNum(), comp.getRelatedId());
                                paymentCompensationService.incrementRetryCount(comp.getId());
                            }
                        }
                    }
                    case "REFUND_FAIL_RESTORE" -> {
                        // D3-02修复: 退款失败钱包回补补偿重放（relatedId 存钱包变更类型）
                        int changeType = 1;
                        try {
                            changeType = Integer.parseInt(comp.getRelatedId());
                        } catch (Exception parseEx) {
                            log.warn("退款回补补偿记录变更类型解析失败，按充值入账(1)处理: compId={}, relatedId={}",
                                    comp.getId(), comp.getRelatedId());
                        }
                        userWalletService.addBalance(comp.getUserId(), comp.getAmount(), changeType,
                                comp.getOrderNum(), "退款失败回补补偿重试(退款流水: " + comp.getOrderNum() + ")");
                        paymentCompensationService.markCompensated(comp.getId());
                        log.info("退款失败回补补偿重试成功: refundFlowNo={}, userId={}",
                                comp.getOrderNum(), comp.getUserId());
                    }
                    case "AI_TOKEN_REFUND_RESTORE" -> {
                        // D3-04配套: 资源点回补补偿重放
                        if (aiTokenService == null) {
                            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "资源点服务不可用");
                        }
                        aiTokenService.refundRestoreTokens(comp.getUserId(), yuanToTokens(comp.getAmount()),
                                comp.getOrderNum());
                        paymentCompensationService.markCompensated(comp.getId());
                        log.info("资源点回补补偿重试成功: refundFlowNo={}, userId={}",
                                comp.getOrderNum(), comp.getUserId());
                    }
                    default -> {
                        // D3-07配套: 未知类型不再无限空转 — 递增重试计数，达上限后封存(status=2)供人工核对
                        log.warn("补偿重试遇到未知类型，按轮次老化封存: compId={}, compType={}, orderNum={}",
                                comp.getId(), comp.getCompType(), comp.getOrderNum());
                        paymentCompensationService.incrementRetryCount(comp.getId());
                    }
                }
            } catch (Exception e) {
                log.error("补偿重试失败: orderNum={}, err={}", comp.getOrderNum(), e.getMessage(), e);
                paymentCompensationService.incrementRetryCount(comp.getId());
            }
        }
        // D3-07修复: 仅人工类型不自动执行资金操作，每轮限量(10条)按 createTime 升序老化 —
        // 递增重试计数，达上限(10次)后封存为 status=2(已放弃)供管理端人工核对。
        // 保证死信/对账记录有界流转，同时不阻塞上方自动补偿批次。
        List<PaymentCompensation> manualPending = paymentCompensationService.findManualPending(10);
        for (PaymentCompensation comp : manualPending) {
            log.warn("仅人工补偿记录老化处理(不自动执行，达上限后封存待人工核对): compId={}, compType={}, orderNum={}, retryCount={}",
                    comp.getId(), comp.getCompType(), comp.getOrderNum(), comp.getRetryCount());
            paymentCompensationService.incrementRetryCount(comp.getId());
        }
    }

    // ==================== D3-06(d)/P2-12: 对账与超时关单 ====================

    /** 对账时间窗（天）: 只扫描最近 N 天内创建的 PAID 单（性能审计 A-P0-3） */
    static final int RECONCILE_WINDOW_DAYS = 7;
    /** 对账分批大小: 每批 LIMIT 条数（性能审计 A-P0-3）。
     * 注意: 全局 PaginationInnerInterceptor maxLimit=100（MybatisPlusConfig）会把超过 100 的
     * LIMIT 静默截为 100，实际每批最多返回 100 条 — 因此循环终止以"空批"为唯一条件，
     * 不得用 batch.size() 与本常量比较判满批（V6-R2-2: 原实现 100 &lt; 500 第一批后必退出）。 */
    static final long RECONCILE_BATCH_SIZE = 500L;
    /** D3-08: 提现单 REFUNDING 超时告警阈值（分钟）— 正常路径微信终态回调分钟级驱动状态推进 */
    static final int WITHDRAW_STUCK_THRESHOLD_MINUTES = 30;
    /** D3-08: 二手订单 escrow=0(托管中) 未推进告警阈值（天）— 与 autoConfirmEscrow 的 7 天自动确认窗口对齐 */
    static final int ESCROW_UNSETTLED_THRESHOLD_DAYS = 7;
    /** D3-08: 告警类对账单轮扫描上限 — 防异常堆积时 log 洪泛，未扫到的记录下一轮继续告警 */
    static final long RECONCILE_ALERT_BATCH_LIMIT = 50L;

    /**
     * 构建履约对账的批次查询（包私有便于单测校验窗口/游标语义）:
     * <pre>
     * SELECT ... FROM bbs_pay_record
     * WHERE payState = 1(PAID)
     *   AND orderType IN ('ERRAND','ORDER')
     *   AND createTime &gt;= :windowStart   -- 时间窗收敛（V38 idx_pay_state_type_time）
     *   AND createTime &lt; :graceTime      -- 5 分钟宽限期
     *   AND id &gt; :lastId                  -- 游标分批
     * ORDER BY id ASC
     * </pre>
     * LIMIT 由调用方 Page(1, {@link #RECONCILE_BATCH_SIZE}, searchCount=false) 追加
     * （全局 maxLimit=100 截后实际每批 ≤100 条，调用方以空批为唯一终止条件 — V6-R2-2）。
     */
    LambdaQueryWrapper<PayRecord> buildReconcileBatchWrapper(LocalDateTime windowStart, LocalDateTime graceTime, long lastId) {
        return new LambdaQueryWrapper<PayRecord>()
                .select(PayRecord::getId, PayRecord::getOrderNum, PayRecord::getUserId,
                        PayRecord::getAmount, PayRecord::getOrderType, PayRecord::getRelatedId)
                .eq(PayRecord::getPayState, PayState.PAID.getCode())
                .in(PayRecord::getOrderType, "ERRAND", "ORDER")
                .ge(PayRecord::getCreateTime, windowStart)
                .lt(PayRecord::getCreateTime, graceTime)
                .gt(PayRecord::getId, lastId)
                .orderByAsc(PayRecord::getId);
    }

    /**
     * D3-06修复(d): 跑腿履约对账 — 扫描"PayRecord 已 PAID 但跑腿单仍 PENDING"的订单重放履约。
     * <p>
     * 覆盖范围（对 D3-08 "提交后、执行前崩溃"窗口的说明）:
     * <ul>
     *   <li>覆盖: 支付成功(PAID)但跑腿单未推进的全部场景 — 回调履约 CAS 失败、履约异常且 MQ
     *       补偿消息丢失、进程在事务提交后/履约执行前崩溃（afterCommit 不保证执行）。</li>
     *   <li>不覆盖（仍为已知缺口，需后续单独对账任务）: 提现转账 afterCommit 崩溃（提现单停留
     *       REFUNDING 且无微信回调）、骑手入账/担保打款 afterCommit 崩溃（FINISHED/escrow=1 但未入账）—
     *       这两类是"业务状态已推进但资金动作未发生"，与本任务的"资金已收但履约未发生"方向相反。</li>
     * </ul>
     * 幂等: tryAdvanceErrandToPaid 仅允许 PENDING→PAID，重复执行安全。
     * <p>
     * 有界扫描（性能审计 A-P0-3）: 原实现无时间上限、无 LIMIT — 全部历史 PAID 单每 10 分钟
     * 被整表重扫一遍，且循环内按 order_pay_number 反查（已由 V38 idx_errand_pay_number 覆盖）。
     * 现改为: ① 时间窗收敛 — 只扫最近 {@link #RECONCILE_WINDOW_DAYS} 天内创建的 PAID 单
     * （扫描列组合由 V38 idx_pay_state_type_time 覆盖）；② LIMIT 分批 — 按 id 游标循环拉取，
     * 纯游标推进、空批才终止（全局 maxLimit=100 会把 {@link #RECONCILE_BATCH_SIZE} 截为 100，
     * 满批判断不可用，见 V6-R2-2）；③ 每批完成/跳过/汇总打点日志。
     *
     * @return 本轮成功推进的跑腿单数量
     */
    @Override
    public int reconcileErrandFulfillment() {
        LocalDateTime now = LocalDateTime.now();
        // 5 分钟宽限期: 给正常回调履约让路，只兜底"迟迟未履约"的订单
        LocalDateTime graceTime = now.minusMinutes(5);
        // 时间窗收敛: 更早的历史单若确未履约，属需人工介入的陈旧差异，不再无限重扫
        LocalDateTime windowStart = now.minusDays(RECONCILE_WINDOW_DAYS);
        int reconciled = 0;
        int skipped = 0;
        long scanned = 0;
        int batchNo = 0;
        long lastId = 0L;
        while (true) {
            // Page searchCount=false: 仅追加 LIMIT 不发 COUNT；id 游标递进避免深分页 OFFSET。
            // V6-R2-2: 全局 maxLimit=100 会把请求的 LIMIT 500 截为 100 — 终止条件只能是"空批"，
            // 不能以 batch.size() < RECONCILE_BATCH_SIZE 判满批（那会每轮只扫前 100 条即退出，
            // 窗口内 id 靠后的未履约单永不被补偿）。
            List<PayRecord> batch = page(new Page<>(1, RECONCILE_BATCH_SIZE, false),
                    buildReconcileBatchWrapper(windowStart, graceTime, lastId)).getRecords();
            if (batch.isEmpty()) {
                break;
            }
            batchNo++;
            lastId = batch.get(batch.size() - 1).getId();
            for (PayRecord record : batch) {
                scanned++;
                try {
                    ErrandOrder errand = errandOrderService.getOne(new LambdaQueryWrapper<ErrandOrder>()
                            .eq(ErrandOrder::getOrderPayNumber, record.getOrderNum()), false);
                    if (errand == null && StringUtils.hasText(record.getRelatedId())) {
                        errand = errandOrderService.getById(record.getRelatedId());
                    }
                    if (errand == null
                            || !java.util.Objects.equals(ErrandOrderState.PENDING.getCode(), errand.getOrderState())) {
                        // 无跑腿单或已非待支付（已推进/已取消），无需对账
                        skipped++;
                        log.debug("跑腿履约对账跳过: orderNum={}（无对应跑腿单或状态已推进）", record.getOrderNum());
                        continue;
                    }
                    if (tryAdvanceErrandToPaid(record.getOrderNum(), errand.getId())) {
                        reconciled++;
                        log.warn("跑腿履约对账补偿: 支付已成功但订单停留待支付，已重放履约: orderNum={}, errandId={}",
                                record.getOrderNum(), errand.getId());
                    }
                } catch (Exception e) {
                    log.error("跑腿履约对账单笔失败: orderNum={}, err={}", record.getOrderNum(), e.getMessage(), e);
                }
            }
            // V6-R2-2: 每批打点（batchNo/批实际条数/游标/扫描/跳过/补偿累计）便于观测扫描进度与覆盖率
            log.info("跑腿履约对账批次完成: batchNo={}, batchSize={}, cursorId={}, cumulativeScanned={}, cumulativeSkipped={}, cumulativeReconciled={}",
                    batchNo, batch.size(), lastId, scanned, skipped, reconciled);
        }
        if (scanned > 0) {
            log.info("跑腿履约对账扫描完成: windowDays={}, batches={}, scanned={}, reconciled={}, skipped={}",
                    RECONCILE_WINDOW_DAYS, batchNo, scanned, reconciled, skipped);
        }
        if (reconciled > 0) {
            log.warn("跑腿履约对账完成: 本轮重放 {} 笔", reconciled);
        }
        return reconciled;
    }

    /**
     * P2-12修复: 超时关单 — 关闭创建超过 30 分钟仍 PENDING 的支付单，并释放其持有的预订/认领:
     * <ul>
     *   <li>SECONDHAND: 清空 orderPayNumber/applicantId、orderState 1→0（商品回到在售，
     *       releaseExpiredOrders 的"存在支付单跳过"分支不再被 PENDING 单无限期绕过）；</li>
     *   <li>ERRAND/ORDER: 清空跑腿单 orderPayNumber（保持 PENDING 待支付，允许重新发起支付认领）。</li>
     * </ul>
     * 与回调竞态: ① 先调微信 closeOrder 确认渠道侧不可能再支付（ORDERPAID 则跳过本单交给回调）；
     * ② 本地 CAS 仅允许 PENDING→CLOSED，回调 handlePaySuccess 的 eq(PENDING) CAS 与之互斥，
     * 二者必有一个失败，不会出现"关单后又履约"。
     *
     * @return 本轮关单数量
     */
    @Override
    public int closeExpiredPendingPayments() {
        LocalDateTime expireTime = LocalDateTime.now().minusMinutes(30);
        // 仅处理微信渠道且持有业务预订/认领的类型; 虚拟支付(RECHARGE等)不锁业务、天阙无对应关单接口
        List<PayRecord> expired = list(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getPayState, PayState.PENDING.getCode())
                .eq(PayRecord::getPayType, "WECHAT")
                .in(PayRecord::getOrderType, "SECONDHAND", "ERRAND", "ORDER")
                .lt(PayRecord::getCreateTime, expireTime));
        if (expired.isEmpty()) {
            return 0;
        }
        int closed = 0;
        for (PayRecord record : expired) {
            try {
                if (!closeWeChatOrderQuietly(record.getOrderNum())) {
                    // 渠道关单失败或订单在渠道侧已支付（等待回调驱动履约），本轮跳过
                    continue;
                }
                // CAS PENDING→CLOSED（与支付回调竞态互斥）
                int affected = baseMapper.update(null, new LambdaUpdateWrapper<PayRecord>()
                        .eq(PayRecord::getId, record.getId())
                        .eq(PayRecord::getPayState, PayState.PENDING.getCode())
                        .set(PayRecord::getPayState, PayState.CLOSED.getCode())
                        .set(PayRecord::getUpdateTime, LocalDateTime.now()));
                if (affected == 0) {
                    log.info("超时关单CAS未命中(并发回调已处理): orderNum={}", record.getOrderNum());
                    continue;
                }
                closed++;
                releaseReservationForClosedPayment(record);
            } catch (Exception e) {
                log.error("超时关单单笔失败: orderNum={}, err={}", record.getOrderNum(), e.getMessage(), e);
            }
        }
        if (closed > 0) {
            log.info("支付单超时关单完成: 本轮关单 {} 笔", closed);
        }
        return closed;
    }

    /**
     * D3-08修复(a): 提现 REFUNDING 超时对账 — 扫描提现操作超 {@link #WITHDRAW_STUCK_THRESHOLD_MINUTES}
     * 分钟仍停留 REFUNDING(3) 的提现单（orderType=WITHDRAW，即 WalletServiceImpl.withdraw 两阶段提现
     * 建立的转账单），逐条 log.error 告警需人工核对。
     * <p>
     * 正常路径: 提现受理后保持 REFUNDING，终态由微信商家转账回调分钟级驱动（成功→TRANSFERRED(5)，
     * 失败→REFUNDED(4) 并回补冻结余额）。停留超阈值 = 终态回调丢失 / afterCommit 崩溃 /
     * 转账受理请求未发出，骑手余额将永久冻结，需人工介入。
     * <p>
     * <b>保守设计（D3-08 约束）: 仅告警，不自动操作资金</b> — 不回补余额、不改 payState、
     * 不落补偿表（status=0 补偿记录会被 {@link #retryCompensations()} 自动重放，等于自动操作资金）。
     * 人工核对路径: KNOWN-ISSUES-AND-OPS.md 第 2.3 节 TRANSFER_RECONCILE。
     * <p>
     * 有界扫描: 复用 V38 idx_pay_state_type_time(payState, orderType, createTime) 索引前缀，
     * 单轮上限 {@link #RECONCILE_ALERT_BATCH_LIMIT} 条（id 升序最旧优先），超出部分下一轮继续。
     *
     * @return 本轮告警的提现单数量
     */
    @Override
    public int reconcileStuckRefundingWithdrawals() {
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(WITHDRAW_STUCK_THRESHOLD_MINUTES);
        List<PayRecord> stuck = page(new Page<>(1, RECONCILE_ALERT_BATCH_LIMIT, false),
                buildStuckWithdrawalWrapper(threshold)).getRecords();
        if (stuck.isEmpty()) {
            return 0;
        }
        for (PayRecord record : stuck) {
            try {
                log.error("[D3-08对账][需人工核对] 提现单停留 REFUNDING 超 {} 分钟 — 微信商家转账终态回调疑似丢失"
                                + "(afterCommit 崩溃或回调未达)，骑手余额仍处冻结；不自动操作资金，"
                                + "请按 KNOWN-ISSUES 第 2.3 节 TRANSFER_RECONCILE 流程人工核对微信侧转账真实状态后闭环:"
                                + " id={}, orderNum(outDetailNo)={}, userId={}, amount={}, transferBatchNum={}, createTime={}",
                        WITHDRAW_STUCK_THRESHOLD_MINUTES, record.getId(), record.getOrderNum(), record.getUserId(),
                        record.getAmount(), record.getTransferBatchNum(), record.getCreateTime());
            } catch (Exception e) {
                log.error("提现 REFUNDING 超时对账单笔告警失败(不中断本轮): id={}", record.getId(), e);
            }
        }
        log.warn("提现 REFUNDING 超时对账完成: 本轮告警 {} 笔(单轮上限 {}，超出部分下一轮继续告警)",
                stuck.size(), RECONCILE_ALERT_BATCH_LIMIT);
        return stuck.size();
    }

    /**
     * 构建提现 REFUNDING 超时对账查询（包私有便于单测校验语义）:
     * <pre>
     * SELECT ... FROM bbs_pay_record
     * WHERE payState = 3(REFUNDING)
     *   AND orderType = 'WITHDRAW'
     *   AND createTime &lt; :threshold      -- V38 idx_pay_state_type_time 覆盖
     * ORDER BY id ASC                     -- 最旧优先
     * </pre>
     */
    LambdaQueryWrapper<PayRecord> buildStuckWithdrawalWrapper(LocalDateTime threshold) {
        return new LambdaQueryWrapper<PayRecord>()
                .select(PayRecord::getId, PayRecord::getOrderNum, PayRecord::getUserId, PayRecord::getAmount,
                        PayRecord::getTransferBatchNum, PayRecord::getCreateTime, PayRecord::getUpdateTime)
                .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
                .eq(PayRecord::getOrderType, "WITHDRAW")
                .lt(PayRecord::getCreateTime, threshold)
                .orderByAsc(PayRecord::getId);
    }

    /**
     * D3-08修复(b): 二手担保未入账对账 — 扫描 orderState=2(已成交) 且 escrowState=0(托管中)
     * 超过 {@link #ESCROW_UNSETTLED_THRESHOLD_DAYS} 天的订单，逐条 log.error 告警需人工介入。
     * <p>
     * 正常管线: autoConfirmEscrow（SecondhandServiceImpl，每 30 分钟）在成交满 7 天时 CAS 推进
     * escrowState 0→1 并打款卖家，打款失败另落 ESCROW_RELEASE 补偿（retryCompensations 重放）。
     * 因此 escrow=0 停留超 7 天意味着<b>自动确认管线本身未推进该订单</b>（任务失效/CAS 持续失败/
     * 数据异常），属需人工介入的异常信号。时间基准与 autoConfirmEscrow 对齐:
     * finish_time 优先，NULL 回退 update_time。
     * <p>
     * <b>保守设计（D3-08 约束）: 仅告警，不自动操作资金</b> — 不自动确认收货、不自动打款、
     * 不改订单状态。有界扫描: 单轮上限 {@link #RECONCILE_ALERT_BATCH_LIMIT} 条（id 升序最旧优先）。
     *
     * @return 本轮告警的订单数量
     */
    @Override
    public int reconcileEscrowUnsettledOrders() {
        LocalDateTime threshold = LocalDateTime.now().minusDays(ESCROW_UNSETTLED_THRESHOLD_DAYS);
        List<com.feige.service.domain.trade.entity.Secondhand> stuck = secondhandService.page(
                new Page<>(1, RECONCILE_ALERT_BATCH_LIMIT, false),
                buildEscrowUnsettledWrapper(threshold)).getRecords();
        if (stuck.isEmpty()) {
            return 0;
        }
        for (com.feige.service.domain.trade.entity.Secondhand order : stuck) {
            try {
                log.error("[D3-08对账][需人工介入] 二手订单已成交但担保托管中超 {} 天未被推进 — "
                                + "autoConfirmEscrow 自动确认管线疑似失效(任务异常/CAS 持续失败)，"
                                + "卖家货款仍在托管未入账；不自动操作资金，请人工核对订单后按第 2 节资金 SOP 处理:"
                                + " id={}, publisherId(卖家)={}, applicantId(买家)={}, orderTitle={}, orderCost={}, finishTime={}",
                        ESCROW_UNSETTLED_THRESHOLD_DAYS, order.getId(), order.getPublisherId(),
                        order.getApplicantId(), order.getOrderTitle(), order.getOrderCost(), order.getFinishTime());
            } catch (Exception e) {
                log.error("二手担保未入账对账单笔告警失败(不中断本轮): id={}", order.getId(), e);
            }
        }
        log.warn("二手担保未入账对账完成: 本轮告警 {} 笔(单轮上限 {}，超出部分下一轮继续告警)",
                stuck.size(), RECONCILE_ALERT_BATCH_LIMIT);
        return stuck.size();
    }

    /**
     * 构建二手担保未入账对账查询（包私有便于单测校验语义）:
     * <pre>
     * SELECT ... FROM bbs_second_hand_order
     * WHERE order_state = 2(已成交) AND escrow_state = 0(托管中) AND deleted = 0
     *   AND (finish_time &lt; :threshold OR (finish_time IS NULL AND update_time &lt; :threshold))
     * ORDER BY id ASC
     * </pre>
     */
    LambdaQueryWrapper<com.feige.service.domain.trade.entity.Secondhand> buildEscrowUnsettledWrapper(LocalDateTime threshold) {
        return new LambdaQueryWrapper<com.feige.service.domain.trade.entity.Secondhand>()
                .select(com.feige.service.domain.trade.entity.Secondhand::getId,
                        com.feige.service.domain.trade.entity.Secondhand::getPublisherId,
                        com.feige.service.domain.trade.entity.Secondhand::getApplicantId,
                        com.feige.service.domain.trade.entity.Secondhand::getOrderTitle,
                        com.feige.service.domain.trade.entity.Secondhand::getOrderCost,
                        com.feige.service.domain.trade.entity.Secondhand::getFinishTime,
                        com.feige.service.domain.trade.entity.Secondhand::getUpdateTime)
                .eq(com.feige.service.domain.trade.entity.Secondhand::getOrderState, 2)
                .eq(com.feige.service.domain.trade.entity.Secondhand::getEscrowState, 0)
                .and(w -> w.lt(com.feige.service.domain.trade.entity.Secondhand::getFinishTime, threshold)
                        .or().isNull(com.feige.service.domain.trade.entity.Secondhand::getFinishTime)
                        .lt(com.feige.service.domain.trade.entity.Secondhand::getUpdateTime, threshold))
                .orderByAsc(com.feige.service.domain.trade.entity.Secondhand::getId);
    }

    /**
     * 调微信关单接口。返回 true=已关单可安全释放; false=渠道侧已支付/关单失败（不释放）。
     */
    private boolean closeWeChatOrderQuietly(String orderNum) {
        try {
            JsapiService service = weChatPayConfig.getJsapiService();
            if (service == null) {
                log.warn("微信支付未配置，跳过渠道关单(保守起见不释放): orderNum={}", orderNum);
                return false;
            }
            CloseOrderRequest request = new CloseOrderRequest();
            request.setMchid(weChatPayConfig.getMerchantId());
            request.setOutTradeNo(orderNum);
            service.closeOrder(request);
            return true;
        } catch (com.wechat.pay.java.core.exception.ServiceException e) {
            // ORDERPAID/ORDER_CLOSED 等业务码: 已支付则保留给回调履约；其余关单失败保守跳过
            if ("ORDERPAID".equals(e.getErrorCode())) {
                log.info("超时关单发现订单在渠道侧已支付，等待回调履约: orderNum={}", orderNum);
            } else {
                log.warn("微信关单返回业务异常，保守跳过: orderNum={}, code={}", orderNum, e.getErrorCode());
            }
            return false;
        } catch (Exception e) {
            log.warn("微信关单调用失败，保守跳过: orderNum={}, err={}", orderNum, e.getMessage());
            return false;
        }
    }

    /**
     * 释放已关单支付单持有的业务预订/认领（CAS 带支付单号快照比对，与重新认领互斥）
     */
    private void releaseReservationForClosedPayment(PayRecord record) {
        String orderType = StringUtils.hasText(record.getOrderType())
                ? record.getOrderType() : inferOrderType(record.getOrderNum());
        if ("SECONDHAND".equals(orderType)) {
            boolean released = secondhandService.update(new LambdaUpdateWrapper<com.feige.service.domain.trade.entity.Secondhand>()
                    .eq(com.feige.service.domain.trade.entity.Secondhand::getOrderPayNumber, record.getOrderNum())
                    .eq(com.feige.service.domain.trade.entity.Secondhand::getOrderState, 1)
                    .isNull(com.feige.service.domain.trade.entity.Secondhand::getEscrowState)
                    .set(com.feige.service.domain.trade.entity.Secondhand::getOrderState, 0)
                    .set(com.feige.service.domain.trade.entity.Secondhand::getApplicantId, null)
                    .set(com.feige.service.domain.trade.entity.Secondhand::getStartTime, null)
                    .set(com.feige.service.domain.trade.entity.Secondhand::getOrderPayNumber, null)
                    .set(com.feige.service.domain.trade.entity.Secondhand::getUpdateTime, LocalDateTime.now()));
            log.info("超时关单释放二手预订: orderNum={}, released={}", record.getOrderNum(), released);
        } else {
            // ERRAND/ORDER: 清空跑腿认领的支付单号，保持 PENDING 允许重新发起支付
            boolean released = errandOrderService.update(new LambdaUpdateWrapper<ErrandOrder>()
                    .eq(ErrandOrder::getOrderPayNumber, record.getOrderNum())
                    .eq(ErrandOrder::getOrderState, ErrandOrderState.PENDING.getCode())
                    .set(ErrandOrder::getOrderPayNumber, null)
                    .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
            log.info("超时关单释放跑腿认领: orderNum={}, released={}", record.getOrderNum(), released);
        }
    }

    // ==================== 退款/提现回调 ====================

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
        handleRefundSuccess(refundNum, success, null, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handleRefundSuccess(String refundNum, boolean success,
                                    BigDecimal notifiedAmount, String originalTradeNo) {
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getRefundNum, refundNum), false);
        if (record == null) {
            record = getOne(new LambdaQueryWrapper<PayRecord>()
                    .like(PayRecord::getRefundNum, "\"" + refundNum + "\""), false);
        }
        if (record == null) {
            log.warn("退款回调: 未找到退款单号 refundNum={}", refundNum);
            return;
        }

        BigDecimal refundAmount = extractRefundAmount(record.getRefundNum(), refundNum);
        if (StringUtils.hasText(originalTradeNo)
                && !originalTradeNo.trim().equals(record.getOrderNum())) {
            log.error("退款回调原支付单号不匹配，拒绝处理: refundNum={}, localOrder={}, notifiedOrder={}",
                    refundNum, record.getOrderNum(), originalTradeNo);
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "退款原支付订单校验失败");
        }
        if (notifiedAmount != null && refundAmount != null
                && refundAmount.compareTo(notifiedAmount) != 0) {
            log.error("退款回调金额不匹配，拒绝处理: refundNum={}, localAmount={}, notifiedAmount={}",
                    refundNum, refundAmount, notifiedAmount);
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "退款金额校验失败");
        }

        if (success) {
            int affected = baseMapper.update(null,
                    new LambdaUpdateWrapper<PayRecord>()
                            .eq(PayRecord::getId, record.getId())
                            .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
                            .set(PayRecord::getPayState, PayState.REFUNDED.getCode())
                            .set(PayRecord::getUpdateTime, LocalDateTime.now()));
            if (affected == 0) {
                log.info("退款回调CAS失败(已被处理): refundNum={}", refundNum);
            } else {
                log.info("退款回调处理完成(退款成功): refundNum={}", refundNum);
            }
            // V8-R1修复(dim-offensive A-3, P1): 支付返积分退款冲销 — 不依赖上方状态 CAS 是否命中:
            // 同订单多笔在途部分退款时，后到账的成功回调会因订单已置 REFUNDED 而 CAS 未命中，
            // 但渠道侧该笔退款真实成功，积分仍须按该笔退款流水冲销。
            // 冲销失败(余额不足)不清零积分、不阻断回调，落 REFUND_SCORE_CLAWBACK 人工补偿；
            // 流水粒度幂等由 clawbackScore 的 actionType=10 + relatedId=退款流水号 保证。
            clawbackScoreForRefundSuccess(record, refundNum,
                    refundAmount != null ? refundAmount : notifiedAmount);
        } else {
            // BUG-15修复: 本地 refundNum JSON 缺失/为历史纯单号(降级存储)时 extractRefundAmount 返回 null，
            // 改用微信回调携带的退款金额兜底回退可退额度，避免额度被永久虚占导致后续退款被阻断。
            BigDecimal rollbackAmount = refundAmount != null ? refundAmount : notifiedAmount;
            if (rollbackAmount == null) {
                log.error("退款失败回调无法确定回退金额(本地JSON缺失且回调未携带金额，需人工核对额度): refundNum={}, orderNum={}",
                        refundNum, record.getOrderNum());
            }
            LambdaUpdateWrapper<PayRecord> updateWrapper = new LambdaUpdateWrapper<PayRecord>()
                    .eq(PayRecord::getId, record.getId())
                    .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
                    .set(PayRecord::getPayState, PayState.PAID.getCode())
                    .set(PayRecord::getUpdateTime, LocalDateTime.now());
            if (rollbackAmount != null && rollbackAmount.compareTo(BigDecimal.ZERO) > 0) {
                updateWrapper.setSql("refundAmount = refundAmount - {0}", rollbackAmount);
            }
            int affected = baseMapper.update(null, updateWrapper);
            if (affected == 0) {
                // D3-02修复: 状态 CAS 未命中只说明"订单状态已被其他退款流水处理"，
                // 本笔退款流水的钱包回补仍须按流水粒度执行（幂等键 refund:fail:restore:{outRefundNo}），
                // 不再像原实现那样直接放弃 → 第二笔在途退款失败时钱包扣减永久丢失
                log.info("退款回调状态CAS未命中(订单级状态已被其他退款流水处理), 继续按流水粒度回补: refundNum={}", refundNum);
            } else {
                log.warn("退款回调处理完成(退款失败,已恢复): refundNum={}", refundNum);
            }
            // BUG-1配套 + D3-02: 退款失败时按退款流水粒度回补发起退款前已从钱包/资源点扣回的入账资金
            restoreWalletForFailedRefund(record, rollbackAmount, refundNum);
        }
    }

    /**
     * V8-R1修复(dim-offensive A-3, P1): 退款成功流水的支付返积分冲销。
     * <p>
     * 发放侧（PaymentCallbackConsumer.handlePaySuccess）对 RECHARGE/VIP 按「订单金额×10」发放
     * actionType=8 积分（relatedId=订单号）；本侧对每笔<b>退款成功流水</b>按「退款金额×10」
     * 原子冲回（relatedId=退款流水号）——各流水冲销之和恰为整单发放额，避免
     * "多笔在途部分退款按整单判断"导致的重复/遗漏冲销。换算与发放侧同源（1元=10积分，DOWN 取整）。
     * <p>
     * 防御特性:
     * <ul>
     *   <li>幂等: clawbackScore 以 (userId, actionType=10, relatedId=退款流水号) 流水去重，回调重投/并发重放安全；</li>
     *   <li>余额不足: 积分不清零、不记负账，落 REFUND_SCORE_CLAWBACK（仅人工类型，不参与自动重放）供人工扣回；</li>
     *   <li>不向回调主流程抛异常: 渠道退款已受理，若因冲销失败令回调 5xx，微信重投时状态 CAS 不再命中，
     *       冲销将永久丢失 — 故任何异常只落补偿/日志。</li>
     * </ul>
     */
    private void clawbackScoreForRefundSuccess(PayRecord record, String refundFlowNo, BigDecimal refundedAmount) {
        String flowKey = StringUtils.hasText(refundFlowNo) ? refundFlowNo : record.getOrderNum();
        try {
            String orderType = StringUtils.hasText(record.getOrderType())
                    ? record.getOrderType() : inferOrderType(record.getOrderNum());
            // 仅 RECHARGE/VIP 两类曾按 actionType=8 发放过支付返积分（与发放侧条件严格对齐）
            if (!"RECHARGE".equals(orderType) && !"VIP".equals(orderType)) {
                return;
            }
            if (refundedAmount == null || refundedAmount.compareTo(BigDecimal.ZERO) <= 0) {
                // 本地 refundNum JSON 缺失且回调未携带金额（历史降级存储）— 冲销金额不可定，
                // 落人工补偿按订单总额人工核对，不静默放行积分
                log.error("退款积分冲销跳过(无法确定退款金额)，落人工补偿: refundNum={}, orderNum={}",
                        refundFlowNo, record.getOrderNum());
                paymentCompensationService.recordCompensation(
                        flowKey, record.getUserId(),
                        record.getAmount() != null ? record.getAmount() : BigDecimal.ONE,
                        "REFUND_SCORE_CLAWBACK", null,
                        "退款积分冲销失败(本地与回调均无法确定退款金额, 按订单总额人工核对)");
                return;
            }
            if (scoreRecordService == null) {
                log.error("积分服务不可用，退款积分冲销跳过(需人工补偿): refundNum={}, orderNum={}",
                        refundFlowNo, record.getOrderNum());
                return;
            }
            // 与发放侧同款换算: 积分 = 金额×10，DOWN 取整防精度虚增
            int points = refundedAmount.multiply(BigDecimal.TEN)
                    .setScale(0, RoundingMode.DOWN).intValueExact();
            boolean deducted = scoreRecordService.clawbackScore(record.getUserId(), points, flowKey);
            if (!deducted) {
                log.error("退款积分冲销未完成(积分余额不足, 积分保留)，落人工补偿: userId={}, points={}, refundNum={}, orderNum={}",
                        record.getUserId(), points, refundFlowNo, record.getOrderNum());
                paymentCompensationService.recordCompensation(
                        flowKey, record.getUserId(), refundedAmount, "REFUND_SCORE_CLAWBACK",
                        String.valueOf(points),
                        "退款积分冲销失败(积分余额不足, 积分未清零): 需人工扣回 " + points + " 积分");
            }
        } catch (Exception e) {
            log.error("退款积分冲销异常，落人工补偿: refundNum={}, orderNum={}, err={}",
                    refundFlowNo, record.getOrderNum(), e.getMessage(), e);
            try {
                paymentCompensationService.recordCompensation(
                        flowKey, record.getUserId(),
                        refundedAmount != null ? refundedAmount : BigDecimal.ONE,
                        "REFUND_SCORE_CLAWBACK", null,
                        "退款积分冲销异常: " + e.getMessage());
            } catch (Exception compEx) {
                log.error("退款积分冲销补偿记录也失败(需人工介入): refundNum={}, err={}",
                        refundFlowNo, compEx.getMessage(), compEx);
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handleTransferSuccess(String outBatchNo, String outDetailNo, boolean success) {
        if (!StringUtils.hasText(outBatchNo) || !StringUtils.hasText(outDetailNo)) {
            log.warn("提现回调缺少批次号或明细号: outBatchNo={}, outDetailNo={}", outBatchNo, outDetailNo);
            return;
        }
        PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getRefundNum, outDetailNo)
                .eq(PayRecord::getTransferBatchNum, outBatchNo), false);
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
                log.info("提现回调CAS失败(已被处理): outDetailNo={}, currentState={}", outDetailNo, record.getPayState());
                // BUG-3配套对账: 提现受理后同步异常回补(记录被置回 PAID、余额已退回)之后，
                // 微信侧迟到的成功回调命中 CAS 失败 → 用户既收到转账又拿回余额，疑似重复支出
                if (record.getPayState() != null && record.getPayState() == PayState.PAID.getCode()) {
                    log.error("提现成功回调命中已回补记录(疑似重复支出，需人工对账): outDetailNo={}, userId={}, amount={}",
                            outDetailNo, record.getUserId(), record.getAmount());
                    // P2-09修复: 真实双倍支出是全链路最需人工介入的资金事件，仅打日志会随滚动丢失 —
                    // 落 PAYMENT_DLX 同款"仅人工"补偿记录(compType=TRANSFER_RECONCILE)供管理端/运维可见，
                    // 该类型不参与自动补偿重放(findPending 已排除)，由 retryCompensations 限量老化封存
                    try {
                        paymentCompensationService.recordCompensation(outDetailNo, record.getUserId(),
                                record.getAmount(), "TRANSFER_RECONCILE", null,
                                "提现疑似重复支出(同步回补与迟到成功回调并存，需人工对账): batchNo=" + outBatchNo);
                    } catch (Exception compEx) {
                        log.error("提现重复支出对账补偿记录失败(需人工介入): outDetailNo={}, err={}",
                                outDetailNo, compEx.getMessage(), compEx);
                    }
                }
            } else {
                log.info("提现回调处理完成(提现成功): outDetailNo={}", outDetailNo);
            }
        } else {
            int affected = baseMapper.update(null,
                    new LambdaUpdateWrapper<PayRecord>()
                            .eq(PayRecord::getId, record.getId())
                            .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
                            .set(PayRecord::getPayState, PayState.PAID.getCode())
                            .set(PayRecord::getUpdateTime, LocalDateTime.now()));
            if (affected == 0) {
                log.info("提现回调CAS失败(已被处理): outDetailNo={}", outDetailNo);
            } else {
                log.warn("提现回调处理完成(提现失败): outDetailNo={}", outDetailNo);
                // P1-T1.4: 提现失败退回骑手余额（写入骑手表，非用户钱包）
                try {
                    walletService.restoreRiderBalance(record.getUserId(), record.getAmount(),
                            "提现失败退回余额(明细单号: " + outDetailNo + ")");
                    log.info("提现失败余额退回成功: userId={}, amount={}", record.getUserId(), record.getAmount());
                } catch (Exception e) {
                    log.error("提现失败余额退回失败，已落补偿表: userId={}, amount={}, err={}",
                            record.getUserId(), record.getAmount(), e.getMessage(), e);
                    paymentCompensationService.recordCompensation(
                            outDetailNo, record.getUserId(), record.getAmount(),
                            "TRANSFER_REFUND", null, "提现失败退回余额失败: " + e.getMessage());
                }
            }
        }
    }

    // ==================== 工具方法 ====================

    /**
     * 未成年人支付限制（r04-BUG-5 接线，委托 domain/user 的 MinorProtectionService）:
     * ① validateTimeRestriction — 青少年模式禁用时段(默认22:00-06:00)拦截;
     * ② validatePayment — 青少年模式单笔/单日累计支付限额(单位: 分)。
     * 仅当用户被标记为未成年且青少年模式开启时生效，成年人/未开启时零开销直接返回。
     * 业务异常(限额/时段)必须向上抛出；基础设施异常(Redis/DB)降级放行并告警，避免影响正常支付。
     */
    private void validateMinorPayment(String userId, BigDecimal amountYuan) {
        try {
            minorProtectionService.validateTimeRestriction(userId);
            if (amountYuan != null && amountYuan.compareTo(BigDecimal.ZERO) > 0) {
                long amountCent = yuanToFen(amountYuan);
                minorProtectionService.validatePayment(userId,
                        amountCent > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) amountCent);
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("未成年人支付校验基础设施异常，降级放行: userId={}, err={}", userId, e.getMessage());
        }
    }

    private long yuanToFen(BigDecimal yuan) {
        if (yuan == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "金额不能为空");
        }
        if (yuan.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "金额必须大于0");
        }
        return yuan.multiply(new BigDecimal("100")).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /**
     * AI积分(资源点)换算: 1元 = 100资源点。
     * 依据: 小程序充值页 rechargeList 基准档 100点=1元 / 500点=5元（10元/25元档的
     * 额外赠送为前端展示层营销让利，服务端按基准价入账，避免超发）。
     */
    private int yuanToTokens(BigDecimal yuan) {
        if (yuan == null || yuan.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "充值金额异常");
        }
        return yuan.multiply(new BigDecimal("100")).setScale(0, RoundingMode.HALF_UP).intValueExact();
    }

    private int extractMaxRefundSeq(String refundNumField) {
        try {
            if (refundNumField.trim().startsWith("[")) {
                ArrayNode array = (ArrayNode) objectMapper.readTree(refundNumField);
                int maxSeq = 0;
                for (JsonNode node : array) {
                    String no = node.path("no").asText("");
                    int seq = extractSeqFromRefundNo(no);
                    if (seq > maxSeq) maxSeq = seq;
                }
                return maxSeq;
            }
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
            } catch (NumberFormatException e) {
                log.warn("解析退款序号失败, refundNo={}", refundNo, e);
            }
        }
        return 0;
    }

    private String appendRefundEntry(String existing, String outRefundNo, BigDecimal amount) {
        try {
            ArrayNode array;
            if (StringUtils.hasText(existing) && existing.trim().startsWith("[")) {
                array = (ArrayNode) objectMapper.readTree(existing);
            } else if (StringUtils.hasText(existing)) {
                array = objectMapper.createArrayNode();
                array.add(objectMapper.createObjectNode()
                        .put("no", existing)
                        .put("amount", "0"));
            } else {
                array = objectMapper.createArrayNode();
            }
            array.add(objectMapper.createObjectNode()
                    .put("no", outRefundNo)
                    .put("amount", amount.toPlainString()));
            return objectMapper.writeValueAsString(array);
        } catch (Exception e) {
            log.warn("追加退款条目失败: outRefundNo={}, err={}", outRefundNo, e.getMessage());
            return outRefundNo;
        }
    }

    private BigDecimal extractRefundAmount(String refundNumField, String targetRefundNo) {
        if (!StringUtils.hasText(refundNumField)) return null;
        try {
            if (refundNumField.trim().startsWith("[")) {
                ArrayNode array = (ArrayNode) objectMapper.readTree(refundNumField);
                for (JsonNode node : array) {
                    String no = node.path("no").asText("");
                    if (targetRefundNo.equals(no)) {
                        return new BigDecimal(node.path("amount").asText("0"));
                    }
                }
            }
        } catch (Exception e) {
            log.warn("解析refundNum提取金额失败: {}", e.getMessage());
        }
        return null;
    }

    // ==================== Admin 统计 ====================

    @Override
    public java.util.Map<String, Object> getPaymentStats() {
        java.util.Map<String, Object> stats = new java.util.HashMap<>();
        java.time.LocalDate today = java.time.LocalDate.now();
        java.time.LocalDateTime todayStart = today.atStartOfDay();
        java.time.LocalDateTime todayEnd = todayStart.plusDays(1);
        java.time.LocalDateTime monthStart = today.withDayOfMonth(1).atStartOfDay();

        // P1修复: 统计金额用 BigDecimal 替代 double，防止浮点精度丢失
        // BUG-6修复: bbs_pay_record 物理列为 camelCase(payState/createTime/refundAmount/updateTime)，
        // 原 snake_case 列名不存在，任何统计请求都会抛 Unknown column
        // 今日收入 — SUM聚合
        com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PayRecord> incomeWrapper =
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PayRecord>()
                        .select("COALESCE(SUM(amount), 0) as total")
                        .eq("payState", PayState.PAID.getCode())
                        .ge("createTime", todayStart)
                        .lt("createTime", todayEnd);
        java.util.List<java.util.Map<String, Object>> todayIncomeRows = getBaseMapper().selectMaps(incomeWrapper);
        BigDecimal todayIncome = todayIncomeRows.isEmpty() || todayIncomeRows.get(0).get("total") == null
                ? BigDecimal.ZERO : new BigDecimal(todayIncomeRows.get(0).get("total").toString());
        stats.put("todayIncome", todayIncome.setScale(2, RoundingMode.HALF_UP).toPlainString());

        // P1修复: 统计金额用 BigDecimal 替代 double
        // 今日退款 — SUM聚合
        com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PayRecord> refundWrapper =
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PayRecord>()
                        .select("COALESCE(SUM(refundAmount), 0) as total")
                        .isNotNull("refundAmount")
                        .gt("refundAmount", 0)
                        .ge("updateTime", todayStart)
                        .lt("updateTime", todayEnd);
        java.util.List<java.util.Map<String, Object>> todayRefundRows = getBaseMapper().selectMaps(refundWrapper);
        BigDecimal todayExpense = todayRefundRows.isEmpty() || todayRefundRows.get(0).get("total") == null
                ? BigDecimal.ZERO : new BigDecimal(todayRefundRows.get(0).get("total").toString());
        stats.put("todayExpense", todayExpense.setScale(2, RoundingMode.HALF_UP).toPlainString());

        // 待处理退款数 — COUNT
        long pendingRefunds = count(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getPayState, PayState.REFUNDING.getCode()));
        stats.put("pendingRefunds", pendingRefunds);

        // P1修复: 统计金额用 BigDecimal 替代 double
        // 本月总收入 — SUM聚合
        com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PayRecord> monthWrapper =
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PayRecord>()
                        .select("COALESCE(SUM(amount), 0) as total")
                        .eq("payState", PayState.PAID.getCode())
                        .ge("createTime", monthStart);
        java.util.List<java.util.Map<String, Object>> monthRows = getBaseMapper().selectMaps(monthWrapper);
        BigDecimal monthTotal = monthRows.isEmpty() || monthRows.get(0).get("total") == null
                ? BigDecimal.ZERO : new BigDecimal(monthRows.get(0).get("total").toString());
        stats.put("monthTotal", monthTotal.setScale(2, RoundingMode.HALF_UP).toPlainString());

        return stats;
    }
}
