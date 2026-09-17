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
}
