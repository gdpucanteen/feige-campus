package com.feige.service.domain.payment.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.payment.entity.UserWallet;
import com.feige.service.domain.payment.entity.UserWalletRecord;
import com.feige.service.domain.payment.mapper.UserWalletMapper;
import com.feige.service.domain.payment.mapper.UserWalletRecordMapper;
import com.feige.service.domain.payment.service.UserWalletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 用户通用钱包服务实现 — P1-T1.5
 * 替代 ErrandRider.balance 寄生写法，每个用户都有独立钱包
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserWalletServiceImpl extends ServiceImpl<UserWalletMapper, UserWallet> implements UserWalletService {

    private final UserWalletMapper userWalletMapper;
    private final UserWalletRecordMapper userWalletRecordMapper;

    /**
     * 获取或创建用户钱包
     */
    private UserWallet getOrCreateWallet(String userId) {
        UserWallet wallet = userWalletMapper.selectOne(
                new LambdaQueryWrapper<UserWallet>()
                        .eq(UserWallet::getUserId, userId), false);
        if (wallet == null) {
            wallet = new UserWallet()
                    .setUserId(userId)
                    .setBalance(BigDecimal.ZERO)
                    .setFrozenBalance(BigDecimal.ZERO)
                    .setTotalIncome(BigDecimal.ZERO)
                    .setCreateTime(LocalDateTime.now())
                    .setUpdateTime(LocalDateTime.now());
            try {
                userWalletMapper.insert(wallet);
            } catch (Exception e) {
                // 并发创建：重新查询
                wallet = userWalletMapper.selectOne(
                        new LambdaQueryWrapper<UserWallet>()
                                .eq(UserWallet::getUserId, userId), false);
                if (wallet == null) {
                    throw new BusinessException(ErrorCode.SYSTEM_ERROR, "用户钱包创建失败");
                }
            }
        }
        return wallet;
    }

    @Override
    public BigDecimal getBalance(String userId) {
        UserWallet wallet = userWalletMapper.selectOne(
                new LambdaQueryWrapper<UserWallet>()
                        .eq(UserWallet::getUserId, userId), false);
        if (wallet == null) return BigDecimal.ZERO;
        return wallet.getBalance() != null ? wallet.getBalance() : BigDecimal.ZERO;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addBalance(String userId, BigDecimal amount, int changeType, String relatedId, String description) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "入账金额必须大于0");
        }
        UserWallet wallet = getOrCreateWallet(userId);

        // 原子更新余额
        int affected = userWalletMapper.update(null,
                new LambdaUpdateWrapper<UserWallet>()
                        .eq(UserWallet::getId, wallet.getId())
                        .setSql("balance = balance + {0}", amount)
                        .setSql("total_income = total_income + {0}", amount)
                        .set(UserWallet::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "钱包入账失败");
        }

        // 查询更新后余额
        UserWallet updated = userWalletMapper.selectById(wallet.getId());
        BigDecimal newBalance = updated != null && updated.getBalance() != null
                ? updated.getBalance() : BigDecimal.ZERO;

        // 记录流水
        UserWalletRecord record = new UserWalletRecord()
                .setId(IdUtils.generateOrderedId())
                .setUserId(userId)
                .setChangeType(changeType)
                .setAmount(amount)
                .setBalanceAfter(newBalance)
                .setRelatedId(relatedId)
                .setDescription(description)
                .setCreateTime(LocalDateTime.now())
                .setUpdateTime(LocalDateTime.now());
        userWalletRecordMapper.insert(record);

        log.info("用户钱包入账: userId={}, amount={}, changeType={}, balance={}", userId, amount, changeType, newBalance);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean freezeBalance(String userId, BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "冻结金额必须大于0");
        }
        UserWallet wallet = getOrCreateWallet(userId);

        // CAS: balance >= amount 才扣减
        int affected = userWalletMapper.update(null,
                new LambdaUpdateWrapper<UserWallet>()
                        .eq(UserWallet::getId, wallet.getId())
                        .ge(UserWallet::getBalance, amount)
                        .setSql("balance = balance - {0}", amount)
                        .setSql("frozen_balance = frozen_balance + {0}", amount)
                        .set(UserWallet::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.warn("钱包冻结失败(余额不足): userId={}, amount={}", userId, amount);
            return false;
        }
        log.info("钱包冻结成功: userId={}, amount={}", userId, amount);
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unfreezeBalance(String userId, BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) return;
        UserWallet wallet = getOrCreateWallet(userId);

        int affected = userWalletMapper.update(null,
                new LambdaUpdateWrapper<UserWallet>()
                        .eq(UserWallet::getId, wallet.getId())
                        .ge(UserWallet::getFrozenBalance, amount)
                        .setSql("frozen_balance = frozen_balance - {0}", amount)
                        .setSql("balance = balance + {0}", amount)
                        .set(UserWallet::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.warn("钱包解冻失败: userId={}, amount={}", userId, amount);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "钱包解冻失败");
        }
        log.info("钱包解冻成功: userId={}, amount={}", userId, amount);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmFrozenOut(String userId, BigDecimal amount, String relatedId, String description) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) return;
        UserWallet wallet = getOrCreateWallet(userId);

        int affected = userWalletMapper.update(null,
                new LambdaUpdateWrapper<UserWallet>()
                        .eq(UserWallet::getId, wallet.getId())
                        .ge(UserWallet::getFrozenBalance, amount)
                        .setSql("frozen_balance = frozen_balance - {0}", amount)
                        .set(UserWallet::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.warn("确认冻结出账失败: userId={}, amount={}", userId, amount);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "确认冻结出账失败");
        }

        // 记录流水
        UserWallet updated = userWalletMapper.selectById(wallet.getId());
        BigDecimal newBalance = updated != null && updated.getBalance() != null
                ? updated.getBalance() : BigDecimal.ZERO;

        UserWalletRecord record = new UserWalletRecord()
                .setId(IdUtils.generateOrderedId())
                .setUserId(userId)
                .setChangeType(5) // 提现成功
                .setAmount(amount.negate())
                .setBalanceAfter(newBalance)
                .setRelatedId(relatedId)
                .setDescription(description)
                .setCreateTime(LocalDateTime.now())
                .setUpdateTime(LocalDateTime.now());
        userWalletRecordMapper.insert(record);

        log.info("确认冻结出账(提现成功): userId={}, amount={}", userId, amount);
    }

    /**
     * BUG-1修复: 原子扣减钱包余额（退款回收已入账资金）。
     * 单条 CAS UPDATE: balance = balance - amount WHERE user_id=? AND balance >= amount，
     * 余额不足/钱包不存在时不产生任何写入；扣减成功才写负向流水。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deductBalance(String userId, BigDecimal amount, int changeType, String relatedId, String description) {
        if (userId == null || userId.isEmpty()) {
            return false;
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "扣减金额必须大于0");
        }
        UserWallet wallet = userWalletMapper.selectOne(
                new LambdaQueryWrapper<UserWallet>()
                        .eq(UserWallet::getUserId, userId), false);
        if (wallet == null) {
            log.warn("钱包扣减失败(钱包不存在): userId={}, amount={}", userId, amount);
            return false;
        }
        int affected = userWalletMapper.update(null,
                new LambdaUpdateWrapper<UserWallet>()
                        .eq(UserWallet::getId, wallet.getId())
                        .ge(UserWallet::getBalance, amount)
                        .setSql("balance = balance - {0}", amount)
                        .set(UserWallet::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.warn("钱包扣减失败(余额不足CAS未命中): userId={}, amount={}, balance={}",
                    userId, amount, wallet.getBalance());
            return false;
        }
        UserWallet updated = userWalletMapper.selectById(wallet.getId());
        BigDecimal newBalance = updated != null && updated.getBalance() != null
                ? updated.getBalance() : BigDecimal.ZERO;

        userWalletRecordMapper.insert(new UserWalletRecord()
                .setId(IdUtils.generateOrderedId())
                .setUserId(userId)
                .setChangeType(changeType) // 7=退款扣回
                .setAmount(amount.negate())
                .setBalanceAfter(newBalance)
                .setRelatedId(relatedId)
                .setDescription(description)
                .setCreateTime(LocalDateTime.now())
                .setUpdateTime(LocalDateTime.now()));
        log.info("钱包扣减成功: userId={}, amount={}, changeType={}, balance={}", userId, amount, changeType, newBalance);
        return true;
    }
}
