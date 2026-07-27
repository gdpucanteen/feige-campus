package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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

    private final ClockInActivityMapper clockInActivityMapper;
    private final ClockInRecordMapper clockInRecordMapper;
    private final PaymentService paymentService;
    private final WalletService walletService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ClockInActivity createActivity(ClockInActivity activity, String creatorId) {
        if (!StringUtils.hasText(activity.getActivityName())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "活动名称不能为空");
        }
        if (activity.getFee() == null || activity.getFee().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "费用不能为负");
        }
        activity.setId(IdUtils.generateId());
        activity.setCreatorId(creatorId);
        activity.setState(1); // 进行中
        activity.setCreateTime(LocalDateTime.now());
        activity.setUpdateTime(LocalDateTime.now());
        clockInActivityMapper.insert(activity);
        log.info("打卡活动创建: id={}, name={}, creator={}", activity.getId(), activity.getActivityName(), creatorId);
        return activity;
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
        // 修复Bug#17: 并发请求可能计算相同dayIndex，使用唯一约束或CAS防止重复
        String orderNum = "clockIn_" + IdUtils.generateId();
        ClockInRecord record = new ClockInRecord();
        record.setId(IdUtils.generateId());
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
        // Bug#87修复: 捕获DuplicateKeyException处理并发重复打卡
        try {
            clockInRecordMapper.insert(record);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "今日已打卡(并发请求已被处理)");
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
                    log.error("打卡奖励发放失败(需人工补发): userId={}, activityId={}, amount={}, err={}",
                            userId, activityId, activity.getRewardAmount(), e.getMessage(), e);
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
        LocalDateTime startOfDay = LocalDate.now().atStartOfDay();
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
}
