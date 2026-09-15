package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.social.entity.ScoreRecord;
import com.feige.service.domain.social.mapper.ScoreRecordMapper;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.core.RedisTemplate;

@Slf4j
@Service
@RequiredArgsConstructor
public class ScoreRecordServiceImpl extends ServiceImpl<ScoreRecordMapper, ScoreRecord> implements ScoreRecordService {

    private final UserService userService;
    private final RedisTemplate<String, String> redisTemplate;

    /**
     * T4.5: 积分规则表 — 事件类型 → 分值映射
     * 规则表中的事件由服务端按固定分值计分，忽略调用方传入的 changeNum。
     * 不在规则表中的事件类型（如 6=签到由活动配置决定、8=支付返积分由订单决定）
     * 允许调用方传入分值，但必须 >0。
     */
    private static final Map<Integer, Integer> SCORE_RULES = Map.of(
            1, 10,   // 发帖
            2, 5,    // 评论
            3, 2,    // 被赞
            4, 1,    // 每日活跃
            5, 3,    // 被关注
            9, 20    // 邀请新用户
    );

    /** T4.5: 需要逐日幂等的事件类型（同一天只计一次） */
    private static final java.util.Set<Integer> DAILY_IDEMPOTENT_TYPES = java.util.Set.of(4, 6);

    /** T4.5: 需要按目标幂等的事件类型（同目标只计一次） */
    private static final java.util.Set<Integer> TARGET_IDEMPOTENT_TYPES = java.util.Set.of(1, 3, 5, 9);

    /** V8-R1修复(A-3): actionType=10 退款积分冲销（与发放侧 8=支付返积分 对偶） */
    private static final int ACTION_TYPE_REFUND_CLAWBACK = 10;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addScore(String userId, int actionType, String relatedId, int changeNum) {
        // T4.5: 积分变动值由服务端规则表决定，客户端传值仅对不在规则表中的事件生效
        int actualChangeNum;
        if (SCORE_RULES.containsKey(actionType)) {
            actualChangeNum = SCORE_RULES.get(actionType);
        } else {
            // 非规则事件（如 8=支付返积分）允许调用方传入分值，但必须 >0
            if (changeNum <= 0) {
                log.warn("积分变动值无效，忽略: userId={}, actionType={}, changeNum={}", userId, actionType, changeNum);
                return;
            }
            actualChangeNum = changeNum;
        }

        // T4.5: 幂等校验 — 同事件同日/同目标不重复计分
        // SVC-SCORE-01修复: 使用 Redis 分布式锁防止并发幂等绕过
        String lockKey = "score:lock:" + userId + ":" + actionType + ":" + (relatedId != null ? relatedId : LocalDate.now().toString());
        // Bug #202修复: 锁TTL从5秒增至30秒，防止DB操作耗时超过锁过期时间导致并发幂等绕过
        Boolean locked = redisTemplate.opsForValue().setIfAbsent(lockKey, "1", Duration.ofSeconds(30));
        if (Boolean.FALSE.equals(locked)) {
            log.info("积分并发记账被拦截(分布式锁): userId={}, actionType={}, relatedId={}", userId, actionType, relatedId);
            return;
        }
        try {
            if (isDuplicateScore(userId, actionType, relatedId)) {
                log.info("积分重复计分被拦截(幂等): userId={}, actionType={}, relatedId={}", userId, actionType, relatedId);
                return;
            }

            // 读取用户当前积分
            User user = userService.getById(userId);
            if (user == null) {
                log.warn("积分记账失败: 用户不存在, userId={}, actionType={}", userId, actionType);
                return;
            }
            int currentScore = user.getScores();

            // 原子更新 User.scores
            boolean updated = userService.update(new LambdaUpdateWrapper<User>()
                    .eq(User::getUserId, userId)
                    .setSql("scores = scores + {0}", actualChangeNum));
            if (!updated) {
                log.warn("积分更新User表失败(用户不存在?): userId={}, changeNum={}", userId, actualChangeNum);
            }

            // Bug #201修复: newScore从DB重新查询原子更新后的值，避免并发加分时流水记录不准确
            User updatedUser = userService.getById(userId);
            int newScore = updatedUser != null ? updatedUser.getScores() : Math.max(0, currentScore + actualChangeNum);

            // 记录积分流水
            ScoreRecord record = new ScoreRecord();
            record.setUserId(userId);
            record.setActionType(actionType);
            record.setRelatedId(relatedId);
            record.setChangeNum(actualChangeNum);
            record.setNewScore(newScore);
            record.setCreateTime(LocalDateTime.now());
            record.setUpdateTime(LocalDateTime.now());
            save(record);
            log.info("score: userId={}, action={}, change={}, newScore={}", userId, actionType, actualChangeNum, newScore);
        } finally {
            // SVC-SCORE-01修复: 释放分布式锁
            // BUG-9修复: 锁的释放移到事务提交/回滚之后执行 — addScore为@Transactional，
            // 流水save在方法返回后才提交，原finally先删锁，窗口内另一相同事件线程可成功获取锁
            // 并通过isDuplicateScore检查(首个事务尚未提交查不到流水)导致重复计分
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        redisTemplate.delete(lockKey);
                    }
                });
            } else {
                redisTemplate.delete(lockKey);
            }
        }
    }

    /**
     * T4.5: 幂等检查
     * - 逐日事件（签到/活跃）：同用户同事件同日不重复
     * - 目标事件（发帖/被赞/被关注/邀请）：同用户同事件同目标不重复
     */
    private boolean isDuplicateScore(String userId, int actionType, String relatedId) {
        LambdaQueryWrapper<ScoreRecord> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ScoreRecord::getUserId, userId)
               .eq(ScoreRecord::getActionType, actionType);

        if (DAILY_IDEMPOTENT_TYPES.contains(actionType)) {
            // 同日幂等
            // BUG-10修复: 使用Asia/Shanghai时区 — 与ClockInServiceImpl.hasClockedToday保持一致，
            // 系统默认时区为UTC等非东八区时"同日"边界与业务日错位8小时，边界时段会重复计分或漏计
            LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
            wrapper.ge(ScoreRecord::getCreateTime, today.atStartOfDay())
                   .lt(ScoreRecord::getCreateTime, today.plusDays(1).atStartOfDay());
            return count(wrapper) > 0;
        } else if (TARGET_IDEMPOTENT_TYPES.contains(actionType) && relatedId != null) {
            // 同目标幂等
            wrapper.eq(ScoreRecord::getRelatedId, relatedId);
            return count(wrapper) > 0;
        } else if (actionType == 2) {
            // Bug #203修复: 评论(actionType=2)按relatedId(帖子ID+评论)幂等
            if (relatedId != null) {
                wrapper.eq(ScoreRecord::getRelatedId, relatedId);
                return count(wrapper) > 0;
            }
        } else if (actionType == 7 || actionType == 8) {
            // Bug #203修复: 兑换(7)和支付返积分(8)按relatedId(订单号)幂等
            if (relatedId != null) {
                wrapper.eq(ScoreRecord::getRelatedId, relatedId);
                return count(wrapper) > 0;
            }
        }
        return false;
    }

    @Override
    public Page<ScoreRecord> pageScoreRecords(int page, int pageSize, String userId) {
        LambdaQueryWrapper<ScoreRecord> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ScoreRecord::getUserId, userId)
               .orderByDesc(ScoreRecord::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    public Page<ScoreRecord> pageAllRecords(int page, int pageSize, String userId, Integer actionType, Integer schoolId) {
        LambdaQueryWrapper<ScoreRecord> wrapper = new LambdaQueryWrapper<>();
        if (userId != null && !userId.isBlank()) {
            wrapper.eq(ScoreRecord::getUserId, userId);
        }
        if (actionType != null && actionType >= 0) {
            wrapper.eq(ScoreRecord::getActionType, actionType);
        }
        // 租户过滤: bbs_score_record 无 school_id，经 User 表解析该校用户集合
        if (schoolId != null && schoolId > 0) {
            List<String> schoolUserIds = userService.list(new LambdaQueryWrapper<User>()
                            .select(User::getUserId)
                            .eq(User::getSchoolId, schoolId))
                    .stream()
                    .map(User::getUserId)
                    .toList();
            if (schoolUserIds.isEmpty()) {
                // 该校无用户，直接返回空页，避免无租户约束的全量查询
                return new Page<>(page, pageSize, 0);
            }
            wrapper.in(ScoreRecord::getUserId, schoolUserIds);
        }
        wrapper.orderByDesc(ScoreRecord::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    public int getUserScore(String userId) {
        // SVC-010修复: 优先从 User 表读取 scores 字段（权威数据源）
        User user = userService.getById(userId);
        if (user != null) {
            return user.getScores();
        }
        // 降级: 从 ScoreRecord 读取
        LambdaQueryWrapper<ScoreRecord> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ScoreRecord::getUserId, userId)
               .orderByDesc(ScoreRecord::getCreateTime);
        ScoreRecord latest = getOne(wrapper, false);
        return latest != null && latest.getNewScore() != null ? latest.getNewScore() : 0;
    }

    @Override
    // SVC-EXCHANGE-01修复: 明确事务传播级别为 REQUIRED，确保库存与积分在同一事务内一致
    @Transactional(propagation = Propagation.REQUIRED, rollbackFor = Exception.class)
    public void redeemScore(String userId, int points, String description) {
        if (points <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "兑换积分必须大于0");
        }

        // INFRA-009修复: 从 User 表读取当前积分，不再 FOR UPDATE
        User user = userService.getById(userId);
        int currentScore = user != null ? user.getScores() : 0;
        if (currentScore < points) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "积分不足，当前积分: " + currentScore);
        }

        // SVC-010修复: 原子扣减 User.scores，使用 CAS 防止并发超额兑换
        boolean updated = userService.update(new LambdaUpdateWrapper<User>()
                .eq(User::getUserId, userId)
                .ge(User::getScores, points)
                .setSql("scores = scores - {0}", points));
        if (!updated) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "积分不足（并发兑换冲突）");
        }

        int newScore = currentScore - points;
        ScoreRecord record = new ScoreRecord();
        record.setUserId(userId);
        record.setActionType(7);
        record.setRelatedId(description);
        record.setChangeNum(-points);
        record.setNewScore(newScore);
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        save(record);
        log.info("积分兑换: userId={}, points={}, newScore={}", userId, points, newScore);
    }

    // P1修复: handleScoreRedeemEvent 已删除 — ExchangeServiceImpl 已改为同步事务内直接调用 redeemScore，
    // 不再通过 AFTER_COMMIT 事件异步扣减积分（异步失败无补偿、可能导致双重扣减）。

    /**
     * V8-R1修复(dim-offensive A-3, P1): 退款积分冲销。
     * <ul>
     *   <li>幂等: relatedId=退款流水号，已存在 actionType=10 冲销流水时直接返回 true（回调重投/并发重放安全）；</li>
     *   <li>CAS: UPDATE user SET scores = scores - points WHERE userId=? AND scores &gt;= points，
     *       余额不足时 affected=0 → 返回 false，<b>不清零、不记负账</b>，由调用方落人工补偿台账；</li>
     *   <li>不抛异常策略: 任何基础设施异常仅记日志返回 false，绝不阻断退款回调主流程
     *       （渠道退款已受理，积分冲销失败属可补偿的次要资金面）。</li>
     * </ul>
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRED, rollbackFor = Exception.class)
    public boolean clawbackScore(String userId, int points, String refundFlowNo) {
        if (points <= 0) {
            log.warn("退款积分冲销参数无效(跳过): userId={}, points={}, refundFlowNo={}", userId, points, refundFlowNo);
            return true; // 无可冲销项按成功处理，不让调用方误落补偿
        }
        try {
            // 流水粒度幂等守卫: 同一退款流水只冲销一次
            long existed = count(new LambdaQueryWrapper<ScoreRecord>()
                    .eq(ScoreRecord::getUserId, userId)
                    .eq(ScoreRecord::getActionType, ACTION_TYPE_REFUND_CLAWBACK)
                    .eq(ScoreRecord::getRelatedId, refundFlowNo));
            if (existed > 0) {
                log.info("退款积分冲销幂等命中(该退款流水已冲销): userId={}, refundFlowNo={}", userId, refundFlowNo);
                return true;
            }

            // SVC-010同款 CAS: 余额不足不动账（积分不清零、不记负）
            boolean updated = userService.update(new LambdaUpdateWrapper<User>()
                    .eq(User::getUserId, userId)
                    .ge(User::getScores, points)
                    .setSql("scores = scores - {0}", points));
            if (!updated) {
                log.warn("退款积分冲销失败(积分余额不足，积分保留待人工补偿): userId={}, points={}, refundFlowNo={}",
                        userId, points, refundFlowNo);
                return false;
            }

            // Bug #201同款: 冲销后重读权威余额记录流水
            User updatedUser = userService.getById(userId);
            int newScore = updatedUser != null ? updatedUser.getScores() : 0;
            ScoreRecord record = new ScoreRecord();
            record.setUserId(userId);
            record.setActionType(ACTION_TYPE_REFUND_CLAWBACK);
            record.setRelatedId(refundFlowNo);
            record.setChangeNum(-points);
            record.setNewScore(newScore);
            record.setCreateTime(LocalDateTime.now());
            record.setUpdateTime(LocalDateTime.now());
            save(record);
            log.info("退款积分冲销成功: userId={}, points={}, newScore={}, refundFlowNo={}",
                    userId, points, newScore, refundFlowNo);
            return true;
        } catch (Exception e) {
            // 绝不向退款回调主流程抛异常 — 失败由调用方落人工补偿
            log.error("退款积分冲销异常(需人工补偿): userId={}, points={}, refundFlowNo={}, err={}",
                    userId, points, refundFlowNo, e.getMessage(), e);
            return false;
        }
    }
}
