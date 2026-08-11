package com.feige.service.domain.payment.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;
import com.feige.service.domain.errand.service.RiderBalanceRecordService;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.payment.service.WalletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import com.feige.common.utils.IdUtils;

/**
 * 钱包Service实现 — 骑手余额/提现管理
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WalletServiceImpl implements WalletService {

    private final ErrandRiderService errandRiderService;
    private final RiderBalanceRecordService riderBalanceRecordService;

    @Override
    public BigDecimal getBalance(String userId) {
        ErrandRider rider = errandRiderService.getRiderByUserId(userId);
        if (rider == null) return BigDecimal.ZERO;
        return rider.getBalance() != null ? rider.getBalance() : BigDecimal.ZERO;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addIncome(String userId, String orderId, BigDecimal amount, String description) {
        ErrandRider rider = errandRiderService.getRiderByUserId(userId);
        if (rider == null) throw new BusinessException(ErrorCode.NOT_FOUND, "骑手信息不存在");

        // 修复 H2/S8: 使用原子SQL更新余额，防止并发Lost Update
        // Bug#93修复: IService.update(Wrapper)返回boolean而非int，改用baseMapper.update获取影响行数
        int affected = errandRiderService.getBaseMapper().update(null, new LambdaUpdateWrapper<ErrandRider>()
                .eq(ErrandRider::getId, rider.getId())
                .setSql("balance = balance + {0}", amount)
                .setSql("total_income = total_income + {0}", amount)
                .setSql("total_orders = total_orders + 1")
                .set(ErrandRider::getUpdateTime, LocalDateTime.now()));

        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "余额更新失败");
        }

        // BUG-P2-15修复: CAS更新后重新查询骑手记录，获取准确的最新余额作为 balanceAfter
        // 原实现直接用旧余额+变更值计算，并发场景下 balanceAfter 记录不准
        ErrandRider updatedRider = errandRiderService.getRiderByUserId(userId);
        BigDecimal newBalance = updatedRider != null && updatedRider.getBalance() != null
                ? updatedRider.getBalance() : BigDecimal.ZERO;

        // 记录流水
        RiderBalanceRecord record = new RiderBalanceRecord();
        record.setId(IdUtils.generateId());
        record.setRiderId(rider.getId());
        record.setUserId(userId);
        record.setChangeType(1); // 接单收入
        record.setAmount(amount);
        record.setBalanceAfter(newBalance);
        record.setOrderId(orderId);
        record.setDescription(description);
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        riderBalanceRecordService.save(record);

        log.info("骑手收入: userId={}, amount={}, balance={}", userId, amount, newBalance);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RiderBalanceRecord withdraw(String userId, BigDecimal amount, String description) {
        // BUG修复: 校验提现金额必须大于0，防止负数提现(负数会绕过余额检查并增加余额)
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "提现金额必须大于0");
        }
        ErrandRider rider = errandRiderService.getRiderByUserId(userId);
        if (rider == null) throw new BusinessException(ErrorCode.NOT_FOUND, "骑手信息不存在");
        if (rider.getAuditState() == null || rider.getAuditState() != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "骑手未通过审核");
        }
        if (rider.getIsBanned() != null && rider.getIsBanned() == 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "骑手已被封禁");
        }
        if (rider.getBalance() == null || rider.getBalance().compareTo(amount) < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "余额不足");
        }
        // 原子扣减余额 (修复: 使用 setSql 原子操作，配合 ge 条件防透支)
        // Bug#93修复: IService.update(Wrapper)返回boolean而非int，改用baseMapper.update获取影响行数
        int updated = errandRiderService.getBaseMapper().update(null, new LambdaUpdateWrapper<ErrandRider>()
                .eq(ErrandRider::getId, rider.getId())
                .ge(ErrandRider::getBalance, amount)
                .setSql("balance = balance - {0}", amount)
                .set(ErrandRider::getUpdateTime, LocalDateTime.now()));

        if (updated == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "余额不足（并发扣款失败）");
        }

        // BUG-P2-15修复: CAS更新后重新查询骑手记录，获取准确的最新余额作为 balanceAfter
        ErrandRider updatedRider = errandRiderService.getRiderByUserId(userId);
        BigDecimal newBalance = updatedRider != null && updatedRider.getBalance() != null
                ? updatedRider.getBalance() : BigDecimal.ZERO;

        // 记录流水
        RiderBalanceRecord record = new RiderBalanceRecord();
        record.setId(IdUtils.generateId());
        record.setRiderId(rider.getId());
        record.setUserId(userId);
        record.setChangeType(2); // 提现
        record.setAmount(amount.negate()); // 提现为负
        record.setBalanceAfter(newBalance);
        record.setDescription(description != null ? description : "骑手提现");
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        riderBalanceRecordService.save(record);

        log.info("骑手提现: userId={}, amount={}, balance={}", userId, amount, newBalance);
        return record;
    }

    @Override
    public Page<RiderBalanceRecord> pageRecords(int page, int pageSize, String userId) {
        // 通过 errand 上下文服务调用，避免跨上下文访问 RiderBalanceRecordMapper
        return riderBalanceRecordService.pageByUser(page, pageSize, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adjustBalance(String userId, BigDecimal amount, String description, String operatorId) {
        ErrandRider rider = errandRiderService.getRiderByUserId(userId);
        if (rider == null) throw new BusinessException(ErrorCode.NOT_FOUND, "骑手信息不存在");

        BigDecimal currentBalance = rider.getBalance() != null ? rider.getBalance() : BigDecimal.ZERO;
        BigDecimal newBalance = currentBalance.add(amount);
        if (newBalance.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "调整后余额不能为负");
        }

        // 修复: 并发防透支 — 如果是扣减(amount<0)，SQL层面添加 balance >= |amount| 条件
        LambdaUpdateWrapper<ErrandRider> updateWrapper = new LambdaUpdateWrapper<ErrandRider>()
                .eq(ErrandRider::getId, rider.getId())
                .setSql("balance = balance + {0}", amount)
                .set(ErrandRider::getUpdateTime, LocalDateTime.now());
        if (amount.compareTo(BigDecimal.ZERO) < 0) {
            updateWrapper.ge(ErrandRider::getBalance, amount.negate());
        }
        // SVC-008修复: 使用 baseMapper.update() 返回 int 影响行数，而非 IService.update() 返回 boolean
        int affected = errandRiderService.getBaseMapper().update(null, updateWrapper);
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "余额更新失败（并发冲突）");
        }

        // BUG-P2-15修复: CAS更新后重新查询骑手记录，获取准确的最新余额
        ErrandRider updatedRider = errandRiderService.getRiderByUserId(userId);
        BigDecimal actualBalance = updatedRider != null && updatedRider.getBalance() != null
                ? updatedRider.getBalance() : newBalance;

        RiderBalanceRecord record = new RiderBalanceRecord();
        record.setId(IdUtils.generateId());
        record.setRiderId(rider.getId());
        record.setUserId(userId);
        record.setChangeType(4); // 管理员调整
        record.setAmount(amount);
        record.setBalanceAfter(actualBalance);
        record.setDescription("管理员调整: " + (description != null ? description : "") + " (操作人: " + operatorId + ")");
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        riderBalanceRecordService.save(record);

        log.info("管理员调整余额: userId={}, amount={}, balance={}, operator={}", userId, amount, actualBalance, operatorId);
    }

    /**
     * 2.2修复: 内部余额入账 — 供支付回调等系统内部调用
     * 不需要ADMIN权限，changeType=5(充值入账)
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addBalanceInternal(String userId, BigDecimal amount, String description, String source) {
        ErrandRider rider = errandRiderService.getRiderByUserId(userId);
        if (rider == null) {
            log.warn("内部余额入账失败(用户未注册骑手): userId={}, amount={}, source={}", userId, amount, source);
            throw new BusinessException(ErrorCode.NOT_FOUND, "骑手信息不存在");
        }

        BigDecimal currentBalance = rider.getBalance() != null ? rider.getBalance() : BigDecimal.ZERO;
        BigDecimal newBalance = currentBalance.add(amount);
        if (newBalance.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "调整后余额不能为负");
        }

        // SVC-008修复: 使用 baseMapper.update() 返回 int 影响行数，而非 IService.update() 返回 boolean
        int affected = errandRiderService.getBaseMapper().update(null, new LambdaUpdateWrapper<ErrandRider>()
                .eq(ErrandRider::getId, rider.getId())
                .setSql("balance = balance + {0}", amount)
                .set(ErrandRider::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "余额入账失败");
        }

        // BUG-P2-15修复: CAS更新后重新查询骑手记录，获取准确的最新余额
        ErrandRider updatedRider = errandRiderService.getRiderByUserId(userId);
        BigDecimal actualBalance = updatedRider != null && updatedRider.getBalance() != null
                ? updatedRider.getBalance() : newBalance;

        RiderBalanceRecord record = new RiderBalanceRecord();
        record.setId(IdUtils.generateId());
        record.setRiderId(rider.getId());
        record.setUserId(userId);
        record.setChangeType(5); // 充值入账
        record.setAmount(amount);
        record.setBalanceAfter(actualBalance);
        record.setDescription("充值入账: " + (description != null ? description : "") + " (来源: " + source + ")");
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        riderBalanceRecordService.save(record);

        log.info("内部余额入账: userId={}, amount={}, balance={}, source={}", userId, amount, actualBalance, source);
    }

    @Override
    public Page<ErrandRider> getProfitRanking(
            Integer schoolId, int page, int pageSize) {
        Page<ErrandRider> p = new Page<>(page, pageSize);
        LambdaQueryWrapper<ErrandRider> wrapper = new LambdaQueryWrapper<ErrandRider>()
                .eq(ErrandRider::getAuditState, 1)
                .eq(ErrandRider::getIsBanned, 0)
                .gt(ErrandRider::getTotalIncome, 0);
        // 修复: schoolId 过滤条件缺失导致跨校数据泄露
        // SEC-014修复: schoolId > 0 时才过滤，schoolId=0 不匹配任何学校
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(ErrandRider::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(ErrandRider::getTotalIncome);
        return errandRiderService.page(p, wrapper);
    }
}
