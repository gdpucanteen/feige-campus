package com.feige.service.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.entity.PayRecord;
import com.feige.service.entity.Vip;
import com.feige.service.mapper.PayRecordMapper;
import com.feige.service.mapper.VipMapper;
import com.feige.service.service.VipService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 会员服务实现
 * 修复 Sec-C4: activateVip 现在需要验证支付订单
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VipServiceImpl extends ServiceImpl<VipMapper, Vip> implements VipService {

    private final PayRecordMapper payRecordMapper;

    /** VIP价格表（单位：元） */
    private static final BigDecimal[] VIP_PRICES = {
            BigDecimal.ZERO,
            new BigDecimal("9.90"),    // 月卡
            new BigDecimal("25.90"),   // 季卡
            new BigDecimal("88.00")    // 年卡
    };

    @Override
    public Vip getMyVip(String userId) {
        Vip vip = getOne(new LambdaQueryWrapper<Vip>()
                .eq(Vip::getUserId, userId)
                .orderByDesc(Vip::getCreateTime)
                .last("LIMIT 1"), false);

        // 检查是否已过期，过期则更新状态
        if (vip != null && vip.getState() != null && vip.getState() == 1 && vip.getExpireTime() != null
                && vip.getExpireTime().isBefore(LocalDateTime.now())) {
            // 修复Bug#50: 使用CAS原子更新状态，防止并发覆盖
            update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Vip>()
                    .eq(Vip::getId, vip.getId())
                    .eq(Vip::getState, 1)
                    .set(Vip::getState, 2)
                    .set(Vip::getUpdateTime, LocalDateTime.now()));
            vip.setState(2); // 已过期
        }
        return vip;
    }

    @Override
    public boolean isVip(String userId) {
        Vip vip = getMyVip(userId);
        return vip != null && vip.getState() != null && vip.getState() == 1;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Vip activateVip(String userId, int vipType, String orderNum) {
        if (vipType < 1 || vipType > 3) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "无效的会员类型");
        }

        // 修复 Sec-C4: 必须提供支付订单号
        if (!StringUtils.hasText(orderNum)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "缺少支付订单号，无法激活会员");
        }

        // 验证支付记录是否存在且已支付
        PayRecord payRecord = payRecordMapper.selectOne(
                new LambdaQueryWrapper<PayRecord>()
                        .eq(PayRecord::getOrderNum, orderNum)
                        .eq(PayRecord::getUserId, userId));
        if (payRecord == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "支付订单不存在");
        }
        if (payRecord.getPayState() == null || payRecord.getPayState() != PayState.PAID.getCode()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单未支付，无法激活会员");
        }

        // 验证支付金额是否匹配VIP类型价格
        BigDecimal expectedPrice = VIP_PRICES[vipType];
        if (payRecord.getAmount() == null || payRecord.getAmount().compareTo(expectedPrice) < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, 
                    "支付金额不匹配，" + getVipTypeName(vipType) + "需要" + expectedPrice + "元");
        }

        // 修复并发竞态: 使用CAS原子抢占支付订单，防止同一订单被重复使用激活VIP
        // 只有 relatedId 为空的订单才能被抢占
        int claimed = payRecordMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<PayRecord>()
                        .eq(PayRecord::getOrderNum, orderNum)
                        .eq(PayRecord::getUserId, userId)
                        .isNull(PayRecord::getRelatedId)
                        .set(PayRecord::getRelatedId, "CLAIMING_" + userId + "_" + System.currentTimeMillis())
                        .set(PayRecord::getUpdateTime, LocalDateTime.now()));
        if (claimed == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该支付订单已被使用或不存在，无法重复激活");
        }

        // 重新查询被抢占的支付记录
        payRecord = payRecordMapper.selectOne(
                new LambdaQueryWrapper<PayRecord>()
                        .eq(PayRecord::getOrderNum, orderNum)
                        .eq(PayRecord::getUserId, userId));

        // 检查是否已有生效中的会员
        Vip existing = getMyVip(userId);
        if (existing != null && existing.getState() != null && existing.getState() == 1) {
            // 回滚抢占标记
            payRecord.setRelatedId(null);
            payRecord.setUpdateTime(LocalDateTime.now());
            payRecordMapper.updateById(payRecord);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前会员尚未过期");
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expireTime = switch (vipType) {
            case 1 -> now.plusMonths(1);    // 月卡
            case 2 -> now.plusMonths(3);    // 季卡
            case 3 -> now.plusYears(1);     // 年卡
            default -> now.plusMonths(1);
        };

        Vip vip = new Vip();
        vip.setId(IdUtils.generateId());
        vip.setUserId(userId);
        vip.setVipType(vipType);
        vip.setStartTime(now);
        vip.setExpireTime(expireTime);
        vip.setState(1); // 生效中
        vip.setCreateTime(now);
        vip.setUpdateTime(now);
        save(vip);
        // BUG修复: 标记支付订单已被使用，防止重复激活
        payRecord.setRelatedId(vip.getId());
        payRecord.setUpdateTime(LocalDateTime.now());
        payRecordMapper.updateById(payRecord);
        log.info("会员激活成功: userId={}, vipType={}, orderNum={}, expireTime={}", userId, vipType, orderNum, expireTime);
        return vip;
    }

    private String getVipTypeName(int vipType) {
        return switch (vipType) {
            case 1 -> "月卡";
            case 2 -> "季卡";
            case 3 -> "年卡";
            default -> "未知";
        };
    }
}
