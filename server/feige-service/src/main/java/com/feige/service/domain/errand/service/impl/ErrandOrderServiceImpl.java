package com.feige.service.domain.errand.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.enums.ErrandOrderState;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.entity.ErrandRating;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.mapper.ErrandOrderMapper;
import com.feige.service.domain.errand.mapper.ErrandRatingMapper;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.mq.MessageProducer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 跑腿订单服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ErrandOrderServiceImpl extends ServiceImpl<ErrandOrderMapper, ErrandOrder> implements ErrandOrderService {

    private final WalletService walletService;
    private final MessageProducer messageProducer;
    // BUG-P2-24: 注入ErrandRatingMapper支持评价系统
    private final ErrandRatingMapper errandRatingMapper;

    // BUG-4修复: 骑手资质校验依赖（字段注入保持测试构造函数兼容，无构造器循环）
    @Autowired
    private ErrandRiderService errandRiderService;
    // BUG-1修复: 确认完成前校验真实支付记录（@Lazy 打破 PaymentServiceImpl ↔ 本类构造器循环依赖）
    @Autowired
    @Lazy
    private PaymentService paymentService;
    // BUG-9修复: 评价一次性约束的 Redis 原子占位
    @Autowired
    private StringRedisTemplate redisTemplate;

    /**
     * SVC-019修复: 跑腿订单状态机合法转换白名单
     * key=当前状态, value=允许转到的目标状态集合
     */
    private static final java.util.Map<Integer, java.util.Set<Integer>> VALID_TRANSITIONS = java.util.Map.of(
        ErrandOrderState.PENDING.getCode(),    java.util.Set.of(ErrandOrderState.PAID.getCode(), ErrandOrderState.CANCELLED.getCode()),
        ErrandOrderState.PAID.getCode(),      java.util.Set.of(ErrandOrderState.ACCEPTED.getCode(), ErrandOrderState.CANCELLED.getCode()),
        ErrandOrderState.ACCEPTED.getCode(),  java.util.Set.of(ErrandOrderState.FINISHED.getCode(), ErrandOrderState.APPEALING.getCode(), ErrandOrderState.CANCELLED.getCode()),
        ErrandOrderState.FINISHED.getCode(),  java.util.Set.of(ErrandOrderState.APPEALING.getCode()),
        ErrandOrderState.APPEALING.getCode(), java.util.Set.of(ErrandOrderState.CANCELLED.getCode(), ErrandOrderState.FINISHED.getCode(), ErrandOrderState.ACCEPTED.getCode())
    );

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ErrandOrder publishErrand(ErrandOrder order) {
        if (!StringUtils.hasText(order.getOrderTitle())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单标题不能为空");
        }
        if (order.getOrderCost() == null || order.getOrderCost().compareTo(java.math.BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单费用必须大于0");
        }

        order.setId(IdUtils.generateOrderedId());
        order.setOrderState(ErrandOrderState.PENDING.getCode()); // 待支付（BUG-1: 支付后才进入接单大厅）
        // Bug#24修复: 移除无条件setIsPublic(1)，保留Controller从DTO设置的值
        // 如果isPublic为null则设默认值1(公开)
        if (order.getIsPublic() == null) {
            order.setIsPublic(1);
        }
        order.setRealReadNum(0);
        order.setReadNum(0);
        order.setImpression(0);
        order.setCreateTime(LocalDateTime.now());
        order.setUpdateTime(LocalDateTime.now());

        save(order);
        log.info("跑腿订单发布成功: id={}, publisherId={}", order.getId(), order.getPublisherId());
        return order;
    }

    @Override
    public Page<ErrandOrder> pageErrandList(int page, int pageSize, int schoolId, String orderKind) {
        LambdaQueryWrapper<ErrandOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ErrandOrder::getSchoolId, schoolId)
               // BUG-1修复: 接单大厅只展示已支付(PAID)订单 — 未支付订单不允许被接单
               .eq(ErrandOrder::getOrderState, ErrandOrderState.PAID.getCode())
               .eq(ErrandOrder::getIsPublic, 1);
        if (StringUtils.hasText(orderKind)) {
            wrapper.eq(ErrandOrder::getOrderKind, orderKind);
        }
        wrapper.orderByDesc(ErrandOrder::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    public ErrandOrder getErrandDetail(String id) {
        ErrandOrder order = getById(id);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        return order;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void acceptErrand(String id, String userId) {
        // 修复: 禁止发布者接自己的单
        ErrandOrder existing = getById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        if (existing.getPublisherId().equals(userId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能接自己发布的订单");
        }
        // BUG-4修复: 骑手资质校验 — 未申请/未通过审核/被封禁的账号不允许接单
        validateRiderQualified(userId);
        // BUG-1修复: 只有已支付(PAID)订单才可接单 — 堵住"发布(未支付)→接单→完成→凭空入账"的资金漏洞
        // S6修复: 使用原子UPDATE防竞态（WHERE order_state=PAID 确保只有一个接单成功）
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, id)
                .eq(ErrandOrder::getOrderState, ErrandOrderState.PAID.getCode())
                .set(ErrandOrder::getApplicantId, userId)
                .set(ErrandOrder::getOrderState, ErrandOrderState.ACCEPTED.getCode())
                .set(ErrandOrder::getStartTime, LocalDateTime.now())
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            // 影响行数=0 说明未支付/已被接单或不存在
            ErrandOrder order = getById(id);
            if (order == null) {
                throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
            }
            if (order.getOrderState() != null && order.getOrderState() == ErrandOrderState.PENDING.getCode()) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单尚未支付，暂不可接单");
            }
            throw new BusinessException(ErrorCode.ERRAND_ALREADY_ACCEPTED);
        }
        log.info("跑腿订单接单成功: id={}, applicantId={}", id, userId);
    }

    /**
     * BUG-4修复: 校验骑手资质 — 必须已申请骑手、审核通过(auditState=1)且未被封禁(isBanned=0)
     */
    private void validateRiderQualified(String userId) {
        ErrandRider rider = errandRiderService.getRiderByUserId(userId);
        if (rider == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "仅认证骑手可接单，请先申请成为骑手");
        }
        if (rider.getAuditState() == null || rider.getAuditState() != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "骑手资质未通过审核，无法接单");
        }
        if (rider.getIsBanned() != null && rider.getIsBanned() == 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "骑手账号已被封禁，无法接单");
        }
    }

    /**
     * BUG-4修复(结算侧): 结算前二次校验骑手状态（与 withdraw 的封禁校验对齐，收入环节同样拦截）
     */
    private boolean isRiderSettleable(String userId) {
        if (!StringUtils.hasText(userId) || errandRiderService == null) {
            return false;
        }
        ErrandRider rider = errandRiderService.getRiderByUserId(userId);
        return rider != null && rider.getAuditState() != null && rider.getAuditState() == 1
                && (rider.getIsBanned() == null || rider.getIsBanned() == 0);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmFinish(String id, String userId) {
        ErrandOrder order = getById(id);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        // 修复 Sec-M5: 仅允许发布者确认完成，骑手不能单方面完成订单
        if (!java.util.Objects.equals(order.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.ERRAND_NO_PERMISSION, "仅发布者可确认订单完成");
        }
        if (order.getOrderState() == null || order.getOrderState() != ErrandOrderState.ACCEPTED.getCode()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单当前状态不允许确认完成");
        }
        // BUG-1修复: 打款前校验订单存在真实已支付记录(金额一致)，否则拒绝完成 — 骑手入账以真实支付为前提
        verifyOrderPaid(order);
        // BUG-4修复(结算侧): 结算前二次校验骑手资质；不合格时不阻断订单完成(订单事实已交付)，
        // 仅阻断本次直接入账并转补偿队列处理
        boolean riderSettleable = isRiderSettleable(order.getApplicantId());
        // BUG修复: 使用CAS原子更新防止并发双重确认(两个请求同时通过状态检查导致重复打款)
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, id)
                .eq(ErrandOrder::getOrderState, ErrandOrderState.ACCEPTED.getCode())
                .set(ErrandOrder::getOrderState, ErrandOrderState.FINISHED.getCode())
                .set(ErrandOrder::getFinishTime, LocalDateTime.now())
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }

        // BUG-3修复: 打款移出主事务(afterCommit 模式，参照 SecondhandServiceImpl.confirmReceipt) —
        // addIncome 异常不再把共享事务标记 rollback-only 导致订单永久卡死；订单状态推进与打款解耦，
        // 打款失败仍发 MQ 补偿(此时订单已 FINISHED，补偿消费的终态校验可通过)
        if (StringUtils.hasText(order.getApplicantId()) && order.getOrderCost() != null) {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        settleRiderIncome(order, riderSettleable);
                    }
                });
            } else {
                // 无事务上下文时直接执行（防御性降级）
                log.warn("confirmFinish 在非事务上下文中被调用，直接执行打款: id={}", id);
                settleRiderIncome(order, riderSettleable);
            }
        }
        log.info("跑腿订单完成: id={}, userId={}", id, userId);
    }

    /**
     * BUG-1修复: 校验订单存在真实已支付记录 — PayRecord.payState=PAID 且金额与订单费用一致。
     * 优先按 orderPayNumber 反查，兜底按 relatedId=orderId 反查（兼容支付侧尚未回写 orderPayNumber 的订单）。
     */
    private void verifyOrderPaid(ErrandOrder order) {
        if (order.getOrderCost() == null || order.getOrderCost().compareTo(java.math.BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单费用异常，无法确认完成");
        }
        if (paymentService == null) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "支付服务不可用，无法确认订单完成");
        }
        PayRecord record = null;
        if (StringUtils.hasText(order.getOrderPayNumber())) {
            record = paymentService.getOne(new LambdaQueryWrapper<PayRecord>()
                    .eq(PayRecord::getOrderNum, order.getOrderPayNumber()), false);
        }
        if (record == null) {
            // D3-06修复(c): 兜底反查类型对齐实际落库值 — createPayment 按 bizType 保存 orderType，
            // 跑腿支付闭环打通后落库为 "ERRAND"（历史链路/兼容路径可能为 "ORDER"），原先 eq("ORDER")
            // 永远匹配不到 "ERRAND" 支付单，兜底反查形同虚设
            record = paymentService.getOne(new LambdaQueryWrapper<PayRecord>()
                    .eq(PayRecord::getRelatedId, order.getId())
                    .in(PayRecord::getOrderType, "ERRAND", "ORDER"), false);
        }
        boolean paid = record != null
                && record.getPayState() != null && record.getPayState() == PayState.PAID.getCode()
                && record.getAmount() != null && record.getAmount().compareTo(order.getOrderCost()) == 0;
        if (!paid) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单未支付或支付金额不一致，无法确认完成");
        }
    }

    /**
     * BUG-3修复: 骑手入账独立于订单事务执行（事务提交后调用），失败仅落 MQ 补偿，不影响已提交的订单状态
     */
    private void settleRiderIncome(ErrandOrder order, boolean riderSettleable) {
        if (!riderSettleable) {
            log.error("跑腿订单结算拦截: 接单者骑手资质不合格(未审核通过或已封禁)，转入补偿队列处理: orderId={}, riderId={}",
                    order.getId(), order.getApplicantId());
            sendRiderIncomeCompensate(order.getId());
            return;
        }
        try {
            walletService.addIncome(order.getApplicantId(), order.getId(),
                    order.getOrderCost(), "跑腿订单收入: " + order.getOrderTitle());
            log.info("跑腿订单收入已入账: riderId={}, amount={}", order.getApplicantId(), order.getOrderCost());
        } catch (Exception e) {
            // SVC-006修复: 打款失败时入 MQ 补偿队列，不静默吞掉
            log.error("跑腿订单收入入账失败(已入MQ补偿队列): orderId={}, riderId={}, amount={}, err={}",
                    order.getId(), order.getApplicantId(), order.getOrderCost(), e.getMessage(), e);
            sendRiderIncomeCompensate(order.getId());
        }
    }

    private void sendRiderIncomeCompensate(String orderId) {
        try {
            messageProducer.sendPaymentCallbackMessage(orderId, "RIDER_INCOME_COMPENSATE");
        } catch (Exception mqEx) {
            log.error("MQ补偿消息发送也失败(需人工补发): orderId={}, err={}", orderId, mqEx.getMessage(), mqEx);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelErrand(String id, String userId) {
        ErrandOrder order = getById(id);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        if (!java.util.Objects.equals(order.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.ERRAND_NO_PERMISSION);
        }
        // 修复: 状态机校验 — 使用枚举方法
        if (!ErrandOrderState.fromCode(order.getOrderState()).canCancel()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前状态不允许取消");
        }
        // 修复: 使用CAS原子UPDATE防止并发双重取消
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, id)
                .eq(ErrandOrder::getOrderState, order.getOrderState())
                .set(ErrandOrder::getOrderState, ErrandOrderState.CANCELLED.getCode())
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }
    }

    @Override
    public Page<ErrandOrder> pageMyErrand(int page, int pageSize, String userId, int role) {
        LambdaQueryWrapper<ErrandOrder> wrapper = new LambdaQueryWrapper<>();
        if (role == 0) {
            // 我发布的
            wrapper.eq(ErrandOrder::getPublisherId, userId);
        } else {
            // 我接的
            wrapper.eq(ErrandOrder::getApplicantId, userId);
        }
        wrapper.orderByDesc(ErrandOrder::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void appealErrand(String id, String userId, String reason) {
        ErrandOrder order = getById(id);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        // Bug修复: 验证调用者是否为订单发布者或接单者（防止越权申诉他人订单）
        if (!java.util.Objects.equals(order.getPublisherId(), userId) && !userId.equals(order.getApplicantId())) {
            throw new BusinessException(ErrorCode.ERRAND_NO_PERMISSION, "无权申诉此订单");
        }
        // 修复: 状态机校验 — 使用枚举方法
        if (!ErrandOrderState.fromCode(order.getOrderState()).canAppeal()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前状态不允许申诉");
        }
        // 修复: 使用CAS原子UPDATE防止并发双重申诉
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, id)
                .eq(ErrandOrder::getOrderState, order.getOrderState())
                .set(ErrandOrder::getOrderState, ErrandOrderState.APPEALING.getCode())
                .set(ErrandOrder::getAppealReason, reason)
                .set(ErrandOrder::getAppealTime, LocalDateTime.now())
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateErrandStatus(String orderId, Integer status) {
        ErrandOrder order = getById(orderId);
        if (order == null) {
            log.warn("内部API: 订单不存在 orderId={}", orderId);
            return false;
        }
        // SVC-019修复: 状态机校验 — 只允许合法的状态转换
        Integer currentStatus = order.getOrderState();
        java.util.Set<Integer> allowedTargets = VALID_TRANSITIONS.get(currentStatus);
        if (allowedTargets == null || !allowedTargets.contains(status)) {
            log.warn("内部API: 非法状态转换 orderId={}, currentStatus={}, targetStatus={}",
                    orderId, currentStatus, status);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "非法状态转换: " + currentStatus + " -> " + status);
        }
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, orderId)
                .eq(ErrandOrder::getOrderState, currentStatus)
                .set(ErrandOrder::getOrderState, status)
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.warn("内部API: 订单状态更新失败(并发冲突) orderId={}, currentStatus={}, targetStatus={}",
                    orderId, currentStatus, status);
            return false;
        }
        log.info("内部API: 订单状态更新成功 orderId={}, status={}", orderId, status);
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean assignRider(String orderId, String riderId) {
        ErrandOrder order = getById(orderId);
        if (order == null) {
            log.warn("内部API: 订单不存在 orderId={}", orderId);
            return false;
        }
        // BUG-4修复: 禁止把发布者指派为骑手（防止自接自付）
        if (java.util.Objects.equals(order.getPublisherId(), riderId)) {
            log.warn("内部API: 禁止将发布者指派为骑手 orderId={}, riderId={}", orderId, riderId);
            return false;
        }
        // BUG-4修复: 指派骑手同样需要通过资质校验（已审核通过且未被封禁）
        try {
            validateRiderQualified(riderId);
        } catch (BusinessException e) {
            log.warn("内部API: 指派骑手资质校验失败 orderId={}, riderId={}, err={}", orderId, riderId, e.getMessage());
            return false;
        }
        // BUG-1修复: 只有已支付订单才允许指派骑手（与 acceptErrand 保持同一支付门槛）
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, orderId)
                .eq(ErrandOrder::getOrderState, ErrandOrderState.PAID.getCode())
                .set(ErrandOrder::getApplicantId, riderId)
                .set(ErrandOrder::getOrderState, ErrandOrderState.ACCEPTED.getCode())
                .set(ErrandOrder::getStartTime, LocalDateTime.now())
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.warn("内部API: 分配骑手失败(订单已被接或状态已变更) orderId={}, riderId={}", orderId, riderId);
            return false;
        }
        log.info("内部API: 骑手分配成功 orderId={}, riderId={}", orderId, riderId);
        return true;
    }

    /**
     * BUG-P2-7修复: 跑腿订单超时自动取消
     * 定时任务每5分钟执行，将30分钟未接单的待接单订单自动取消
     * CAS: eq(orderState, PENDING) → orderState = CANCELLED
     */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 300000) // 5分钟
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int cancelExpiredOrders() {
        LocalDateTime expireTime = LocalDateTime.now().minusMinutes(30);
        // 查询超时的待接单订单
        List<ErrandOrder> expiredOrders = list(
                new LambdaQueryWrapper<ErrandOrder>()
                        .eq(ErrandOrder::getOrderState, ErrandOrderState.PENDING.getCode())
                        .lt(ErrandOrder::getCreateTime, expireTime));
        if (expiredOrders.isEmpty()) {
            return 0;
        }
        int cancelledCount = 0;
        for (ErrandOrder order : expiredOrders) {
            // CAS原子更新: orderState PENDING → CANCELLED
            int affected = baseMapper.update(null,
                    new LambdaUpdateWrapper<ErrandOrder>()
                            .eq(ErrandOrder::getId, order.getId())
                            .eq(ErrandOrder::getOrderState, ErrandOrderState.PENDING.getCode())
                            .set(ErrandOrder::getOrderState, ErrandOrderState.CANCELLED.getCode())
                            .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
            if (affected > 0) {
                cancelledCount++;
                log.info("跑腿订单超时自动取消: orderId={}, createTime={}", order.getId(), order.getCreateTime());
            }
        }
        if (cancelledCount > 0) {
            log.info("跑腿订单超时取消任务完成: 取消 {} 笔订单", cancelledCount);
        }
        return cancelledCount;
    }

    /**
     * BUG-P2-24: 跑腿订单评价
     * 订单完成后，发布者可对骑手进行评价（1-5星 + 评价标签 + 评价内容）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ErrandRating rateErrand(String orderId, String raterId, int score, String tags, String content) {
        ErrandOrder order = getById(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        // 仅发布者可评价
        if (!java.util.Objects.equals(order.getPublisherId(), raterId)) {
            throw new BusinessException(ErrorCode.ERRAND_NO_PERMISSION, "仅发布者可评价骑手");
        }
        // 订单必须已完成
        if (order.getOrderState() == null || order.getOrderState() != ErrandOrderState.FINISHED.getCode()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单未完成，无法评价");
        }
        // 校验评分范围
        if (score < 1 || score > 5) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "评分范围1-5星");
        }
        // BUG-9修复(一次性约束): Redis SETNX 原子占位 — 消除"先selectOne后insert"的并发双击窗口；
        // Redis 不可用时降级为仅 DB 查重（评价为非资金操作，允许降级保可用）
        String ratingGuardKey = "feige:errand:rating:" + orderId + ":" + raterId;
        Boolean acquired = null;
        try {
            acquired = redisTemplate.opsForValue().setIfAbsent(ratingGuardKey, "1", Duration.ofDays(7));
        } catch (Exception redisEx) {
            log.warn("评价幂等占位 Redis 不可用，降级为 DB 查重: orderId={}, err={}", orderId, redisEx.getMessage());
        }
        if (Boolean.FALSE.equals(acquired)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已评价过此订单");
        }
        if (Boolean.TRUE.equals(acquired) && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    // 事务回滚时归还占位键，允许用户重试评价
                    if (status == TransactionSynchronization.STATUS_ROLLED_BACK) {
                        try {
                            redisTemplate.delete(ratingGuardKey);
                        } catch (Exception e) {
                            log.warn("评价幂等占位回滚清理失败: key={}", ratingGuardKey);
                        }
                    }
                }
            });
        }
        // 幂等: DB 查重兜底（覆盖 Redis 键过期/丢失场景）
        ErrandRating existing = errandRatingMapper.selectOne(
                new LambdaQueryWrapper<ErrandRating>()
                        .eq(ErrandRating::getOrderId, orderId)
                        .eq(ErrandRating::getRaterId, raterId));
        if (existing != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已评价过此订单");
        }

        ErrandRating rating = new ErrandRating();
        rating.setId(IdUtils.generateOrderedId());
        rating.setOrderId(orderId);
        rating.setRaterId(raterId);
        rating.setRateeId(order.getApplicantId());
        rating.setSchoolId(order.getSchoolId());
        rating.setScore(score);
        rating.setTags(tags);
        rating.setContent(content);
        rating.setCreateTime(LocalDateTime.now());
        rating.setUpdateTime(LocalDateTime.now());
        errandRatingMapper.insert(rating);
        // BUG-9修复(评价联动): 评价落库后实时更新骑手评分 — 此前 rating 恒为申请时的 5.0，评分体系名存实亡
        if (StringUtils.hasText(order.getApplicantId()) && errandRiderService != null) {
            try {
                ErrandRider ratedRider = errandRiderService.getRiderByUserId(order.getApplicantId());
                if (ratedRider != null) {
                    errandRiderService.updateRating(ratedRider.getId(), score);
                }
            } catch (Exception e) {
                // 评分联动失败不阻断评价主流程（评价已落库），仅记录告警
                log.error("骑手评分联动失败: orderId={}, riderId={}, err={}", orderId, order.getApplicantId(), e.getMessage(), e);
            }
        }
        log.info("跑腿订单评价: orderId={}, raterId={}, rateeId={}, score={}", orderId, raterId, order.getApplicantId(), score);
        return rating;
    }

    /**
     * BUG-P2-24: 获取订单评价列表
     */
    @Override
    public List<ErrandRating> getRatingsByOrderId(String orderId) {
        return errandRatingMapper.selectList(
                new LambdaQueryWrapper<ErrandRating>()
                        .eq(ErrandRating::getOrderId, orderId)
                        .orderByDesc(ErrandRating::getCreateTime));
    }
}
