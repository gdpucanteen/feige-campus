package com.feige.service.domain.errand.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;
import com.feige.service.domain.errand.mapper.RiderBalanceRecordMapper;
import com.feige.service.domain.errand.service.RiderBalanceRecordService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 骑手余额流水服务实现（errand 限界上下文）
 */
@Service
@RequiredArgsConstructor
public class RiderBalanceRecordServiceImpl implements RiderBalanceRecordService {

    private final RiderBalanceRecordMapper riderBalanceRecordMapper;

    @Override
    public void save(RiderBalanceRecord record) {
        riderBalanceRecordMapper.insert(record);
    }

    @Override
    public Page<RiderBalanceRecord> pageByUser(int page, int pageSize, String userId) {
        // 修复 H8: 使用 MyBatis-Plus Page 对象替代 SQL 字符串拼接，防止注入
        Page<RiderBalanceRecord> p = new Page<>(page, pageSize);
        return riderBalanceRecordMapper.selectPage(p,
                new LambdaQueryWrapper<RiderBalanceRecord>()
                        .eq(RiderBalanceRecord::getUserId, userId)
                        .orderByDesc(RiderBalanceRecord::getCreateTime));
    }

    @Override
    public java.math.BigDecimal sumIncomeByUser(String userId) {
        Object value = riderBalanceRecordMapper.selectObjs(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<RiderBalanceRecord>()
                        .select("COALESCE(SUM(CASE WHEN amount > 0 THEN amount ELSE 0 END), 0)")
                        .eq("user_id", userId))
                .stream().findFirst().orElse(null);
        if (value instanceof java.math.BigDecimal decimal) return decimal;
        return value == null ? java.math.BigDecimal.ZERO : new java.math.BigDecimal(value.toString());
    }

    @Override
    public boolean existsIncomeByOrderId(String orderId) {
        return riderBalanceRecordMapper.selectCount(
                new LambdaQueryWrapper<RiderBalanceRecord>()
                        .eq(RiderBalanceRecord::getOrderId, orderId)
                        .eq(RiderBalanceRecord::getChangeType, 1)) > 0;
    }
}
