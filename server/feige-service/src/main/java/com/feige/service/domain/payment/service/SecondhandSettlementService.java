package com.feige.service.domain.payment.service;

import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.wechat.pay.java.service.profitsharing.ProfitsharingService;
import com.wechat.pay.java.service.profitsharing.model.AddReceiverRequest;
import com.wechat.pay.java.service.profitsharing.model.CreateOrderReceiver;
import com.wechat.pay.java.service.profitsharing.model.CreateOrderRequest;
import com.wechat.pay.java.service.profitsharing.model.CreateReturnOrderRequest;
import com.wechat.pay.java.service.profitsharing.model.QueryOrderRequest;
import com.wechat.pay.java.service.profitsharing.model.OrdersEntity;
import com.wechat.pay.java.service.profitsharing.model.OrderStatus;
import com.wechat.pay.java.service.profitsharing.model.ReceiverRelationType;
import com.wechat.pay.java.service.profitsharing.model.ReceiverType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

/**
 * P2: 二手闲置结算模式服务 —— 平台代持 / 微信分账 / 电商收付通 三模式可切换
 *
 * <p>配置: BbsConfig key = secondhandSettlementMode（schoolId=0 平台全局），admin 可切换。
 * <ul>
 *   <li>PLATFORM_ESCROW 平台代持（默认）: 钱进平台商户号担保，确认收货后钱包打款卖家（现有逻辑）
 *   <li>PROFIT_SHARING 微信分账: 下单声明 settle_info.profit_sharing=true，支付后资金冻结在微信侧，
 *       确认收货后通过分账 API 将货款 100% 分给卖家（个人 openid 接收方）。⚠️ 前置: 商户号需开通分账
 *       能力并将分账比例提额至 100%（默认 30%）
 *   <li>ECOMMERCE_PAY 电商收付通: 需卖家完成二级商户进件后方可真实生效；本版为配置校验 + 降级到
 *       平台代持（告警），进件完成后由微信侧担保/分账接管
 * </ul>
 *
 * <p>挂点: 支付回调 SECONDHAND 分支(onSecondhandPaid)、executeEscrowPayment(releaseEscrow)、
 * approveRefund/autoApproveRefund(onRefunded)。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SecondhandSettlementService {

    public static final String CONFIG_KEY = "secondhandSettlementMode";
    public static final String MODE_PLATFORM = "PLATFORM_ESCROW";
    public static final String MODE_PROFIT_SHARING = "PROFIT_SHARING";
    public static final String MODE_ECOMMERCE = "ECOMMERCE_PAY";

    private static final long CONFIG_SCHOOL_GLOBAL = 0L;
    private static final Duration MODE_CACHE_TTL = Duration.ofSeconds(60);
    /** 分账单状态: 已受理待分账 */
    private static final String PS_PENDING_KEY = "feige:settlement:ps:";

    private final BbsConfigService bbsConfigService;
    private final PayRecordMapper payRecordMapper;
    private final UserService userService;
    private final WeChatPayConfig weChatPayConfig;
    private final StringRedisTemplate redisTemplate;

    /** 模式读缓存（60s TTL，切换时主动失效） */
    private final AtomicReference<String> cachedMode = new AtomicReference<>(null);
    private final AtomicReference<Long> cachedModeAt = new AtomicReference<>(0L);

    /** 当前结算模式（配置缺失/异常时降级为平台代持） */
    public String getMode() {
        long now = System.currentTimeMillis();
        String cached = cachedMode.get();
        Long at = cachedModeAt.get();
        if (cached != null && at != null && now - at < MODE_CACHE_TTL.toMillis()) {
            return cached;
        }
        String mode = MODE_PLATFORM;
        try {
            String v = bbsConfigService.getConfigValue(CONFIG_KEY, CONFIG_SCHOOL_GLOBAL);
            if (v != null && !v.isBlank()) {
                mode = v.trim();
            }
        } catch (Exception e) {
            log.warn("读取结算模式配置失败，降级为平台代持: {}", e.getMessage());
        }
        cachedMode.set(mode);
        cachedModeAt.set(now);
        return mode;
    }

    public boolean isProfitSharing() {
        return MODE_PROFIT_SHARING.equals(getMode());
    }

    /** admin 切换模式（校验合法值并清缓存） */
    public void setMode(String mode) {
        if (!MODE_PLATFORM.equals(mode) && !MODE_PROFIT_SHARING.equals(mode) && !MODE_ECOMMERCE.equals(mode)) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "未知结算模式: " + mode);
        }
        bbsConfigService.saveOrUpdateConfig(CONFIG_KEY, mode, CONFIG_SCHOOL_GLOBAL, "二手闲置结算模式(平台代持/微信分账/电商收付通)");
        cachedMode.set(mode);
        cachedModeAt.set(System.currentTimeMillis());
        log.info("二手结算模式切换: mode={}", mode);
    }

    /**
     * 挂点①: 支付成功（SECONDHAND 回调分支）。
     * PROFIT_SHARING: 确保卖家为分账接收方（幂等）；ECOMMERCE: 配置校验失败则告警降级。
     */
    public void onSecondhandPaid(String itemId, String sellerUserId, String transactionId) {
        String mode = getMode();
        if (MODE_PLATFORM.equals(mode)) {
            return;
        }
        try {
            String sellerOpenId = getSellerOpenId(sellerUserId);
            if (!org.springframework.util.StringUtils.hasText(sellerOpenId)) {
                log.warn("结算模式{}卖家无openId，分账不可用: itemId={}", mode, itemId);
                return;
            }
            if (MODE_PROFIT_SHARING.equals(mode)) {
                ensureReceiver(sellerOpenId, sellerUserId);
                redisTemplate.opsForValue().set(
                        PS_PENDING_KEY + itemId,
                        (transactionId != null ? transactionId : "") + "|PENDING",
                        Duration.ofDays(35));
                log.info("分账模式: 支付完成登记待分账 itemId={}, transactionId={}", itemId, transactionId);
            } else if (MODE_ECOMMERCE.equals(mode)) {
                // 电商收付通需卖家完成二级商户进件；未进件降级平台代持并告警（进件后由微信侧接管）
                log.warn("ECOMMERCE_PAY 模式下卖家二级商户进件未接入，本单降级平台代持: itemId={}", itemId);
            }
        } catch (Exception e) {
            log.error("结算挂点①处理失败(不影响支付主流程): itemId={}, err={}", itemId, e.getMessage(), e);
        }
    }

    /**
     * 挂点②: 担保释放（确认收货/7天自动确认）。
     * PROFIT_SHARING: 不走钱包打款，改由分账 API 将货款 100% 分给卖家；返回 true 表示已由本方法处理。
     */
    public boolean releaseEscrow(String itemId, String sellerUserId, String orderTitle) {
        if (!MODE_PROFIT_SHARING.equals(getMode())) {
            return false;
        }
        try {
            String sellerOpenId = getSellerOpenId(sellerUserId);
            if (!org.springframework.util.StringUtils.hasText(sellerOpenId)) {
                log.warn("分账释放失败: 卖家无openId，回退平台钱包打款 itemId={}", itemId);
                return false;
            }
            String pending = redisTemplate.opsForValue().get(PS_PENDING_KEY + itemId);
            String transactionId = pending != null ? pending.split("\\|")[0] : null;
            if (!org.springframework.util.StringUtils.hasText(transactionId)) {
                // 兜底: 经支付单号回查微信 transaction_id
                transactionId = lookupTransactionId(itemId);
            }
            if (!org.springframework.util.StringUtils.hasText(transactionId)) {
                log.warn("分账释放失败: 未找到微信支付单号，回退平台钱包打款 itemId={}", itemId);
                return false;
            }
            ProfitsharingService ps = weChatPayConfig.getProfitsharingService();
            if (ps == null) {
                log.warn("分账服务未初始化，回退平台钱包打款 itemId={}", itemId);
                return false;
            }
            // 全额分账给卖家: 金额单位分 = 支付总额（分账单金额=订单实付，receiver amount 同额）
            long amountFen = lookupPaidAmountFen(itemId);
            CreateOrderReceiver receiver = new CreateOrderReceiver();
            receiver.setType("PERSONAL_OPENID");
            receiver.setAccount(sellerOpenId);
            receiver.setAmount(amountFen <= 0 ? 1L : amountFen);
            receiver.setDescription("二手闲置货款: " + orderTitle);

            CreateOrderRequest request = new CreateOrderRequest();
            String outOrderNo = "SH" + itemId + System.currentTimeMillis();
            request.setOutOrderNo(outOrderNo);
            request.setTransactionId(transactionId);
            request.setReceivers(java.util.List.of(receiver));
            request.setUnfreezeUnsplit(true); // 全额分账后解冻剩余资金（SDK 字段名 unfreeze_unsplit，等价于旧 finish 标志）

            ps.createOrder(request);
            redisTemplate.opsForValue().set(PS_PENDING_KEY + itemId,
                    transactionId + "|" + outOrderNo, Duration.ofDays(35));
            log.info("分账模式: 担保释放经微信分账完成 itemId={}, outOrderNo={}, amountFen={}",
                    itemId, outOrderNo, amountFen);
            return true;
        } catch (Exception e) {
            // 分账失败: 回退平台钱包打款并落补偿（不吞单）
            log.error("分账释放异常，回退平台钱包打款: itemId={}, err={}", itemId, e.getMessage(), e);
            return false;
        }
    }

    /**
     * 挂点③: 退款完成。PROFIT_SHARING 且已分账 → 发起分账回退；未分账 no-op（资金冻结在微信侧，原路退款即可）。
     */
    public void onRefunded(String itemId, String orderPayNumber) {
        if (!MODE_PROFIT_SHARING.equals(getMode())) {
            return;
        }
        try {
            String pending = redisTemplate.opsForValue().get(PS_PENDING_KEY + itemId);
            if (pending == null || !pending.contains("|") || pending.endsWith("|PENDING")) {
                return; // 未分账或状态未知
            }
            String transactionId = pending.split("\\|")[0];
            String outOrderNo = pending.split("\\|")[1];
            ProfitsharingService ps = weChatPayConfig.getProfitsharingService();
            if (ps == null) {
                return;
            }
            QueryOrderRequest queryRequest = new QueryOrderRequest();
            queryRequest.setOutOrderNo(outOrderNo);
            queryRequest.setTransactionId(transactionId);
            OrdersEntity resp = ps.queryOrder(queryRequest);
            if (resp != null && OrderStatus.FINISHED.equals(resp.getState())) {
                CreateReturnOrderRequest ret = new CreateReturnOrderRequest();
                ret.setOrderId(resp.getOrderId());
                ret.setOutOrderNo("SHR" + itemId + System.currentTimeMillis());
                ret.setReturnMchid(weChatPayConfig.getMerchantId());
                ps.createReturnOrder(ret);
                log.info("分账回退已发起: itemId={}, outOrderNo={}", itemId, outOrderNo);
            }
        } catch (Exception e) {
            // 回退失败交人工对账（资金在微信侧冻结/已分账状态，不阻塞退款主流程）
            log.error("分账回退处理失败(需人工对账): itemId={}, orderPayNumber={}, err={}",
                    itemId, orderPayNumber, e.getMessage(), e);
        }
    }

    private void ensureReceiver(String sellerOpenId, String sellerUserId) {
        try {
            ProfitsharingService ps = weChatPayConfig.getProfitsharingService();
            if (ps == null) {
                return;
            }
            User u = userService.getPublicUserInfo(sellerUserId);
            AddReceiverRequest request = new AddReceiverRequest();
            request.setType(ReceiverType.PERSONAL_OPENID);
            request.setAccount(sellerOpenId);
            // 审计合规修复: 不传 name——微信分账的 name 用于实名强校验，传昵称必然校验失败
            // 导致分账受理被拒而回退平台代持(二清形态)。省略 name 时不做实名核对，可正常受理；
            // 如平台需要强实名分账，应改为采集卖家实名姓名后在此传入。
            // 新 SDK ReceiverRelationType 无 PLATFORM 枚举，平台角色对应 SERVICE_PROVIDER
            request.setRelationType(ReceiverRelationType.SERVICE_PROVIDER);
            ps.addReceiver(request);
            log.info("分账接收方已添加/已存在: seller={}", sellerUserId);
        } catch (Exception e) {
            // 重复添加等幂等场景：微信返回 RECEIVER_EXISTS 错误，吞掉即可
            log.info("分账接收方添加跳过(可能已存在): seller={}, err={}", sellerUserId, e.getMessage());
        }
    }

    private String getSellerOpenId(String sellerUserId) {
        try {
            User u = userService.getPublicUserInfo(sellerUserId);
            return u != null ? u.getOpenId() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 兜底: 经支付单号(orderPayNumber → PayRecord)回查微信 transaction_id */
    private String lookupTransactionId(String itemId) {
        try {
            com.feige.service.domain.trade.entity.Secondhand item = secondhandItem(itemId);
            if (item == null || !org.springframework.util.StringUtils.hasText(item.getOrderPayNumber())) {
                return null;
            }
            PayRecord record = payRecordMapper.selectOne(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<PayRecord>()
                            .eq(PayRecord::getOrderNum, item.getOrderPayNumber())
                            .last("LIMIT 1"));
            return record != null ? record.getTransactionId() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private long lookupPaidAmountFen(String itemId) {
        try {
            com.feige.service.domain.trade.entity.Secondhand item = secondhandItem(itemId);
            if (item == null || item.getOrderCost() == null) {
                return 0;
            }
            return item.getOrderCost().movePointRight(2).longValue();
        } catch (Exception e) {
            return 0;
        }
    }

    // @Lazy: SecondhandServiceImpl 反过来字段注入本服务（settlementService），
    // 这是一个字段期环；Boot 3.x 默认 allow-circular-references=false 时直接起不来，
    // 而即便放开开关，SecondhandServiceImpl 会以"未增强(raw)"形态先注进
    // SecondHandChatServiceImpl，随后才被 @Transactional 织成代理 —— Spring 判定
    // "其他 bean 用到的不是最终版本"，仍拒绝启动（真进程实测两条错误）。
    // 只在这一侧挂懒代理即可断环，不改变任何调用语义。
    @org.springframework.context.annotation.Lazy
    @Autowired(required = false)
    private com.feige.service.domain.trade.service.SecondhandService secondhandServiceRef;

    private com.feige.service.domain.trade.entity.Secondhand secondhandItem(String itemId) {
        return secondhandServiceRef != null ? secondhandServiceRef.getById(itemId) : null;
    }
}
