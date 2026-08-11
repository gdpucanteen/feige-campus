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
import com.feige.service.domain.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class ScoreRecordServiceImpl extends ServiceImpl<ScoreRecordMapper, ScoreRecord> implements ScoreRecordService {

    private final UserMapper userMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addScore(String userId, int actionType, String relatedId, int changeNum) {
        // INFRA-009修复: 移除 FOR UPDATE 悲观锁，改用 User 表原子更新 + 乐观读
        // 1. 读取用户当前积分（无锁读，可能略有偏差，但 User 表原子更新保证最终一致性）
        User user = userMapper.selectById(userId);
        int currentScore = user != null ? user.getScores() : 0;

        // 2. 原子更新 User.scores（SET scores = scores + ?）
        // SVC-010修复: 同步更新 User 表的 scores 字段
        if (user != null) {
            int affected = userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .eq(User::getUserId, userId)
                    .setSql("scores = scores + {0}", changeNum));
            if (affected == 0) {
                log.warn("积分更新User表失败(用户不存在?): userId={}, changeNum={}", userId, changeNum);
            }
        }

        // 3. 计算新积分（基于读取时的值 + 变更量）
        int newScore = currentScore + changeNum;
        if (newScore < 0) {
            newScore = 0;
        }

        // 4. 记录积分流水（ScoreRecord 作为审计日志）
        ScoreRecord record = new ScoreRecord();
        record.setUserId(userId);
        record.setActionType(actionType);
        record.setRelatedId(relatedId);
        record.setChangeNum(changeNum);
        record.setNewScore(newScore);
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        save(record);
        log.info("score: userId={}, action={}, change={}, newScore={}", userId, actionType, changeNum, newScore);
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
        User user = userMapper.selectById(userId);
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
        User user = userMapper.selectById(userId);
        int currentScore = user != null ? user.getScores() : 0;
        if (currentScore < points) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "积分不足，当前积分: " + currentScore);
        }

        // SVC-010修复: 原子扣减 User.scores，使用 CAS 防止并发超额兑换
        int affected = userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getUserId, userId)
                .ge(User::getScores, points)
                .setSql("scores = scores - {0}", points));
        if (affected == 0) {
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
