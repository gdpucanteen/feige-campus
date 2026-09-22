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

import java.math.BigDecimal;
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

    /**
     * P1-2: 大厅列表排序查询小改 — 新增白名单排序（最新/金额最高/金额最低）+ 可选金额区间过滤。
     * 排序取值只允许接口常量 SORT_LATEST/SORT_PRICE_DESC/SORT_PRICE_ASC，
     * 白名单外/null 一律回退最新排序，列名由 Lambda 硬编码解析，外部字符串不进 SQL，杜绝注入。
     */
    @Override
    public Page<ErrandOrder> pageErrandList(int page, int pageSize, int schoolId, String orderKind,
                                            String sort, BigDecimal minCost, BigDecimal maxCost) {
        if (minCost != null && maxCost != null && minCost.compareTo(maxCost) > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "金额区间无效：最低金额不能大于最高金额");
        }
        LambdaQueryWrapper<ErrandOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ErrandOrder::getSchoolId, schoolId)
               // BUG-1修复: 接单大厅只展示已支付(PAID)订单 — 未支付订单不允许被接单
               .eq(ErrandOrder::getOrderState, ErrandOrderState.PAID.getCode())
               .eq(ErrandOrder::getIsPublic, 1);
        if (StringUtils.hasText(orderKind)) {
            wrapper.eq(ErrandOrder::getOrderKind, orderKind);
        }
        if (minCost != null) {
            wrapper.ge(ErrandOrder::getOrderCost, minCost);
        }
        if (maxCost != null) {
            wrapper.le(ErrandOrder::getOrderCost, maxCost);
        }
        String sortKey = StringUtils.hasText(sort) ? sort : ErrandOrderService.SORT_LATEST;
        switch (sortKey) {
            case ErrandOrderService.SORT_PRICE_DESC ->
                    wrapper.orderByDesc(ErrandOrder::getOrderCost).orderByDesc(ErrandOrder::getCreateTime);
            case ErrandOrderService.SORT_PRICE_ASC ->
                    wrapper.orderByAsc(ErrandOrder::getOrderCost).orderByDesc(ErrandOrder::getCreateTime);
            // 白名单外取值（含 SORT_LATEST）统一回退最新排序
            default -> wrapper.orderByDesc(ErrandOrder::getCreateTime);
        }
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
        // P0-3: 通知发布者 — 订单已被接单
        sendErrandNotification(existing.getPublisherId(), userId, "跑腿订单已被接单",
                "您的订单「" + safeTitle(existing) + "」已被骑手接单，请保持联系畅通", id);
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
        // P0-3: 通知骑手 — 发布者已确认完成，收益即将入账
        if (StringUtils.hasText(order.getApplicantId())) {
            sendErrandNotification(order.getApplicantId(), userId, "跑腿订单已完成",
                    "订单「" + safeTitle(order) + "」已确认完成，跑腿收益将入账您的钱包", id);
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
        // V3-R1-3修复: 申诉仲裁中(APPEALING)禁止发布者直接取消 —
        // 否则骑手 ACCEPTED 后申诉待仲裁期间，发布者一取消（finishTime==null）即自动原路退款，
        // 骑手投入的履约分文未得，且订单进 CANCELLED 后 arbitrateErrand(仅接受 APPEALING)
        // 抛"仅申诉中的订单可仲裁"，该仲裁案被永久吞掉。APPEALING 的唯一出口是仲裁裁决
        // （arbitrateErrand 7→5 继续履行结算骑手 / 7→10 退款取消）。
        if (order.getOrderState() != null
                && order.getOrderState() == ErrandOrderState.APPEALING.getCode()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "订单已进入申诉仲裁流程，不能取消，请等待仲裁结果");
        }
        // V4-R1-1修复: 取消执行体与用户取消共用 doCancelWithRefund（canCancel 白名单 + CAS + 通知骑手 + 已支付单 afterCommit 原路退款）
        doCancelWithRefund(order, false);
    }

    /**
     * V4-R1-1: 用户取消 / 管理端取消共用的取消执行体 —
     * canCancel 状态白名单（仅 PENDING/PAID/ACCEPTED，APPEALING/FINISHED/EXCEPTION 不经此入口）
     * + CAS 原子置 CANCELLED + 通知骑手 + 已支付且骑手未结算时 afterCommit 原路退款。
     * 调用方必须已加载订单并完成各自的入口校验（用户侧校验发布者身份+APPEALING 拦截 /
     * 管理端显式拒绝 APPEALING 并记录操作者审计）。
     *
     * @param byAdmin 是否管理端发起（骑手通知文案区分取消主体）
     */
    private void doCancelWithRefund(ErrandOrder order, boolean byAdmin) {
        // 修复: 状态机校验 — 使用枚举方法
        if (order.getOrderState() == null || !ErrandOrderState.fromCode(order.getOrderState()).canCancel()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前状态不允许取消");
        }
        // P0-2: 记录取消前的状态/凭证，用于判定是否需要自动退款
        boolean wasPaid = order.getOrderState() != null
                && order.getOrderState() != ErrandOrderState.PENDING.getCode();
        // finishTime 非空说明订单曾完成过（完成后申诉再取消），骑手收益可能已结算，禁止自动退款
        boolean riderNeverSettled = order.getFinishTime() == null;
        // 修复: 使用CAS原子UPDATE防止并发双重取消
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, order.getId())
                .eq(ErrandOrder::getOrderState, order.getOrderState())
                .set(ErrandOrder::getOrderState, ErrandOrderState.CANCELLED.getCode())
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }
        // P0-3: 通知已接单的骑手 — 订单被取消（含退款安排）
        if (StringUtils.hasText(order.getApplicantId())) {
            String refundHint = wasPaid ? "，已支付费用将原路退回发布者" : "";
            sendErrandNotification(order.getApplicantId(), order.getPublisherId(),
                    "跑腿订单已取消",
                    "订单「" + safeTitle(order) + "」已被" + (byAdmin ? "管理员" : "发布者") + "取消" + refundHint,
                    order.getId());
        }
        // P0-2: 已支付订单取消后自动原路退款（事务提交后执行；退款失败由对账任务重试，不阻断取消）
        if (wasPaid && riderNeverSettled) {
            refundCancelledOrderAfterCommit(order);
        }
    }

    /**
     * V4-R1-1: 管理端取消订单 — 与用户取消完全同一退款语义。
     * 原实现是裸 UPDATE（仅 ne(CANCELLED)），可把 APPEALING(7)/FINISHED(5)/EXCEPTION(99) 无差别打成
     * CANCELLED 且不退款不通知：APPEALING 单被吞后 arbitrateErrand（仅接受 APPEALING）必抛
     * "仅申诉中的订单可仲裁"，仲裁案被永久销毁 — 与用户侧 V3-R1-3 的"仲裁唯一出口"不变量对齐。
     *
     * @param id         订单ID
     * @param operatorId 操作管理员用户ID（审计日志用）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminCancelErrand(String id, String operatorId) {
        ErrandOrder order = getById(id);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        // a) APPEALING 显式拒绝 — 唯一出口是仲裁裁决（arbitrateErrand 7→5 结算骑手 / 7→10 退款取消）
        if (order.getOrderState() != null
                && order.getOrderState() == ErrandOrderState.APPEALING.getCode()) {
            log.warn("管理员取消被拒绝(申诉仲裁中): id={}, operator={}, operatorId={}", id, operatorId, operatorId);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "申诉处理中，请先仲裁");
        }
        // b) 其余状态复用与用户取消相同的语义: canCancel 白名单 + CAS + 通知骑手 + 已支付单 afterCommit 退款
        doCancelWithRefund(order, true);
        log.info("管理员取消跑腿订单(含退款/通知语义): id={}, operator={}, prevState={}", id, operatorId, order.getOrderState());
    }

    // ==================== P0-2: 取消/仲裁自动原路退款 ====================

    /**
     * P0-2: 查找订单对应的支付记录 — 优先按 orderPayNumber 反查，
     * 兜底按 relatedId=orderId 反查（与 verifyOrderPaid 同一兼容策略，取最新一条）。
     */
    private PayRecord findOrderPayRecord(ErrandOrder order) {
        if (paymentService == null) {
            return null;
        }
        PayRecord record = null;
        if (StringUtils.hasText(order.getOrderPayNumber())) {
            record = paymentService.getOne(new LambdaQueryWrapper<PayRecord>()
                    .eq(PayRecord::getOrderNum, order.getOrderPayNumber()), false);
        }
        if (record == null) {
            record = paymentService.getOne(new LambdaQueryWrapper<PayRecord>()
                    .eq(PayRecord::getRelatedId, order.getId())
                    .in(PayRecord::getOrderType, "ERRAND", "ORDER")
                    .orderByDesc(PayRecord::getCreateTime)
                    .last("LIMIT 1"), false);
        }
        return record;
    }

    /**
     * P0-2: 事务提交后对已取消订单发起原路退款。
     * 退款放在 afterCommit：渠道受理成功后即便后续异常也不会回滚"订单已取消"事实；
     * 退款失败仅告警，由 retryCancelledRefunds 对账任务幂等重试（refundWithOrderNum 内部 CAS 防双退）。
     */
    private void refundCancelledOrderAfterCommit(ErrandOrder order) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    doRefundCancelledOrder(order);
                }
            });
        } else {
            // 无事务上下文时直接执行（防御性降级，与 settleRiderIncome 同策略）
            doRefundCancelledOrder(order);
        }
    }

    /**
     * P0-2: 实际退款执行 — 幂等：无已支付记录/已全额退款/终态直接跳过；
     * 金额取 min(orderCost, 渠道剩余可退)，杜绝超额退款尝试。
     */
    private void doRefundCancelledOrder(ErrandOrder order) {
        try {
            PayRecord record = findOrderPayRecord(order);
            if (record == null) {
                log.warn("跑腿取消退款跳过(未找到支付记录): orderId={}", order.getId());
                return;
            }
            int payState = record.getPayState() != null ? record.getPayState() : -1;
            boolean refundableChannelState = payState == PayState.PAID.getCode()
                    || payState == PayState.REFUNDING.getCode();
            if (!refundableChannelState) {
                // REFUNDED/CLOSED 等终态不重复退款
                return;
            }
            BigDecimal total = record.getAmount() != null ? record.getAmount() : BigDecimal.ZERO;
            BigDecimal alreadyRefunded = record.getRefundAmount() != null ? record.getRefundAmount() : BigDecimal.ZERO;
            if (alreadyRefunded.compareTo(total) >= 0) {
                log.info("跑腿取消退款跳过(已全额退款): orderId={}", order.getId());
                return;
            }
            BigDecimal remain = total.subtract(alreadyRefunded);
            BigDecimal amount = order.getOrderCost() == null ? remain : order.getOrderCost().min(remain);
            if (amount.compareTo(BigDecimal.ZERO) <= 0) {
                return;
            }
            int result = paymentService.refundWithOrderNum(amount, record.getOrderNum());
            if (result == 1) {
                log.info("跑腿取消退款已受理: orderId={}, orderNum={}, amount={}", order.getId(), record.getOrderNum(), amount);
                // P0-3: 通知发布者退款已发起
                sendErrandNotification(order.getPublisherId(), null,
                        "退款已发起",
                        "订单「" + safeTitle(order) + "」已取消，退款 " + amount + " 元将原路退回",
                        order.getId());
            } else if (result == 2) {
                log.info("跑腿取消退款-已全额退款幂等返回: orderId={}", order.getId());
            } else {
                log.error("跑腿取消退款失败(待对账重试): orderId={}, orderNum={}, result={}", order.getId(), record.getOrderNum(), result);
            }
        } catch (Exception e) {
            // 退款失败不抛出 — afterCommit 内抛异常无意义且可能中断调用方；对账任务会重试
            log.error("跑腿取消退款异常(待对账重试): orderId={}, err={}", order.getId(), e.getMessage(), e);
        }
    }

    /**
     * P0-2: 取消退款对账任务 — 扫描近期已取消但支付记录仍未退全款的订单，幂等重试原路退款。
     * 覆盖: afterCommit 退款时渠道故障、应用重启丢同步、PENDING 单"已支付但履约回调未达"被超时取消等场景。
     * 幂等保障: refundWithOrderNum 返回2(已全额退款)/CAS 防双退；finishTime 非空(骑手可能已结算)的订单跳过。
     *
     * V3-R1-4修复: 补 @SchedulerLock — 对齐 PaymentScheduledTasks 既有约定（ShedLockConfig，
     * Redis LockProvider），多实例部署时同一任务同一时刻只有一个实例执行，避免重复扫描/重复渠道查询。
     * V3-R1-8修复: 扫描窗口 7 天 → 30 天 — 渠道长时间故障(>7天)恢复后，更早的未退成功取消单
     * 不再滑出自动化兜底；窗口内扫描量可控（仅 CANCELLED 单 + LIMIT 50，且 PAID/REFUNDING
     * 才进入退款循环，已退全款的单在内存中即跳过）。
     *
     * V4-R1-2修复: 排序 updateTime DESC → ASC — 退款只更新 PayRecord、不回写 ErrandOrder.updateTime，
     * 已退全款的 CANCELLED 单在 30 天窗口内恒留在扫描集；原 DESC 让它们恒排最前，窗口内 CANCELLED
     * 单超过 50 笔时排名 51+ 的"退款失败待重试"单整窗无人扫描，直到 ge(update_time, since) 边界把它
     * 永久踢出（补退饿死）。改 ASC 后最旧者先处理：任何待重试单都会随时间推进进入前 50 名被扫描，
     * 30 天窗口 + LIMIT 50 组合下不存在恒久饿死；已退全款的跳过补 log.debug 可观察。
     */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 1800000) // 30分钟
    @net.javacrumbs.shedlock.spring.annotation.SchedulerLock(
            name = "errandRetryCancelledRefunds", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public int retryCancelledRefunds() {
        if (paymentService == null) {
            return 0;
        }
        // V3-R1-8: 30 天窗口（原 7 天），防渠道长故障恢复后边界外的取消单永远无人补退
        LocalDateTime since = LocalDateTime.now().minusDays(30);
        List<ErrandOrder> cancelledOrders = list(new LambdaQueryWrapper<ErrandOrder>()
                .eq(ErrandOrder::getOrderState, ErrandOrderState.CANCELLED.getCode())
                .ge(ErrandOrder::getUpdateTime, since)
                // V4-R1-2: ASC — 最旧的先处理天然轮转，新取消单不再被已退全款的旧单挤出扫描窗口
                .orderByAsc(ErrandOrder::getUpdateTime)
                .last("LIMIT 50"));
        int refunded = 0;
        for (ErrandOrder order : cancelledOrders) {
            if (order.getFinishTime() != null) {
                continue; // 曾完成过（骑手收益可能已结算），不自动退款，需人工仲裁
            }
            try {
                PayRecord record = findOrderPayRecord(order);
                if (record == null) {
                    continue;
                }
                int payState = record.getPayState() != null ? record.getPayState() : -1;
                if (payState != PayState.PAID.getCode() && payState != PayState.REFUNDING.getCode()) {
                    continue;
                }
                BigDecimal total = record.getAmount() != null ? record.getAmount() : BigDecimal.ZERO;
                BigDecimal alreadyRefunded = record.getRefundAmount() != null ? record.getRefundAmount() : BigDecimal.ZERO;
                if (total.compareTo(BigDecimal.ZERO) <= 0 || alreadyRefunded.compareTo(total) >= 0) {
                    // V4-R1-2: 跳过可观察 — 已退全款的单退款不回写 ErrandOrder.updateTime，窗口内会反复入扫描集
                    log.debug("跑腿取消退款对账跳过(已全额退款/金额异常): orderId={}, alreadyRefunded={}, total={}",
                            order.getId(), alreadyRefunded, total);
                    continue;
                }
                BigDecimal remain = total.subtract(alreadyRefunded);
                BigDecimal amount = order.getOrderCost() == null ? remain : order.getOrderCost().min(remain);
                if (amount.compareTo(BigDecimal.ZERO) <= 0) {
                    continue;
                }
                int result = paymentService.refundWithOrderNum(amount, record.getOrderNum());
                if (result == 1) {
                    refunded++;
                    log.info("跑腿取消退款对账重试成功: orderId={}, amount={}", order.getId(), amount);
                }
            } catch (Exception e) {
                log.error("跑腿取消退款对账重试失败: orderId={}, err={}", order.getId(), e.getMessage(), e);
            }
        }
        if (refunded > 0) {
            log.info("跑腿取消退款对账任务完成: 本轮补退 {} 笔", refunded);
        }
        return refunded;
    }

    // ==================== P0-6: 申诉仲裁 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean arbitrateErrand(String orderId, boolean refund, String operatorId, String remark) {
        ErrandOrder order = getById(orderId);
        if (order == null) {
            log.warn("申诉仲裁: 订单不存在 orderId={}", orderId);
            return false;
        }
        if (order.getOrderState() == null || order.getOrderState() != ErrandOrderState.APPEALING.getCode()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "仅申诉中的订单可仲裁");
        }
        int targetState = refund ? ErrandOrderState.CANCELLED.getCode() : ErrandOrderState.FINISHED.getCode();
        // 仲裁备注追加到申诉原因（截断防溢出），供两端详情展示判责结果
        String appealNote = buildArbitrateNote(order.getAppealReason(), refund, operatorId, remark);
        LambdaUpdateWrapper<ErrandOrder> arbitrateUpdate = new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, orderId)
                .eq(ErrandOrder::getOrderState, ErrandOrderState.APPEALING.getCode())
                .set(ErrandOrder::getOrderState, targetState)
                .set(ErrandOrder::getAppealReason, appealNote)
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now());
        if (!refund) {
            // P0修复(审计V9-R0-2): "继续履行"必须回写 finish_time，维持"finish_time 非空=骑手可能
            // 已结算"不变量——否则该单再次进入申诉并被裁"取消退款"时，会因 finishTime==null 被判
            // "骑手从未结算"而自动全额退款给发布者，而骑手收入未追回（平台双向流出 orderCost）。
            // COALESCE 保留先前的真实完成时间，仅补齐为 null 的场景。
            arbitrateUpdate.setSql("finish_time = COALESCE(finish_time, {0})", LocalDateTime.now());
        }
        int affected = baseMapper.update(null, arbitrateUpdate);
        if (affected == 0) {
            log.warn("申诉仲裁: 并发状态冲突 orderId={}", orderId);
            return false;
        }
        boolean riderNeverSettled = order.getFinishTime() == null;
        // P0-3: 仲裁结果通知双方
        String resultText = refund ? "客服判定：订单取消，已支付费用将原路退回发布者" : "客服判定：订单继续履行，骑手正常结算";
        sendErrandNotification(order.getPublisherId(), operatorId, "跑腿申诉已裁决",
                "订单「" + safeTitle(order) + "」" + resultText, orderId);
        if (StringUtils.hasText(order.getApplicantId())) {
            sendErrandNotification(order.getApplicantId(), operatorId, "跑腿申诉已裁决",
                    "订单「" + safeTitle(order) + "」" + resultText, orderId);
        }
        if (refund) {
            if (!riderNeverSettled) {
                // 完成后申诉再取消：骑手收益可能已结算，禁止自动原路退款（防资金双流），转人工
                log.error("申诉仲裁退款拦截: 订单曾完成(骑手可能已入账)，不自动退款需人工处理: orderId={}", orderId);
                return true;
            }
            refundCancelledOrderAfterCommit(order);
        } else {
            // 继续履行 → 复用 confirmFinish 的结算链路给骑手入账（支付校验失败则仅告警转人工，不回滚仲裁）
            if (StringUtils.hasText(order.getApplicantId()) && order.getOrderCost() != null) {
                try {
                    verifyOrderPaid(order);
                } catch (BusinessException e) {
                    log.error("申诉仲裁(继续履行)支付校验失败，跳过自动结算需人工处理: orderId={}, err={}", orderId, e.getMessage());
                    return true;
                }
                boolean riderSettleable = isRiderSettleable(order.getApplicantId());
                if (TransactionSynchronizationManager.isSynchronizationActive()) {
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            settleRiderIncome(order, riderSettleable);
                        }
                    });
                } else {
                    settleRiderIncome(order, riderSettleable);
                }
            }
        }
        log.info("申诉仲裁完成: orderId={}, refund={}, operator={}", orderId, refund, operatorId);
        return true;
    }

    /** P0-6: 拼接仲裁备注（截断 remark 防止 appeal_reason 列溢出） */
    private String buildArbitrateNote(String originReason, boolean refund, String operatorId, String remark) {
        String note = "【仲裁:" + (refund ? "取消退款" : "继续履行") + " by " + operatorId + "]";
        if (StringUtils.hasText(remark)) {
            String trimmed = remark.length() > 100 ? remark.substring(0, 100) : remark;
            note += trimmed;
        }
        if (!StringUtils.hasText(originReason)) {
            return note;
        }
        String merged = originReason + " " + note;
        return merged.length() > 500 ? merged.substring(0, 500) : merged;
    }

    // ==================== P0-3: 通知接线 ====================

    /**
     * P0-3: 发送跑腿站内通知（走既有 MQ 通知管线 → Remind 落库 + WS 推送 + 微信订阅消息）。
     * 通知失败仅告警，绝不影响主流程。
     */
    private void sendErrandNotification(String toUserId, String fromUserId, String title, String content, String orderId) {
        if (!StringUtils.hasText(toUserId) || messageProducer == null) {
            return;
        }
        try {
            messageProducer.sendNotification(com.feige.service.mq.NotificationMessage.builder()
                    .type(com.feige.service.mq.NotificationMessage.NotificationType.ERRAND)
                    .toUserId(toUserId)
                    .fromUserId(fromUserId)
                    .title(title)
                    .content(content)
                    .bizId(orderId)
                    .build());
        } catch (Exception e) {
            log.warn("跑腿通知发送失败: to={}, orderId={}, err={}", toUserId, orderId, e.getMessage());
        }
    }

    /** 防空/防超长取订单标题（通知文案用） */
    private String safeTitle(ErrandOrder order) {
        String title = order.getOrderTitle();
        if (!StringUtils.hasText(title)) {
            return order.getId();
        }
        return title.length() > 30 ? title.substring(0, 30) + "…" : title;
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
        // P0-3: 通知申诉对方 — 申诉已发起（发布者申诉→通知骑手；骑手申诉→通知发布者）
        String counterpart = java.util.Objects.equals(order.getPublisherId(), userId)
                ? order.getApplicantId() : order.getPublisherId();
        String reasonBrief = StringUtils.hasText(reason)
                ? (reason.length() > 50 ? reason.substring(0, 50) + "…" : reason) : "";
        sendErrandNotification(counterpart, userId, "跑腿订单发起申诉",
                "订单「" + safeTitle(order) + "」发起申诉" + (reasonBrief.isEmpty() ? "" : "：" + reasonBrief)
                        + "，客服将尽快仲裁",
                id);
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
            // 在途支付竞态防御(与 SecondhandServiceImpl.releaseExpiredOrders 的 BUG-6 同源):
            // 已被支付单认领(orderPayNumber 非空)且支付单仍为 PENDING(用户已拉起支付、尚未付款，
            // prepay 2 小时内随时可能付款)的订单不可取消 — 否则"付款后回调未达窗口"内订单被置
            // CANCELLED，回调 tryAdvanceErrandToPaid 仅允许 PENDING→PAID 落空，钱已扣、订单已死，
            // 且取消侧退款路径(doRefundCancelledOrder)对 PENDING 支付单不生效 → 资金滞留需人工。
            // 弃单由 PaymentServiceImpl.closeExpiredPendingPayments 关单并释放认领后下一轮再清理。
            // 支付单已 PAID/REFUNDING(回调丢失的已付款单)保持原有"取消+自动原路退款"恢复路径；
            // REFUNDED/CLOSED 等终态无在途资金，正常取消。
            PayRecord claimedPayRecord = null;
            if (StringUtils.hasText(order.getOrderPayNumber())) {
                claimedPayRecord = findOrderPayRecord(order);
                if (claimedPayRecord != null && claimedPayRecord.getPayState() != null
                        && claimedPayRecord.getPayState() == PayState.PENDING.getCode()) {
                    log.info("跑腿订单超时取消跳过(在途支付认领待支付，等待回调或关单释放): orderId={}, orderPayNumber={}",
                            order.getId(), order.getOrderPayNumber());
                    continue;
                }
            }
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
                // P0-2: 防御"已支付但履约回调未达"的 PENDING 单被误取消 — 存在已支付记录则自动原路退款
                //（正常 PENDING 单无支付记录，此处零开销跳过；即便 afterCommit 退款失败也有 retryCancelledRefunds 兜底）
                PayRecord payRecord = claimedPayRecord != null ? claimedPayRecord : findOrderPayRecord(order);
                if (payRecord != null) {
                    refundCancelledOrderAfterCommit(order);
                }
            }
        }
        if (cancelledCount > 0) {
            log.info("跑腿订单超时取消任务完成: 取消 {} 笔订单", cancelledCount);
        }
        return cancelledCount;
    }

    /**
     * DIMC-03 (dim-consistency B-3): 用户注销时清理在途跑腿单。
     *
     * 状态决策（Grep 核实后的最小改动）:
     *  - 发布者 PENDING(0)/PAID(1)：无骑手履约投入，复用 doCancelWithRefund（CAS 置 CANCELLED
     *    + 通知骑手 + 已支付单原路退款，afterCommit 语义与取消对账任务兜底均已存在，不新写退款逻辑）；
     *  - 发布者 ACCEPTED(2)：骑手已接单可能已投入履约，直接取消=骑手白干（新纠纷），
     *    平台代确认打款=骑手未送货也拿钱（新纠纷）→ 转 APPEALING(7) 进仲裁队列，由管理端
     *    arbitrateErrand 裁决（7→5 结算骑手 / 7→10 退款取消）。不走 EXCEPTION(99)：
     *    其在全系统无出口（VALID_TRANSITIONS 无 99 键、canCancel=false、仲裁仅收 APPEALING），
     *    转 99 只是把死局换个编号；
     *  - 骑手侧 ACCEPTED(2)：接单骑手注销后发布者无人履约也无人取消，CAS 置 CANCELLED
     *    （finishTime=null → doCancelWithRefund 自动原路退款发布者）+ 通知发布者。
     *
     * 事务语义: 不加 @Transactional — 若调用方（deleteAccount）有事务则天然加入，
     * 退款走 afterCommit 对齐外层提交；单笔失败 catch 后继续，绝不抛出阻断注销主流程。
     * 单批各限 200 笔有界（注销用户在途单正常为个位数，200 为防御上限，超出留下一轮人工兜底）。
     */
    @Override
    public int cleanupInFlightOrdersForDeletion(String userId) {
        if (!StringUtils.hasText(userId)) {
            return 0;
        }
        int handled = 0;
        // a) 发布者侧在途单: PENDING/PAID 自动取消（含退款），ACCEPTED 转平台代管仲裁
        List<ErrandOrder> asPublisher = list(new LambdaQueryWrapper<ErrandOrder>()
                .eq(ErrandOrder::getPublisherId, userId)
                .in(ErrandOrder::getOrderState,
                        ErrandOrderState.PENDING.getCode(),
                        ErrandOrderState.PAID.getCode(),
                        ErrandOrderState.ACCEPTED.getCode())
                .last("LIMIT 200"));
        for (ErrandOrder order : asPublisher) {
            try {
                Integer state = order.getOrderState();
                if (state == null) {
                    continue;
                }
                if (state == ErrandOrderState.ACCEPTED.getCode()) {
                    handled += transferPublisherDeletedOrderToArbitration(order);
                } else {
                    // PENDING/PAID: 与用户取消同一执行体（canCancel 白名单 + CAS + 通知骑手 + 退款）
                    doCancelWithRefund(order, true);
                    handled++;
                    log.info("注销清理-发布者在途单已取消: orderId={}, state={}", order.getId(), state);
                }
            } catch (Exception e) {
                log.error("注销清理-发布者在途单处理失败(留人工兜底): orderId={}, err={}",
                        order.getId(), e.getMessage(), e);
            }
        }
        // b) 骑手侧在途单: 接单骑手注销，ACCEPTED 单取消并退款发布者
        List<ErrandOrder> asRider = list(new LambdaQueryWrapper<ErrandOrder>()
                .eq(ErrandOrder::getApplicantId, userId)
                .eq(ErrandOrder::getOrderState, ErrandOrderState.ACCEPTED.getCode())
                .last("LIMIT 200"));
        for (ErrandOrder order : asRider) {
            try {
                doCancelWithRefund(order, true);
                handled++;
                // doCancelWithRefund 只通知骑手（注销人本人），发布者需要单独知晓履约人与资金去向
                sendErrandNotification(order.getPublisherId(), userId,
                        "跑腿订单已取消",
                        "订单「" + safeTitle(order) + "」的接单骑手已注销账号，订单已取消，已支付费用将原路退回您",
                        order.getId());
                log.info("注销清理-骑手侧在途单已取消并退款发布者: orderId={}", order.getId());
            } catch (Exception e) {
                log.error("注销清理-骑手侧在途单处理失败(留人工兜底): orderId={}, err={}",
                        order.getId(), e.getMessage(), e);
            }
        }
        if (handled > 0) {
            log.info("注销清理-在途跑腿单处理完成: userId={}, handled={}", userId, handled);
        }
        return handled;
    }

    /**
     * DIMC-03: 发布者已注销的 ACCEPTED 单转平台代管仲裁 —
     * CAS(2→7) + 申诉原因追加平台代管标注（供管理端仲裁列表直接识别缘由）+ 通知骑手。
     *
     * @return CAS 成功返回 1，并发冲突（订单已被骑手完成/申诉/取消）返回 0
     */
    private int transferPublisherDeletedOrderToArbitration(ErrandOrder order) {
        String note = "【平台代管:发布者已注销，转仲裁裁定继续履行(结算骑手)或取消退款】";
        String mergedReason = (StringUtils.hasText(order.getAppealReason())
                ? order.getAppealReason() + " " : "") + note;
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, order.getId())
                .eq(ErrandOrder::getOrderState, ErrandOrderState.ACCEPTED.getCode())
                .set(ErrandOrder::getOrderState, ErrandOrderState.APPEALING.getCode())
                .set(ErrandOrder::getAppealReason,
                        mergedReason.length() > 500 ? mergedReason.substring(0, 500) : mergedReason)
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.info("注销清理-ACCEPTED单转仲裁并发冲突跳过(骑手已推进状态): orderId={}", order.getId());
            return 0;
        }
        if (StringUtils.hasText(order.getApplicantId())) {
            sendErrandNotification(order.getApplicantId(), order.getPublisherId(),
                    "跑腿订单转平台处理",
                    "订单「" + safeTitle(order) + "」的发布者已注销账号，订单已转平台仲裁处理，履约报酬将由平台裁定结算",
                    order.getId());
        }
        log.info("注销清理-发布者ACCEPTED单已转平台代管仲裁: orderId={}", order.getId());
        return 1;
    }

    /**
     * BUG-P2-24: 跑腿订单评价
     * V40 起双向: 订单完成后，发布者可评骑手，骑手也可评发布者 — 方向由评价人身份推断
     * （raterId==publisherId → 评骑手；raterId==applicantId → 评发布者；其余拒绝）。
     * 存储复用 bbs_errand_rating 的 rater/ratee 对称设计（uk_order_rater 保证每评价人每单一条），
     * 无需额外 DDL。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ErrandRating rateErrand(String orderId, String raterId, int score, String tags, String content) {
        ErrandOrder order = getById(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        // V40: 双向评价 — 按评价人身份推断方向（发布者评骑手 / 骑手评发布者），非双方拒绝
        boolean byRider;
        if (java.util.Objects.equals(order.getPublisherId(), raterId)) {
            byRider = false;
        } else if (StringUtils.hasText(order.getApplicantId())
                && order.getApplicantId().equals(raterId)) {
            byRider = true;
        } else {
            throw new BusinessException(ErrorCode.ERRAND_NO_PERMISSION, "仅订单发布者或接单骑手可评价");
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

        // V40: 被评价人按方向对称 — 骑手评发布者时 ratee=发布者；发布者评骑手时 ratee=骑手
        String rateeId = byRider ? order.getPublisherId() : order.getApplicantId();
        ErrandRating rating = new ErrandRating();
        rating.setId(IdUtils.generateOrderedId());
        rating.setOrderId(orderId);
        rating.setRaterId(raterId);
        rating.setRateeId(rateeId);
        rating.setSchoolId(order.getSchoolId());
        rating.setScore(score);
        rating.setTags(tags);
        rating.setContent(content);
        rating.setCreateTime(LocalDateTime.now());
        rating.setUpdateTime(LocalDateTime.now());
        errandRatingMapper.insert(rating);
        // BUG-9修复(评价联动): 发布者评价落库后实时更新骑手评分 — 此前 rating 恒为申请时的 5.0，评分体系名存实亡
        // V40: 骑手评发布者方向不联动骑手评分（被评价人是发布者，非 ErrandRider 档案）
        if (!byRider && StringUtils.hasText(order.getApplicantId()) && errandRiderService != null) {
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
        log.info("跑腿订单评价: orderId={}, raterId={}, rateeId={}, byRider={}, score={}", orderId, raterId, rateeId, byRider, score);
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

    // ==================== V40: 跑腿取送凭证照片 ====================

    /** V40: 凭证 URL 最大长度（与列宽 VARCHAR(512) 对齐） */
    private static final int EVIDENCE_URL_MAX_LEN = 512;

    /**
     * V40: 骑手上传跑腿取送凭证照片 — 服务端只存 OSS URL。
     * 校验链: type 白名单 → URL 非空/https/≤512 → 订单存在 → 仅本单骑手 → 状态白名单(ACCEPTED/FINISHED)
     * → CAS 更新（WHERE order_state 校验通过时的状态，防止校验后订单被并发推进/终结后仍被改写）。
     * 允许重传覆盖（"confirmFinish 前后均可补传"，最后一次上传为准）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void uploadEvidence(String orderId, String userId, String type, String photoUrl) {
        // a) type 白名单: 仅 pickup / deliver
        if (!ErrandOrderService.EVIDENCE_TYPE_PICKUP.equals(type)
                && !ErrandOrderService.EVIDENCE_TYPE_DELIVER.equals(type)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "凭证类型不合法（仅支持 pickup/deliver）");
        }
        // b) URL 校验: 非空、https 白名单、≤512（与列宽对齐）
        if (!StringUtils.hasText(photoUrl)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "凭证照片地址不能为空");
        }
        if (photoUrl.length() > EVIDENCE_URL_MAX_LEN) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "凭证照片地址不能超过512字符");
        }
        if (!photoUrl.startsWith("https://")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "凭证照片地址必须为 https");
        }
        if (!StringUtils.hasText(userId)) {
            throw new BusinessException(ErrorCode.ERRAND_NO_PERMISSION, "未登录，无法上传凭证");
        }
        ErrandOrder order = getById(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        // c) 仅本单骑手可上传（防发布者/陌生人伪造履约凭证）
        if (!StringUtils.hasText(order.getApplicantId()) || !order.getApplicantId().equals(userId)) {
            throw new BusinessException(ErrorCode.ERRAND_NO_PERMISSION, "仅本单骑手可上传凭证");
        }
        // d) 状态白名单: 接单后(ACCEPTED)至已完成(FINISHED)可上传/补传；
        //    接单前(PAID/PENDING)/取消/申诉仲裁中不可传
        Integer state = order.getOrderState();
        boolean stateAllowed = state != null
                && (state == ErrandOrderState.ACCEPTED.getCode() || state == ErrandOrderState.FINISHED.getCode());
        if (!stateAllowed) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单当前状态不允许上传凭证");
        }
        // e) CAS 更新: 以校验通过时的状态为条件，防并发状态变更窗口（影响行数=0 即状态已变更）
        LambdaUpdateWrapper<ErrandOrder> uw = new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, orderId)
                .eq(ErrandOrder::getOrderState, state)
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now());
        if (ErrandOrderService.EVIDENCE_TYPE_PICKUP.equals(type)) {
            uw.set(ErrandOrder::getPickupPhotoUrl, photoUrl);
        } else {
            uw.set(ErrandOrder::getDeliverPhotoUrl, photoUrl);
        }
        int affected = baseMapper.update(null, uw);
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }
        log.info("跑腿凭证照片已上传: orderId={}, type={}, riderId={}", orderId, type, userId);
    }
}
