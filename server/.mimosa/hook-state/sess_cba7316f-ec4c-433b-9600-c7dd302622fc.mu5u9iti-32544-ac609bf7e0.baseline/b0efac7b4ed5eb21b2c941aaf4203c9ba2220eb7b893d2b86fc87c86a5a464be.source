package com.feige.service.domain.payment.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PayRecordService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 支付记录服务实现（payment 限界上下文）
 */
@Service
@RequiredArgsConstructor
public class PayRecordServiceImpl implements PayRecordService {

    private final PayRecordMapper payRecordMapper;

    @Override
    public PayRecord getByOrderNum(String orderNum, String userId) {
        return payRecordMapper.selectOne(
                new LambdaQueryWrapper<PayRecord>()
                        .eq(PayRecord::getOrderNum, orderNum)
                        .eq(PayRecord::getUserId, userId));
    }

    @Override
    public boolean claimIfUnused(String orderNum, String userId, String claimMark) {
        // 修复并发竞态: 使用CAS原子抢占支付订单，只有 relatedId 为空的订单才能被抢占
        int claimed = payRecordMapper.update(null,
                new LambdaUpdateWrapper<PayRecord>()
                        .eq(PayRecord::getOrderNum, orderNum)
                        .eq(PayRecord::getUserId, userId)
                        .isNull(PayRecord::getRelatedId)
                        .set(PayRecord::getRelatedId, claimMark)
                        .set(PayRecord::getUpdateTime, LocalDateTime.now()));
        return claimed > 0;
    }

    @Override
    public void saveRelatedId(PayRecord payRecord) {
        payRecordMapper.updateById(payRecord);
    }

    @Override
    public boolean hasPaidRecord(String userId, String orderType, String relatedId) {
        Long count = payRecordMapper.selectCount(
                new LambdaQueryWrapper<PayRecord>()
                        .eq(PayRecord::getUserId, userId)
                        .eq(PayRecord::getOrderType, orderType)
                        .eq(PayRecord::getRelatedId, relatedId)
                        .eq(PayRecord::getPayState,
                                com.feige.common.enums.PayState.PAID.getCode()));
        return count != null && count > 0;
    }

    @Override
    public boolean hasPaidRecordWithAmount(String userId, String orderType, String relatedId,
                                           java.math.BigDecimal expectedAmount) {
        if (expectedAmount == null) {
            // 无期望金额时退化为存在性校验，保持与 hasPaidRecord 同口径
            return hasPaidRecord(userId, orderType, relatedId);
        }
        java.util.List<PayRecord> records = payRecordMapper.selectList(
                new LambdaQueryWrapper<PayRecord>()
                        .eq(PayRecord::getUserId, userId)
                        .eq(PayRecord::getOrderType, orderType)
                        .eq(PayRecord::getRelatedId, relatedId)
                        .eq(PayRecord::getPayState,
                                com.feige.common.enums.PayState.PAID.getCode()));
        return records != null && records.stream().anyMatch(rec -> rec.getAmount() != null
                && rec.getAmount().compareTo(expectedAmount) == 0);
    }
}
