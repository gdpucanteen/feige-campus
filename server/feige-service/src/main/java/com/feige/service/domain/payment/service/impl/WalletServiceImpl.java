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
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.config.WeChatPayConfig;
import com.feige.common.utils.IdUtils;
import com.feige.common.enums.PayState;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

/**
 * 钱包Service实现 — 骑手余额/提现管理
 *
 * P1-T1.4: 提现改为两阶段（冻结→微信转账→确认/解冻），调用微信商家转账APIBPI
 * P1-T1.5: addBalanceInternal 改为写入用户通用钱包，不再寄生骑手表
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WalletServiceImpl implements WalletService {

    private final ErrandRiderService errandRiderService;
    private final RiderBalanceRecordService riderBalanceRecordService;
    private final UserWalletService userWalletService;
    private final WeChatPayConfig weChatPayConfig;
    private final PayRecordMapper payRecordMapper;
    private final UserService userService;
    private final StringRedisTemplate redisTemplate;

    @Value("${wechat.miniapp.appid:}")
    private String miniAppAppId;

    /** T1.4: 单日提现限额 — 默认 5000 元 */
    private static final BigDecimal DAILY_WITHDRAW_LIMIT = new BigDecimal("5000");
    private static final String DAILY_WITHDRAW_KEY_PREFIX = "withdraw:daily:";

    // ==================== 骑手余额（骑手接单收入专用） ====================

    @Override
    public BigDecimal getBalance(String userId) {
        ErrandRider rider = errandRiderService.getRiderByUserId(userId);
        if (rider == null) return BigDecimal.ZERO;
        return rider.getBalance() != null ? rider.getBalance() : BigDecimal.ZERO;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addIncome(String userId, String orderId, BigDecimal amount, String description) {
        // Bug #231: amount 正数校验
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "收入金额必须大于0");
        }
        ErrandRider rider = errandRiderService.getRiderByUserId(userId);
        if (rider == null) throw new BusinessException(ErrorCode.NOT_FOUND, "骑手信息不存在");

        int affected = errandRiderService.getBaseMapper().update(null, new LambdaUpdateWrapper<ErrandRider>()
                .eq(ErrandRider::getId, rider.getId())
                .setSql("balance = balance + {0}", amount)
                .setSql("total_income = total_income + {0}", amount)
                .setSql("total_orders = total_orders + 1")
                .set(ErrandRider::getUpdateTime, LocalDateTime.now()));

        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "余额更新失败");
        }

        ErrandRider updatedRider = errandRiderService.getRiderByUserId(userId);
        BigDecimal newBalance = updatedRider != null && updatedRider.getBalance() != null
                ? updatedRider.getBalance() : BigDecimal.ZERO;

        RiderBalanceRecord record = new RiderBalanceRecord();
        record.setId(IdUtils.generateOrderedId());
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

    // ==================== 提现（P1-T1.4: 两阶段+微信转账API） ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RiderBalanceRecord withdraw(String userId, BigDecimal amount, String description) {
        // 金额校验
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "提现金额必须大于0");
        }
        // 单笔限额
        if (amount.compareTo(new BigDecimal("10000")) > 0) {
            throw new BusinessException(ErrorCode.WITHDRAW_LIMIT, "单次提现金额不能超过10000元");
        }

        // T1.4: 单日提现限额风控 — P1修复: 使用Redis Lua脚本原子检查+累加，消除check-then-act竞态
        // Validate eligibility before reserving daily quota. Rejected requests must
        // never consume a user's withdrawal limit in Redis.
        ErrandRider prevalidatedRider = errandRiderService.getRiderByUserId(userId);
        if (prevalidatedRider == null) throw new BusinessException(ErrorCode.NOT_FOUND, "rider not found");
        if (prevalidatedRider.getAuditState() == null || prevalidatedRider.getAuditState() != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "rider is not approved");
        }
        if (prevalidatedRider.getIsBanned() != null && prevalidatedRider.getIsBanned() == 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "rider is banned");
        }
        if (prevalidatedRider.getBalance() == null || prevalidatedRider.getBalance().compareTo(amount) < 0) {
            throw new BusinessException(ErrorCode.INSUFFICIENT_BALANCE, "insufficient balance");
        }

        String dailyKey = DAILY_WITHDRAW_KEY_PREFIX + java.time.LocalDate.now() + ":" + userId;
        // P1修复: 金额以"分"存整数，避免浮点精度风险
        long amountFen = amount.multiply(new BigDecimal("100")).setScale(0, RoundingMode.HALF_UP).longValueExact();
        long limitFen = DAILY_WITHDRAW_LIMIT.multiply(new BigDecimal("100")).setScale(0, RoundingMode.HALF_UP).longValueExact();
        // Lua脚本: 原子检查+累加，如果超限返回-1
        String luaScript =
            "local current = redis.call('GET', KEYS[1]) " +
            "local total = current and tonumber(current) or 0 " +
            "if total + tonumber(ARGV[1]) > tonumber(ARGV[2]) then return -1 end " +
            "redis.call('INCRBY', KEYS[1], tonumber(ARGV[1])) " +
            "redis.call('EXPIRE', KEYS[1], tonumber(ARGV[3])) " +
            "return total + tonumber(ARGV[1])";
        Long result = redisTemplate.execute(new org.springframework.data.redis.core.script.DefaultRedisScript<>(luaScript, Long.class),
                java.util.Collections.singletonList(dailyKey),
                String.valueOf(amountFen), String.valueOf(limitFen), "172800");
        registerWithdrawalQuotaCompensation(result, dailyKey, amountFen);
        if (result == null) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "鎻愮幇闄愰鏈嶅姟涓嶅彲鐢紝璇风◢鍚庨噸璇?");
        }
        if (result == -1) {
            throw new BusinessException(ErrorCode.WITHDRAW_LIMIT,
                    "今日累计提现金额已超过限额(" + DAILY_WITHDRAW_LIMIT + "元)");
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
            throw new BusinessException(ErrorCode.INSUFFICIENT_BALANCE, "余额不足");
        }

        // === 阶段1: 冻结余额（CAS原子扣减 + 记录提现单） ===
        String outDetailNo = "WD_" + IdUtils.generateOrderedId();
        String outBatchNo = "BATCH_" + outDetailNo;
        int updated = errandRiderService.getBaseMapper().update(null, new LambdaUpdateWrapper<ErrandRider>()
                .eq(ErrandRider::getId, rider.getId())
                .ge(ErrandRider::getBalance, amount)
                .setSql("balance = balance - {0}", amount)
                .set(ErrandRider::getUpdateTime, LocalDateTime.now()));
        if (updated == 0) {
            throw new BusinessException(ErrorCode.INSUFFICIENT_BALANCE, "余额不足（并发扣款失败）");
        }

        // 创建提现记录（PayRecord，状态=退款中/提现中）
        PayRecord transferRecord = new PayRecord()
                .setUserId(userId)
                .setOrderNum(outDetailNo)
                .setAmount(amount)
                .setPayType("WECHAT_TRANSFER")
                .setPayState(PayState.REFUNDING.getCode()) // 退款中=提现处理中
                .setOrderType("WITHDRAW")
                .setRefundNum(outDetailNo)
                .setTransferBatchNum(outBatchNo)
                .setCreateTime(LocalDateTime.now())
                .setUpdateTime(LocalDateTime.now());
        payRecordMapper.insert(transferRecord);

        // 记录骑手流水
        ErrandRider updatedRider = errandRiderService.getRiderByUserId(userId);
        BigDecimal newBalance = updatedRider != null && updatedRider.getBalance() != null
                ? updatedRider.getBalance() : BigDecimal.ZERO;

        RiderBalanceRecord record = new RiderBalanceRecord();
        record.setId(IdUtils.generateOrderedId());
        record.setRiderId(rider.getId());
        record.setUserId(userId);
        record.setChangeType(2); // 提现
        record.setAmount(amount.negate());
        record.setBalanceAfter(newBalance);
        record.setDescription(description != null ? description : "骑手提现(处理中)");
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        riderBalanceRecordService.save(record);

        log.info("骑手提现阶段1(冻结)完成: userId={}, amount={}, outDetailNo={}", userId, amount, outDetailNo);

        // === 阶段2: 调用微信商家转账API ===
        try {
            callWeChatTransfer(userId, outBatchNo, outDetailNo, amount, rider);
            // 转账成功: 确认冻结出账
            int confirmAffected = payRecordMapper.update(null,
                    new LambdaUpdateWrapper<PayRecord>()
                            .eq(PayRecord::getOrderNum, outDetailNo)
                            .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
                            .set(PayRecord::getPayState, PayState.TRANSFERRED.getCode())
                            .set(PayRecord::getUpdateTime, LocalDateTime.now()));
            if (confirmAffected > 0) {
                log.info("骑手提现成功(转账完成): userId={}, amount={}, outDetailNo={}", userId, amount, outDetailNo);
                // T1.4: Redis 单日累计提现金额已在Lua脚本中原子累加（以分为单位），此处无需再操作
            }
        } catch (Exception e) {
            log.error("微信转账失败，独立事务解冻余额: userId={}, amount={}, outDetailNo={}, err={}",
                    userId, amount, outDetailNo, e.getMessage(), e);
            // SEC-M01修复: 回滚逻辑通过独立事务执行（REQUIRES_NEW），避免回滚失败导致余额永久冻结
            ((WalletServiceImpl) org.springframework.aop.framework.AopContext.currentProxy())
                    .rollbackWithdraw(rider.getId(), outDetailNo, amount, dailyKey, amountFen);
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "提现失败: " + e.getMessage());
        }

        return record;
    }

    private void registerWithdrawalQuotaCompensation(Long reservationResult, String dailyKey, long amountFen) {
        if (reservationResult == null || reservationResult < 0
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        redisTemplate.opsForValue().decrement(dailyKey, amountFen);
                    } catch (Exception ex) {
                        log.error("failed to compensate daily withdrawal quota: key={}, amountFen={}",
                                dailyKey, amountFen, ex);
                    }
                }
            }
        });
    }

    /**
     * SEC-M01修复: 提现回滚逻辑 — 使用独立事务（REQUIRES_NEW）
     *
     * 问题: 原回滚逻辑在主事务中执行，如果回滚操作本身失败，
     *       事务回滚后余额冻结仍存在，导致用户余额永久冻结。
     *
     * 修复: 将回滚逻辑提取为独立事务方法，即使主事务回滚，
     *       回滚操作也能独立提交，确保余额解冻。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void rollbackWithdraw(String riderId, String outDetailNo, BigDecimal amount, String dailyKey, long amountFen) {
        // 1. 解冻余额
        int restoreAffected = errandRiderService.getBaseMapper().update(null, new LambdaUpdateWrapper<ErrandRider>()
                .eq(ErrandRider::getId, riderId)
                .setSql("balance = balance + {0}", amount)
                .set(ErrandRider::getUpdateTime, LocalDateTime.now()));
        if (restoreAffected == 0) {
            log.error("SEC-M01回滚: 余额解冻失败! riderId={}, amount={}", riderId, amount);
        }

        // 2. 更新提现记录状态为失败
        payRecordMapper.update(null,
                new LambdaUpdateWrapper<PayRecord>()
                        .eq(PayRecord::getOrderNum, outDetailNo)
                        .eq(PayRecord::getPayState, PayState.REFUNDING.getCode())
                        .set(PayRecord::getPayState, PayState.PAID.getCode())
                        .set(PayRecord::getUpdateTime, LocalDateTime.now()));

        // Bug #228: 回滚 Redis 中的单日累计提现金额 — 使用 Lua 脚本防止负数
        try {
            String rollbackScript =
                "local current = redis.call('GET', KEYS[1]) " +
                "local total = current and tonumber(current) or 0 " +
                "local newVal = math.max(0, total - tonumber(ARGV[1])) " +
                "redis.call('SET', KEYS[1], tostring(newVal)) " +
                "return newVal";
            redisTemplate.execute(new org.springframework.data.redis.core.script.DefaultRedisScript<>(rollbackScript, Long.class),
                    java.util.Collections.singletonList(dailyKey),
                    String.valueOf(amountFen));
        } catch (Exception e) {
            log.error("SEC-M01回滚: Redis累计金额回滚失败, dailyKey={}", dailyKey, e);
        }

        log.info("SEC-M01回滚完成: riderId={}, amount={}, outDetailNo={}", riderId, amount, outDetailNo);
    }

    /**
     * P1-T1.4: 调用微信商家转账API
     * 使用 wechatpay-java SDK 的 TransferBatchService 发起转账到零钱
     */
    private void callWeChatTransfer(String userId, String outBatchNo, String outDetailNo, BigDecimal amount, ErrandRider rider) throws Exception {
        com.wechat.pay.java.core.Config config = weChatPayConfig.getSdkConfig();
        if (config == null) {
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "微信支付未配置，无法发起转账");
        }

        // 金额转分
        long totalFen = amount.multiply(new BigDecimal("100")).setScale(0, RoundingMode.HALF_UP).longValueExact();
        if (totalFen <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "转账金额必须大于0");
        }

        try {
            // 使用 SDK 的 TransferBatchService 发起商家转账
            com.wechat.pay.java.service.transferbatch.TransferBatchService transferService =
                    new com.wechat.pay.java.service.transferbatch.TransferBatchService.Builder().config(config).build();

            com.wechat.pay.java.service.transferbatch.model.InitiateBatchTransferRequest batchRequest =
                    new com.wechat.pay.java.service.transferbatch.model.InitiateBatchTransferRequest();
            batchRequest.setAppid(miniAppAppId);
            batchRequest.setOutBatchNo(outBatchNo);
            batchRequest.setBatchName("骑手提现");
            batchRequest.setBatchRemark("用户提现 " + amount + " 元");
            batchRequest.setTotalAmount(totalFen);
            batchRequest.setTotalNum(1);

            com.wechat.pay.java.service.transferbatch.model.TransferDetailInput detail =
                    new com.wechat.pay.java.service.transferbatch.model.TransferDetailInput();
            detail.setOutDetailNo(outDetailNo);
            detail.setTransferAmount(totalFen);
            detail.setTransferRemark("骑手提现");
            // P1-T1.4修复: 使用用户openId而非userId发起转账
            com.feige.service.domain.user.entity.User user = userService.getPublicUserInfo(userId);
            if (user == null || !StringUtils.hasText(user.getOpenId())) {
                throw new BusinessException(ErrorCode.USER_NOT_FOUND, "用户不存在或未绑定微信");
            }
            detail.setOpenid(user.getOpenId());
            batchRequest.setTransferDetailList(java.util.Collections.singletonList(detail));

            transferService.initiateBatchTransfer(batchRequest);
            log.info("微信转账API调用成功: outBatchNo={}, outDetailNo={}, amount={}", outBatchNo, outDetailNo, amount);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("微信转账API调用失败: outDetailNo={}, err={}", outDetailNo, e.getMessage(), e);
            throw new Exception("微信转账失败: " + e.getMessage(), e);
        }
    }

    // ==================== 余额流水 ====================

    @Override
    public Page<RiderBalanceRecord> pageRecords(int page, int pageSize, String userId) {
        return riderBalanceRecordService.pageByUser(page, pageSize, userId);
    }

    @Override
    public BigDecimal getIncomeTotal(String userId) {
        return riderBalanceRecordService.sumIncomeByUser(userId);
    }

    // ==================== 管理员调整余额 ====================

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

        LambdaUpdateWrapper<ErrandRider> updateWrapper = new LambdaUpdateWrapper<ErrandRider>()
                .eq(ErrandRider::getId, rider.getId())
                .setSql("balance = balance + {0}", amount)
                .set(ErrandRider::getUpdateTime, LocalDateTime.now());
        if (amount.compareTo(BigDecimal.ZERO) < 0) {
            updateWrapper.ge(ErrandRider::getBalance, amount.negate());
        }
        int affected = errandRiderService.getBaseMapper().update(null, updateWrapper);
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "余额更新失败（并发冲突）");
        }

        ErrandRider updatedRider = errandRiderService.getRiderByUserId(userId);
        BigDecimal actualBalance = updatedRider != null && updatedRider.getBalance() != null
                ? updatedRider.getBalance() : newBalance;

        RiderBalanceRecord record = new RiderBalanceRecord();
        record.setId(IdUtils.generateOrderedId());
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

    // ==================== P1-T1.5: 内部余额入账（写入用户通用钱包，不再寄生骑手表） ====================

    /**
     * P1-T1.5 重写: 内部余额入账改为写入用户通用钱包(UserWallet)
     * 替代旧的骑手钱包寄生写法(changeType=5)，非骑手用户也能入账
     *
     * @param source 来源标记，用于决定 changeType:
     *               SYSTEM_PAY_CALLBACK → 充值入账(changeType=1)
     *               SECONDHAND_ESCROW / SECONDHAND_ESCROW_AUTO → 二手放款(changeType=2)
     *               ADMIRE_SETTLE → 赞赏结算(changeType=3)
     *               其他 → 充值入账(changeType=1)
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addBalanceInternal(String userId, BigDecimal amount, String description, String source) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "入账金额必须大于0");
        }

        int changeType = determineChangeType(source);
        String fullDescription = buildDescription(description, source);

        userWalletService.addBalance(userId, amount, changeType, null, fullDescription);
        log.info("用户钱包入账(P1-T1.5): userId={}, amount={}, source={}, changeType={}", userId, amount, source, changeType);
    }

    private int determineChangeType(String source) {
        if (source == null) return 1; // 默认充值
        return switch (source) {
            case "SECONDHAND_ESCROW", "SECONDHAND_ESCROW_AUTO" -> 2; // 二手放款
            case "ADMIRE_SETTLE" -> 3; // 赞赏结算
            default -> 1; // 充值入账
        };
    }

    private String buildDescription(String description, String source) {
        String desc = description != null ? description : "";
        String src = StringUtils.hasText(source) ? source : "UNKNOWN";
        return desc + " (来源: " + src + ")";
    }

    // ==================== P1-T1.4: 骑手余额退回（提现失败专用） ====================

    /**
     * P1-T1.4: 骑手余额退回 — 写入 ErrandRider.balance
     * 专门用于提现回调失败时退回骑手余额（不写 UserWallet）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void restoreRiderBalance(String userId, BigDecimal amount, String description) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "退回金额必须大于0");
        }
        ErrandRider rider = errandRiderService.getRiderByUserId(userId);
        if (rider == null) {
            log.warn("骑手余额退回失败(用户未注册骑手): userId={}, amount={}", userId, amount);
            throw new BusinessException(ErrorCode.NOT_FOUND, "骑手信息不存在");
        }

        int affected = errandRiderService.getBaseMapper().update(null, new LambdaUpdateWrapper<ErrandRider>()
                .eq(ErrandRider::getId, rider.getId())
                .setSql("balance = balance + {0}", amount)
                .set(ErrandRider::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "骑手余额退回失败");
        }

        ErrandRider updatedRider = errandRiderService.getRiderByUserId(userId);
        BigDecimal newBalance = updatedRider != null && updatedRider.getBalance() != null
                ? updatedRider.getBalance() : BigDecimal.ZERO;

        RiderBalanceRecord record = new RiderBalanceRecord();
        record.setId(IdUtils.generateOrderedId());
        record.setRiderId(rider.getId());
        record.setUserId(userId);
        record.setChangeType(6); // 提现失败退回
        record.setAmount(amount);
        record.setBalanceAfter(newBalance);
        record.setDescription(description != null ? description : "提现失败退回余额");
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        riderBalanceRecordService.save(record);

        log.info("骑手余额退回: userId={}, amount={}, balance={}", userId, amount, newBalance);
    }

    // ==================== 收益排行 ====================

    @Override
    public Page<ErrandRider> getProfitRanking(Integer schoolId, int page, int pageSize) {
        Page<ErrandRider> p = new Page<>(page, pageSize);
        LambdaQueryWrapper<ErrandRider> wrapper = new LambdaQueryWrapper<ErrandRider>()
                .eq(ErrandRider::getAuditState, 1)
                .eq(ErrandRider::getIsBanned, 0)
                .gt(ErrandRider::getTotalIncome, 0);
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(ErrandRider::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(ErrandRider::getTotalIncome);
        return errandRiderService.page(p, wrapper);
    }
}
