package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.BlockRecord;
import com.feige.service.domain.content.mapper.BlockRecordMapper;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Slf4j
@Service
public class BlockRecordServiceImpl extends ServiceImpl<BlockRecordMapper, BlockRecord> implements BlockRecordService {

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean toggleBlock(String userId, String targetId) {
        // Bug修复: 不允许拉黑自己
        if (userId.equals(targetId)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "不能拉黑自己");
        }
        // Bug修复: 使用 getOne(wrapper, false) 避免多条记录时抛异常
        BlockRecord existing = getOne(new LambdaQueryWrapper<BlockRecord>()
                .eq(BlockRecord::getUserId, userId)
                .eq(BlockRecord::getTargetId, targetId), false);

        if (existing != null) {
            // 已拉黑，取消拉黑 — 使用removeById确保只删一条
            removeById(existing.getId());
            log.info("取消拉黑: userId={}, targetId={}", userId, targetId);
            return false;
        } else {
            // 拉黑 — 修复并发竞态: 捕获唯一约束冲突，视为已拉黑
            BlockRecord record = new BlockRecord();
            record.setId(IdUtils.generateId());
            record.setUserId(userId);
            record.setTargetId(targetId);
            record.setTargetState(1);
            record.setCreateTime(LocalDateTime.now());
            record.setUpdateTime(LocalDateTime.now());
            try {
                save(record);
                log.info("拉黑用户: userId={}, targetId={}", userId, targetId);
                return true;
            } catch (DuplicateKeyException e) {
                // 并发场景: 另一个请求已先完成拉黑，幂等返回true
                log.info("并发拉黑去重: userId={}, targetId={}", userId, targetId);
                return true;
            }
        }
    }

    @Override
    public boolean isBlocked(String userId, String targetId) {
        return count(new LambdaQueryWrapper<BlockRecord>()
                .eq(BlockRecord::getUserId, userId)
                .eq(BlockRecord::getTargetId, targetId)) > 0;
    }
}
