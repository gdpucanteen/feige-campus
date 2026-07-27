package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.social.entity.ScoreRecord;
import com.feige.service.domain.social.mapper.ScoreRecordMapper;
import com.feige.service.domain.social.service.ScoreRecordService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class ScoreRecordServiceImpl extends ServiceImpl<ScoreRecordMapper, ScoreRecord> implements ScoreRecordService {

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addScore(String userId, int actionType, String relatedId, int changeNum) {
        ScoreRecord latest = getOne(new LambdaQueryWrapper<ScoreRecord>()
                .eq(ScoreRecord::getUserId, userId)
                .orderByDesc(ScoreRecord::getCreateTime)
                .last("LIMIT 1 FOR UPDATE"), false);
        // Bug#90修复: getNewScore()可能为null，防止自动拆箱NPE
        int currentScore = latest != null && latest.getNewScore() != null ? latest.getNewScore() : 0;
        int newScore = currentScore + changeNum;
        if (newScore < 0) {
            newScore = 0;
        }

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
        LambdaQueryWrapper<ScoreRecord> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ScoreRecord::getUserId, userId)
               .orderByDesc(ScoreRecord::getCreateTime);
        ScoreRecord latest = getOne(wrapper, false);
        // Bug#90修复: getNewScore()可能为null，防止自动拆箱NPE
        return latest != null && latest.getNewScore() != null ? latest.getNewScore() : 0;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void redeemScore(String userId, int points, String description) {
        if (points <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "兑换积分必须大于0");
        }

        ScoreRecord latest = getOne(new LambdaQueryWrapper<ScoreRecord>()
                .eq(ScoreRecord::getUserId, userId)
                .orderByDesc(ScoreRecord::getCreateTime)
                .last("LIMIT 1 FOR UPDATE"), false);
        // Bug#90修复: getNewScore()可能为null，防止自动拆箱NPE
        int currentScore = latest != null && latest.getNewScore() != null ? latest.getNewScore() : 0;
        if (currentScore < points) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "积分不足，当前积分: " + currentScore);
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
}
