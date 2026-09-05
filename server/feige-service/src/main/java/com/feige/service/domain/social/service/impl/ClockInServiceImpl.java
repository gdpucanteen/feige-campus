package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.event.PaymentCompletedEvent;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.social.entity.ClockInActivity;
import com.feige.service.domain.social.entity.ClockInRecord;
import com.feige.service.domain.social.mapper.ClockInActivityMapper;
import com.feige.service.domain.social.mapper.ClockInRecordMapper;
import com.feige.service.domain.social.service.ClockInService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.util.*;

/**
 * 打卡功能服务实现
 *
 * 打卡支付本地化:
 * 原系统使用 cloud.cloudPay.unifiedOrder + payClockInSuccess 回调
 * 新系统使用 PaymentService.paymentByMiniApp + handlePaySuccess 本地化处理
 *
 * orderType = "CLOCK_IN" 用于 PaymentService.fulfillBusinessOrder 中区分
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClockInServiceImpl implements ClockInService {

    // BUG-P2-37: 静态ObjectMapper用于重试队列JSON解析，避免每次创建新实例
    private static final com.fasterxml.jackson.databind.ObjectMapper RETRY_OBJECT_MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private final ClockInActivityMapper clockInActivityMapper;
    private final ClockInRecordMapper clockInRecordMapper;
    private final PaymentService paymentService;
    private final WalletService walletService;
    // BUG-P2-37: 引入Redis用于奖励发放失败重试队列
    private final StringRedisTemplate redisTemplate;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ClockInActivity createActivity(ClockInActivity activity, String creatorId) {
        if (!StringUtils.hasText(activity.getActivityName())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "活动名称不能为空");
        }
        if (activity.getFee() == null || activity.getFee().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "费用不能为负");
        }
        activity.setId(IdUtils.generateOrderedId());
        activity.setCreatorId(creatorId);
        activity.setState(1); // 进行中
        activity.setCreateTime(LocalDateTime.now());
        activity.setUpdateTime(LocalDateTime.now());
        clockInActivityMapper.insert(activity);
        log.info("打卡活动创建: id={}, name={}, creator={}", activity.getId(), activity.getActivityName(), creatorId);
        return activity;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ClockInActivity updateActivity(String activityId, ClockInActivity update) {
        ClockInActivity existing = getActivityDetail(activityId);
        if (update.getActivityName() != null) existing.setActivityName(update.getActivityName());
        if (update.getFee() != null) existing.setFee(update.getFee());
        if (update.getTotalDays() != null) existing.setTotalDays(update.getTotalDays());
        if (update.getRewardAmount() != null) existing.setRewardAmount(update.getRewardAmount());
        if (update.getState() != null) existing.setState(update.getState());
        existing.setUpdateTime(LocalDateTime.now());
        clockInActivityMapper.updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteActivity(String activityId) {
        return clockInActivityMapper.deleteById(activityId) > 0;
    }

    @Override
    public List<ClockInActivity> getActivityList(Integer schoolId) {
        return clockInActivityMapper.selectList(
                new LambdaQueryWrapper<ClockInActivity>()
                        .eq(ClockInActivity::getSchoolId, schoolId)
                        .eq(ClockInActivity::getState, 1)
                        .orderByDesc(ClockInActivity::getCreateTime));
    }

    @Override
    public ClockInActivity getActivityDetail(String activityId) {
        ClockInActivity activity = clockInActivityMapper.selectById(activityId);
        if (activity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "打卡活动不存在");
        }
        return activity;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> payClockIn(String userId, String activityId, String appId) {
        ClockInActivity activity = getActivityDetail(activityId);

        // 检查今日是否已打卡
        if (hasClockedToday(userId, activityId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "今日已打卡");
        }

        // 获取用户已打卡天数
        long clockedDays = clockInRecordMapper.selectCount(
                new LambdaQueryWrapper<ClockInRecord>()
                        .eq(ClockInRecord::getUserId, userId)
                        .eq(ClockInRecord::getActivityId, activityId)
                        .eq(ClockInRecord::getState, 1));
        int dayIndex = (int) clockedDays + 1;

        // 检查是否已完成全部打卡
        if (activity.getTotalDays() != null && dayIndex > activity.getTotalDays()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已完成全部打卡天数");
        }

        // 创建打卡记录(待支付状态)
        // SVC-014修复: 并发请求可能计算相同dayIndex，DuplicateKeyException时优雅重试而非报错
        String orderNum = "clockIn_" + IdUtils.generateOrderedId();
        ClockInRecord record = new ClockInRecord();
        record.setId(IdUtils.generateOrderedId());
        record.setUserId(userId);
        record.setActivityId(activityId);
        record.setSchoolId(activity.getSchoolId());
        record.setClockDate(LocalDateTime.now());
        record.setDayIndex(dayIndex);
        record.setPayOrderNum(orderNum);
        record.setState(0); // 待支付
        record.setRewardStatus(0); // 修复Bug#18: 奖励未发放
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        int maxRetry = 3;
        for (int attempt = 0; attempt < maxRetry; attempt++) {
            try {
                clockInRecordMapper.insert(record);
                break;
            } catch (org.springframework.dao.DuplicateKeyException e) {
                if (attempt == maxRetry - 1) {
                    // 重试次数用尽，说明今日确实已打卡
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "今日已打卡");
                }
                // 重新计算dayIndex并重试
                clockedDays = clockInRecordMapper.selectCount(
                        new LambdaQueryWrapper<ClockInRecord>()
                                .eq(ClockInRecord::getUserId, userId)
                                .eq(ClockInRecord::getActivityId, activityId)
                                .in(ClockInRecord::getState, 0, 1));
                dayIndex = (int) clockedDays + 1;
                if (activity.getTotalDays() != null && dayIndex > activity.getTotalDays()) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已完成全部打卡天数");
                }
                record.setDayIndex(dayIndex);
                log.info("打卡dayIndex并发重试: userId={}, attempt={}, newDayIndex={}", userId, attempt + 1, dayIndex);
            }
        }

        Map<String, Object> result = new HashMap<>();

        // 如果费用为0，直接确认打卡(免费打卡)
        if (activity.getFee() == null || activity.getFee().compareTo(BigDecimal.ZERO) == 0) {
            confirmClockIn(userId, activityId, orderNum);
            result.put("needPay", false);
            result.put("message", "免费打卡成功");
            result.put("dayIndex", dayIndex);
            return result;
        }

        // 调用 PaymentService 创建微信支付订单
        // orderType = "CLOCK_IN" 用于 PaymentServiceImpl.fulfillBusinessOrder 中识别
        PaymentService.PaymentResult payResult = paymentService.paymentByMiniApp(
                appId, userId, activity.getFee(),
                orderNum, "打卡支付: " + activity.getActivityName() + " 第" + dayIndex + "天",
                "CLOCK_IN");

        result.put("needPay", true);
        result.put("payInfo", payResult);
        result.put("dayIndex", dayIndex);
        result.put("orderNum", orderNum);
        log.info("打卡支付订单创建: userId={}, activityId={}, orderNum={}, dayIndex={}",
                userId, activityId, orderNum, dayIndex);
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmClockIn(String userId, String activityId, String payOrderNum) {
        ClockInRecord record = clockInRecordMapper.selectOne(
                new LambdaQueryWrapper<ClockInRecord>()
                        .eq(ClockInRecord::getPayOrderNum, payOrderNum));
        if (record != null && (!Objects.equals(record.getUserId(), userId)
                || !Objects.equals(record.getActivityId(), activityId))) {
            log.warn("clock-in ownership validation failed: payOrderNum={}", payOrderNum);
            throw new BusinessException(ErrorCode.FORBIDDEN, "支付订单与打卡记录归属不一致");
        }
        if (record == null) {
            log.warn("打卡确认失败: 记录不存在 payOrderNum={}", payOrderNum);
            return;
        }

        // 幂等: 已确认则跳过
        if (record.getState() != null && record.getState() >= 1) {
            log.info("打卡记录已确认，跳过: payOrderNum={}", payOrderNum);
            return;
        }

        // CAS原子更新: state 0→1 防止并发
        int affected = clockInRecordMapper.update(null,
                new LambdaUpdateWrapper<ClockInRecord>()
                        .eq(ClockInRecord::getId, record.getId())
                        .eq(ClockInRecord::getState, 0)
                        .set(ClockInRecord::getState, 1)
                        .set(ClockInRecord::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.warn("打卡确认CAS失败(可能已被处理): payOrderNum={}", payOrderNum);
            return;
        }

        log.info("打卡确认成功: userId={}, activityId={}, dayIndex={}",
                userId, activityId, record.getDayIndex());

        // 检查是否完成全部打卡 → 发放奖励
        ClockInActivity activity = getActivityDetail(activityId);
        if (activity.getTotalDays() != null && activity.getRewardAmount() != null
                && activity.getRewardAmount().compareTo(BigDecimal.ZERO) > 0) {
            long clockedCount = clockInRecordMapper.selectCount(
                    new LambdaQueryWrapper<ClockInRecord>()
                            .eq(ClockInRecord::getUserId, userId)
                            .eq(ClockInRecord::getActivityId, activityId)
                            .eq(ClockInRecord::getState, 1));
            if (clockedCount >= activity.getTotalDays()) {
                // 全部打卡完成 → 发放奖励到钱包
                // 修复Bug#18: 使用CAS防止奖励重复发放（仅当rewardStatus=0时才发放）
                try {
                    int rewardAffected = clockInRecordMapper.update(null,
                            new LambdaUpdateWrapper<ClockInRecord>()
                                    .eq(ClockInRecord::getId, record.getId())
                                    .eq(ClockInRecord::getState, 1)
                                    .eq(ClockInRecord::getRewardStatus, 0)
                                    .set(ClockInRecord::getRewardStatus, 1));
                    if (rewardAffected > 0) {
                        walletService.addBalanceInternal(userId, activity.getRewardAmount(),
                                "打卡活动奖励: " + activity.getActivityName(), "CLOCK_IN_REWARD");
                        log.info("打卡奖励发放: userId={}, amount={}, activityId={}",
                                userId, activity.getRewardAmount(), activityId);
                    } else {
                        log.info("打卡奖励已发放过，跳过: userId={}, activityId={}", userId, activityId);
                    }
                } catch (Exception e) {
                    // BUG-P2-37修复: 奖励发放失败不再仅记录日志，将失败记录写入Redis队列定时重试
                    log.error("打卡奖励发放失败(已入重试队列): userId={}, activityId={}, amount={}, err={}",
                            userId, activityId, activity.getRewardAmount(), e.getMessage(), e);
                    try {
                        // 将失败记录推入Redis队列，定时任务每10分钟重试
                        String failRecord = String.format(
                                "{\"recordId\":\"%s\",\"userId\":\"%s\",\"activityId\":\"%s\",\"amount\":%s,\"time\":\"%s\",\"error\":\"%s\"}",
                                record.getId(), userId, activityId, activity.getRewardAmount().toPlainString(),
                                LocalDateTime.now().toString(),
                                e.getMessage() != null ? e.getMessage().replace("\"", "'") : "unknown");
                        redisTemplate.opsForList().leftPush("clock_in_reward_fail", failRecord);
                    } catch (Exception redisEx) {
                        log.error("打卡奖励失败记录入Redis也失败(需人工补发): userId={}, activityId={}, err={}",
                                userId, activityId, redisEx.getMessage());
                    }
                }
            }
        }
    }

    @Override
    public List<ClockInRecord> getMyRecords(String userId, String activityId) {
        return clockInRecordMapper.selectList(
                new LambdaQueryWrapper<ClockInRecord>()
                        .eq(ClockInRecord::getUserId, userId)
                        .eq(ClockInRecord::getActivityId, activityId)
                        .orderByAsc(ClockInRecord::getDayIndex));
    }

    @Override
    public Map<String, Object> getAllRecords(String activityId, int page, int pageSize) {
        Page<ClockInRecord> pageResult = clockInRecordMapper.selectPage(
                new Page<>(page, pageSize),
                new LambdaQueryWrapper<ClockInRecord>()
                        .eq(ClockInRecord::getActivityId, activityId)
                        .eq(ClockInRecord::getState, 1)
                        .orderByDesc(ClockInRecord::getClockDate));
        Map<String, Object> result = new HashMap<>();
        result.put("records", pageResult.getRecords());
        result.put("total", pageResult.getTotal());
        result.put("pages", pageResult.getPages());
        return result;
    }

    @Override
    public boolean hasClockedToday(String userId, String activityId) {
        // 历史问题修复: 使用Asia/Shanghai时区，与SignServiceImpl保持一致
        java.time.ZoneId shanghaiZone = java.time.ZoneId.of("Asia/Shanghai");
        LocalDateTime startOfDay = LocalDate.now(shanghaiZone).atStartOfDay();
        LocalDateTime endOfDay = startOfDay.plusDays(1);
        long count = clockInRecordMapper.selectCount(
                new LambdaQueryWrapper<ClockInRecord>()
                        .eq(ClockInRecord::getUserId, userId)
                        .eq(ClockInRecord::getActivityId, activityId)
                        // Bug修复: 同时检查state=0(待支付)和state=1(已确认)
                        // 原仅检查state=1，用户创建了待支付记录但未付款时可重复创建
                        .in(ClockInRecord::getState, 0, 1)
                        .ge(ClockInRecord::getClockDate, startOfDay)
                        .lt(ClockInRecord::getClockDate, endOfDay));
        return count > 0;
    }

    @Override
    public ClockInRecord getRecordByPayOrderNum(String payOrderNum) {
        return clockInRecordMapper.selectOne(
                new LambdaQueryWrapper<ClockInRecord>()
                        .eq(ClockInRecord::getPayOrderNum, payOrderNum));
    }

    /**
     * SVC-020修复: 定时清理超过30分钟未支付的打卡记录
     * 防止待支付(state=0)记录长期占用dayIndex导致用户无法重新打卡
     */
    @Override
    @Scheduled(fixedDelay = 300000) // 每5分钟执行一次
    @Transactional(rollbackFor = Exception.class)
    public int cancelExpiredPendingRecords() {
        LocalDateTime expireTime = LocalDateTime.now().minusMinutes(30);
        // 查询超时的待支付记录
        List<ClockInRecord> expiredRecords = clockInRecordMapper.selectList(
                new LambdaQueryWrapper<ClockInRecord>()
                        .eq(ClockInRecord::getState, 0)
                        .lt(ClockInRecord::getCreateTime, expireTime));
        if (expiredRecords.isEmpty()) {
            return 0;
        }
        // 逻辑删除: 将state改为-1(已取消)
        for (ClockInRecord record : expiredRecords) {
            clockInRecordMapper.update(null,
                    new LambdaUpdateWrapper<ClockInRecord>()
                            .eq(ClockInRecord::getId, record.getId())
                            .eq(ClockInRecord::getState, 0)
                            .set(ClockInRecord::getState, -1)
                            .set(ClockInRecord::getUpdateTime, LocalDateTime.now()));
        }
        log.info("清理超时待支付打卡记录: count={}", expiredRecords.size());
        return expiredRecords.size();
    }

    /**
     * 协调点2: 监听支付完成事件 — 由 PaymentServiceImpl 发布
     * 当 orderType=CLOCK_IN 时自动完成打卡确认
     * 使用 AFTER_COMMIT 确保支付事务提交后才执行
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void handlePaymentCompleted(PaymentCompletedEvent event) {
        if (!"CLOCK_IN".equals(event.getOrderType())) {
            return;
        }
        log.info("收到打卡支付完成事件: orderNum={}, userId={}", event.getOrderNum(), event.getUserId());
        // 通过支付订单号查找打卡记录
        ClockInRecord record = getRecordByPayOrderNum(event.getOrderNum());
        if (record == null) {
            log.warn("打卡支付事件处理: 未找到对应记录 orderNum={}", event.getOrderNum());
            return;
        }
        // 自动确认打卡
        confirmClockIn(record.getUserId(), record.getActivityId(), event.getOrderNum());
    }

    /**
     * BUG-P2-37修复: 定时重试打卡奖励发放失败的记录
     * 每10分钟从Redis队列消费失败记录，重新尝试发放奖励
     */
    @Scheduled(fixedDelay = 600000) // 10分钟
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void retryFailedRewardRecords() {
        String failRecord;
        int retryCount = 0;
        int successCount = 0;
        while ((failRecord = redisTemplate.opsForList().rightPop("clock_in_reward_fail")) != null) {
            retryCount++;
            try {
                // 简单解析JSON — 使用静态ObjectMapper避免重复创建
                com.fasterxml.jackson.databind.JsonNode node =
                        RETRY_OBJECT_MAPPER.readTree(failRecord);
                String recordId = node.path("recordId").asText("");
                String userId = node.path("userId").asText("");
                String activityId = node.path("activityId").asText("");
                BigDecimal amount = new BigDecimal(node.path("amount").asText("0"));

                // 检查是否已补发（幂等）
                ClockInRecord clockRecord = clockInRecordMapper.selectById(recordId);
                if (clockRecord == null || clockRecord.getRewardStatus() == null
                        || clockRecord.getRewardStatus() >= 2) {
                    // 记录不存在或已补发，跳过
                    continue;
                }

                // 重新发放奖励
                walletService.addBalanceInternal(userId, amount,
                        "打卡活动奖励(重试补发): " + activityId, "CLOCK_IN_REWARD_RETRY");
                // 标记为已补发
                clockInRecordMapper.update(null,
                        new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ClockInRecord>()
                                .eq(ClockInRecord::getId, recordId)
                                .eq(ClockInRecord::getRewardStatus, 1)
                                .set(ClockInRecord::getRewardStatus, 2));
                successCount++;
                log.info("打卡奖励重试补发成功: userId={}, activityId={}, amount={}", userId, activityId, amount);
            } catch (Exception e) {
                log.error("打卡奖励重试失败: record={}, err={}", failRecord, e.getMessage(), e);
                // 重试仍失败，重新推入队列（限制重试次数可后续优化）
                try {
                    redisTemplate.opsForList().leftPush("clock_in_reward_fail", failRecord);
                } catch (Exception redisEx) {
                    log.error("打卡奖励重试记录推回Redis失败，数据可能丢失: record={}, err={}", failRecord, redisEx.getMessage());
                }
                // 避免无限循环
                if (retryCount > 50) break;
            }
        }
        if (retryCount > 0) {
            log.info("打卡奖励重试任务完成: 尝试 {} 条, 成功 {} 条", retryCount, successCount);
        }
    }
}
