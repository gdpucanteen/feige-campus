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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Duration;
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
    // BUG-3修复: 事务模板 — 重试补发改为每条记录独立事务，不再与方法级事务共用边界
    private final TransactionTemplate transactionTemplate;

    /**
     * P0-3: 通知生产者 — 打卡奖励到账通知。
     * 字段注入保持既有测试构造方式兼容（ClockIn 相关测试按位置参数 new 本类）。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.mq.MessageProducer messageProducer;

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
        // 审计P1修复: 实体已加 @TableLogic(deleted, V60 补列)，deleteById 自动转为软删——
        // 原物理删除使已付费用户打卡记录/pay_record 失去关联主体且 CLOCK_IN 退款被禁，
        // 形成"钱已收、服务未履约、退款被拒"资损闭环；软删后可恢复可对账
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

        // BUG-15修复: 分布式锁串行化同一用户同一活动的打卡请求
        // 原hasClockedToday为check-then-act，并发请求可全部通过检查并各自推进dayIndex，
        // 同一天内产生多个已确认打卡日，免费打卡活动可在数分钟内凑满totalDays领取奖励
        String clockInLockKey = "clock_in:pay:lock:" + userId + ":" + activityId;
        Boolean locked = redisTemplate.opsForValue().setIfAbsent(clockInLockKey, "1", Duration.ofSeconds(30));
        if (!Boolean.TRUE.equals(locked)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "打卡请求处理中，请勿重复提交");
        }
        try {
            return doPayClockIn(userId, activityId, appId, activity);
        } finally {
            redisTemplate.delete(clockInLockKey);
        }
    }

    /**
     * BUG-15修复: 拆出打卡主体逻辑，在单用户分布式锁内执行
     * (由已持有事务的payClockIn调用，与主事务共用事务边界)
     */
    private Map<String, Object> doPayClockIn(String userId, String activityId, String appId, ClockInActivity activity) {
        // 检查今日是否已打卡
        if (hasClockedToday(userId, activityId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "今日已打卡");
        }

        // BUG-5修复: dayIndex必须跳过被取消(-1)记录占用的唯一键值 — 取全部状态最大day_index与
        // 有效进度(state=0/1记录数)二者的较大值+1，保证既不撞(user_id, activity_id, day_index)唯一键，
        // 又不因取消记录占位而永久跳天
        long activeDays = clockInRecordMapper.selectCount(
                new LambdaQueryWrapper<ClockInRecord>()
                        .eq(ClockInRecord::getUserId, userId)
                        .eq(ClockInRecord::getActivityId, activityId)
                        .in(ClockInRecord::getState, 0, 1));
        int maxUsedDay = getMaxDayIndex(userId, activityId);
        int dayIndex = Math.max(maxUsedDay, (int) activeDays) + 1;

        // 检查是否已完成全部打卡 — 以有效进度为准
        // (原以dayIndex判断，BUG-5修复后dayIndex可能因取消记录占位而大于有效进度，需按activeDays判断)
        if (activity.getTotalDays() != null && activeDays >= activity.getTotalDays()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已完成全部打卡天数");
        }

        // 创建打卡记录(待支付状态)
        // SVC-014修复: 并发请求可能计算相同dayIndex，DuplicateKeyException时优雅重试而非报错
        // BUG-15修复: 冲突不再顺延dayIndex重试 — dayIndex已按全量记录取值，冲突即说明并发请求
        // 已抢先占位(其clock_date为当日)，应直接拒绝，否则同一天内会推进多个打卡日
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
        try {
            clockInRecordMapper.insert(record);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "今日已打卡");
        }

        // BUG-15修复兜底: 插入后校验当日有效记录数(state=0待支付/1已确认)，异常并发下>1则整体回滚
        // (与hasClockedToday一致使用Asia/Shanghai时区)
        java.time.ZoneId shanghaiZone = java.time.ZoneId.of("Asia/Shanghai");
        LocalDateTime startOfToday = LocalDate.now(shanghaiZone).atStartOfDay();
        long todayActiveCount = clockInRecordMapper.selectCount(
                new LambdaQueryWrapper<ClockInRecord>()
                        .eq(ClockInRecord::getUserId, userId)
                        .eq(ClockInRecord::getActivityId, activityId)
                        .in(ClockInRecord::getState, 0, 1)
                        .ge(ClockInRecord::getClockDate, startOfToday)
                        .lt(ClockInRecord::getClockDate, startOfToday.plusDays(1)));
        if (todayActiveCount > 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "今日已打卡");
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

    /**
     * BUG-5修复: 取该用户该活动全部状态(含state=-1已取消)记录的最大day_index，无记录返回0
     * MySQL唯一键无部分索引，state=-1的行同样占用(user_id, activity_id, day_index)唯一键，
     * 计算dayIndex时若忽略-1会持续撞唯一键导致用户被"今日已打卡"永久卡死
     */
    private int getMaxDayIndex(String userId, String activityId) {
        ClockInRecord maxRecord = clockInRecordMapper.selectOne(
                new LambdaQueryWrapper<ClockInRecord>()
                        .select(ClockInRecord::getDayIndex)
                        .eq(ClockInRecord::getUserId, userId)
                        .eq(ClockInRecord::getActivityId, activityId)
                        .orderByDesc(ClockInRecord::getDayIndex)
                        .last("LIMIT 1"));
        return (maxRecord != null && maxRecord.getDayIndex() != null) ? maxRecord.getDayIndex() : 0;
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

        // CAS原子更新: 防止并发
        // BUG-4修复: 允许 -1→1 复活 — 微信prepay订单2小时内有效，用户可能在定时任务取消(state=-1)后才完成支付
        // 本方法仅由免费打卡路径(记录刚创建state=0)与支付成功回调(handlePaymentCompleted)调用，
        // 走到此处即为支付已成功，应复活已取消记录而非丢弃用户已付款的打卡(原仅匹配state=0，
        // 命中-1时仅打warn日志返回，钱已收但打卡永久丢失且无退款路径)
        int affected = clockInRecordMapper.update(null,
                new LambdaUpdateWrapper<ClockInRecord>()
                        .eq(ClockInRecord::getId, record.getId())
                        .in(ClockInRecord::getState, 0, -1)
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
                int rewardAffected = clockInRecordMapper.update(null,
                        new LambdaUpdateWrapper<ClockInRecord>()
                                .eq(ClockInRecord::getId, record.getId())
                                .eq(ClockInRecord::getState, 1)
                                .eq(ClockInRecord::getRewardStatus, 0)
                                .set(ClockInRecord::getRewardStatus, 1));
                if (rewardAffected > 0) {
                    // BUG-2修复: 奖励入账移到主事务提交后独立执行
                    // addBalanceInternal为REQUIRED参与型事务，原在事务内直接调用，其抛异常时会把共享事务
                    // 标记为rollback-only，外层catch吞掉异常后提交时抛UnexpectedRollbackException，
                    // 导致已付款打卡的state/rewardStatus CAS整体回滚丢失，且Redis失败队列已push(非事务)、
                    // 重试任务会为rewardStatus=0的未确认记录凭空补发奖励
                    BigDecimal rewardAmount = activity.getRewardAmount();
                    String rewardRecordId = record.getId();
                    String rewardActivityId = activityId;
                    if (TransactionSynchronizationManager.isSynchronizationActive()) {
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                            @Override
                            public void afterCommit() {
                                grantClockInReward(rewardRecordId, userId, rewardActivityId, rewardAmount);
                            }
                        });
                    } else {
                        grantClockInReward(rewardRecordId, userId, rewardActivityId, rewardAmount);
                    }
                } else {
                    log.info("打卡奖励已发放过，跳过: userId={}, activityId={}", userId, activityId);
                }
            }
        }
    }

    /**
     * BUG-2修复: 在主事务提交后独立发放打卡奖励
     * 入账失败时将失败记录推入Redis队列由 retryFailedRewardRecords 定时补发
     * (补发前会校验 state==1 且 rewardStatus==1，不会为从未确认打卡的记录发钱)
     */
    private void grantClockInReward(String recordId, String userId, String activityId, BigDecimal rewardAmount) {
        try {
            walletService.addBalanceInternal(userId, rewardAmount,
                    "打卡活动奖励: " + activityId, "CLOCK_IN_REWARD");
            log.info("打卡奖励发放: userId={}, amount={}, activityId={}", userId, rewardAmount, activityId);
            // P0-3: 奖励到账通知（资金类走 PAYMENT 类型 → Remind 落库 + WS 推送；失败不影响主流程）
            sendRewardArrivalNotification(userId, activityId, rewardAmount);
        } catch (Exception e) {
            log.error("打卡奖励发放失败(已入重试队列): userId={}, activityId={}, amount={}, err={}",
                    userId, activityId, rewardAmount, e.getMessage(), e);
            pushRewardRetryRecord(recordId, userId, activityId, rewardAmount, e.getMessage());
        }
    }

    /**
     * P0-3: 打卡奖励到账通知 — 走既有 MQ 通知管线，失败仅告警
     */
    private void sendRewardArrivalNotification(String userId, String activityId, BigDecimal rewardAmount) {
        if (messageProducer == null || !StringUtils.hasText(userId)) {
            return;
        }
        try {
            messageProducer.sendNotification(com.feige.service.mq.NotificationMessage.builder()
                    .type(com.feige.service.mq.NotificationMessage.NotificationType.PAYMENT)
                    .toUserId(userId)
                    .title("打卡奖励已到账")
                    .content("您的打卡奖励 " + rewardAmount.toPlainString() + " 元已到账钱包（活动: " + activityId + "）")
                    .bizId(activityId)
                    .build());
        } catch (Exception e) {
            log.warn("打卡奖励到账通知发送失败: userId={}, activityId={}, err={}", userId, activityId, e.getMessage());
        }
    }

    /**
     * 将奖励发放失败记录推入Redis重试队列(非事务资源，推送失败仅记录日志需人工补发)
     */
    private void pushRewardRetryRecord(String recordId, String userId, String activityId,
                                       BigDecimal rewardAmount, String errorMsg) {
        try {
            String failRecord = String.format(
                    "{\"recordId\":\"%s\",\"userId\":\"%s\",\"activityId\":\"%s\",\"amount\":%s,\"time\":\"%s\",\"error\":\"%s\"}",
                    recordId, userId, activityId, rewardAmount.toPlainString(),
                    LocalDateTime.now().toString(),
                    errorMsg != null ? errorMsg.replace("\"", "'") : "unknown");
            redisTemplate.opsForList().leftPush("clock_in_reward_fail", failRecord);
        } catch (Exception redisEx) {
            log.error("打卡奖励失败记录入Redis也失败(需人工补发): userId={}, activityId={}, err={}",
                    userId, activityId, redisEx.getMessage());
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
     * BUG-3修复: 去掉方法级@Transactional，改为每条记录独立事务(事务模板)——
     * 先CAS rewardStatus 1→2 抢占发放权，CAS成功后同一事务内入账，入账失败整体回滚并推回队列。
     * 原"单事务批量消费 + 先发钱后标记"顺序在任一条异常时会使共享事务rollback-only，
     * 提交抛UnexpectedRollbackException导致整批DB变更回滚，而Redis rightPop不可回滚——
     * 已补发记录钱未入账且已从队列消失(永久丢款)，失败记录回到队列后还会重复入账
     */
    @Scheduled(fixedDelay = 600000) // 10分钟
    @Override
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

                // BUG-2修复: 补发前必须校验打卡已确认(state==1)且奖励处于待补发(rewardStatus==1)
                // 原仅校验rewardStatus>=2，主事务回滚后rewardStatus为0的从未确认记录会被凭空补发
                ClockInRecord clockRecord = clockInRecordMapper.selectById(recordId);
                if (clockRecord == null || clockRecord.getState() == null || clockRecord.getState() != 1
                        || clockRecord.getRewardStatus() == null || clockRecord.getRewardStatus() != 1) {
                    // 记录不存在、未确认打卡或奖励不在待补发状态，跳过
                    continue;
                }

                // 每条记录独立事务: 先CAS(1→2)抢占发放权，CAS成功后再入账；入账失败整体回滚
                Boolean granted = transactionTemplate.execute(status -> {
                    int claimed = clockInRecordMapper.update(null,
                            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ClockInRecord>()
                                    .eq(ClockInRecord::getId, recordId)
                                    .eq(ClockInRecord::getState, 1)
                                    .eq(ClockInRecord::getRewardStatus, 1)
                                    .set(ClockInRecord::getRewardStatus, 2));
                    if (claimed == 0) {
                        // 已被其他线程抢占/处理，不重复发放
                        return false;
                    }
                    walletService.addBalanceInternal(userId, amount,
                            "打卡活动奖励(重试补发): " + activityId, "CLOCK_IN_REWARD_RETRY");
                    return true;
                });
                if (Boolean.TRUE.equals(granted)) {
                    successCount++;
                    log.info("打卡奖励重试补发成功: userId={}, activityId={}, amount={}", userId, activityId, amount);
                }
            } catch (Exception e) {
                log.error("打卡奖励重试失败: record={}, err={}", failRecord, e.getMessage(), e);
                // 补发事务已整体回滚(rewardStatus回到1)，记录推回队列等待下轮重试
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
