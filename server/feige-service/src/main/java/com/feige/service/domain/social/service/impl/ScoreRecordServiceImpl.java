package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.event.ScoreRedeemEvent;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class ScoreRecordServiceImpl extends ServiceImpl<ScoreRecordMapper, ScoreRecord> implements ScoreRecordService {

    private final UserService userService;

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

        int newScore = currentScore + actualChangeNum;
        if (newScore < 0) {
            newScore = 0;
        }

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
            LocalDate today = LocalDate.now();
            wrapper.ge(ScoreRecord::getCreateTime, today.atStartOfDay())
                   .lt(ScoreRecord::getCreateTime, today.plusDays(1).atStartOfDay());
            return count(wrapper) > 0;
        } else if (TARGET_IDEMPOTENT_TYPES.contains(actionType) && relatedId != null) {
            // 同目标幂等
            wrapper.eq(ScoreRecord::getRelatedId, relatedId);
            return count(wrapper) > 0;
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
    @Transactional(rollbackFor = Exception.class)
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

    /**
     * ARCH-006: 监听积分兑换事件 — 由 ExchangeService 发布
     * 使用 AFTER_COMMIT 确保兑换事务提交后才扣减积分，避免回滚导致积分已扣但兑换未成功
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(rollbackFor = Exception.class)
    public void handleScoreRedeemEvent(ScoreRedeemEvent event) {
        log.info("收到积分兑换事件: userId={}, points={}, reason={}, sourceType={}",
                event.getUserId(), event.getPoints(), event.getReason(), event.getSourceType());
        redeemScore(event.getUserId(), event.getPoints(), event.getReason());
    }
}
