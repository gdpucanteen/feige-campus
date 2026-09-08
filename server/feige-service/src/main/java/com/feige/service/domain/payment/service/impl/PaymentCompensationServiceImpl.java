package com.feige.service.domain.payment.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.payment.entity.PaymentCompensation;
import com.feige.service.domain.payment.mapper.PaymentCompensationMapper;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 资金补偿服务实现 — P1-T1.3/T1.6/T1.7
 */
@Slf4j
@Service
public class PaymentCompensationServiceImpl extends ServiceImpl<PaymentCompensationMapper, PaymentCompensation>
        implements PaymentCompensationService {

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordCompensation(String orderNum, String userId, BigDecimal amount,
                                   String compType, String relatedId, String failReason) {
        // Bug #233: amount参数校验
        if (orderNum == null || orderNum.trim().isEmpty()) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "订单号不能为空");
        }
        if (userId == null || userId.trim().isEmpty()) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "用户ID不能为空");
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "补偿金额必须大于0");
        }
        // Bug #233: 补偿金额上限校验，防止异常大金额
        if (amount.compareTo(new BigDecimal("1000000")) > 0) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "补偿金额超过上限");
        }
        PaymentCompensation comp = new PaymentCompensation()
                .setOrderNum(orderNum)
                .setUserId(userId)
                .setAmount(amount)
                .setCompType(compType)
                .setRelatedId(relatedId)
                .setStatus(0) // 待补偿
                .setFailReason(failReason)
                .setRetryCount(0)
                .setCreateTime(LocalDateTime.now())
                .setUpdateTime(LocalDateTime.now());
        save(comp);
        log.warn("资金补偿记录: orderNum={}, userId={}, amount={}, compType={}, reason={}",
                orderNum, userId, amount, compType, failReason);
    }

    @Override
    public List<PaymentCompensation> findPending(int limit) {
        // S15修复: 用 Page 对象替代 .last("LIMIT " + limit) 防止SQL拼接风险
        // D3-07修复: 排除仅人工类型(PAYMENT_DLX/TRANSFER_RECONCILE) — 死信记录 status=0 且 switch 不命中，
        // 按 createTime 升序一批 50 条，积压后每轮补偿重放永远只捞出死信记录，
        // RECHARGE 入账/ADMIRE 结算等真实资金兜底被整体饿死。人工类型改由 findManualPending 限量老化。
        Page<PaymentCompensation> page = new Page<>(1, limit);
        return page(page, new LambdaQueryWrapper<PaymentCompensation>()
                .eq(PaymentCompensation::getStatus, 0)
                .notIn(PaymentCompensation::getCompType, MANUAL_ONLY_COMP_TYPES)
                .orderByAsc(PaymentCompensation::getCreateTime)).getRecords();
    }

    @Override
    public List<PaymentCompensation> findManualPending(int limit) {
        // D3-07: 仅人工类型的待处理记录，按 createTime 升序限量返回（每轮老化上限由调用方控制）
        Page<PaymentCompensation> page = new Page<>(1, limit);
        return page(page, new LambdaQueryWrapper<PaymentCompensation>()
                .eq(PaymentCompensation::getStatus, 0)
                .in(PaymentCompensation::getCompType, MANUAL_ONLY_COMP_TYPES)
                .orderByAsc(PaymentCompensation::getCreateTime)).getRecords();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markCompensated(Long id) {
        // P1修复: 补充终态守卫 — 仅当 status=0(待补偿) 时才标记为已补偿，防止重复打款
        boolean affected = update(new LambdaUpdateWrapper<PaymentCompensation>()
                .eq(PaymentCompensation::getId, id)
                .eq(PaymentCompensation::getStatus, 0)
                .set(PaymentCompensation::getStatus, 1)
                .set(PaymentCompensation::getUpdateTime, LocalDateTime.now()));
        if (!affected) {
            log.warn("补偿记录 {} 已被处理或不存在，跳过重复标记", id);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void incrementRetryCount(Long id) {
        // Bug #232: 最大重试次数限制，超过后标记为失败状态
        PaymentCompensation comp = getById(id);
        if (comp == null) {
            log.warn("补偿记录 {} 不存在，无法递增重试次数", id);
            return;
        }
        int maxRetry = 10; // 最大重试10次
        int currentRetry = comp.getRetryCount() != null ? comp.getRetryCount() : 0;
        if (currentRetry >= maxRetry) {
            // Bug #232: 超过最大重试次数，标记为永久失败
            update(new LambdaUpdateWrapper<PaymentCompensation>()
                    .eq(PaymentCompensation::getId, id)
                    .set(PaymentCompensation::getStatus, 2) // 2=永久失败
                    .set(PaymentCompensation::getUpdateTime, LocalDateTime.now()));
            log.error("补偿记录 {} 达到最大重试次数 {}，标记为永久失败", id, maxRetry);
            return;
        }
        update(new LambdaUpdateWrapper<PaymentCompensation>()
                .eq(PaymentCompensation::getId, id)
                .setSql("retry_count = retry_count + 1")
                .set(PaymentCompensation::getUpdateTime, LocalDateTime.now()));
    }
}
