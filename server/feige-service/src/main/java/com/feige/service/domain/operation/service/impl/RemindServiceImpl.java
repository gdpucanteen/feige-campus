package com.feige.service.domain.operation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.operation.entity.Remind;
import com.feige.service.domain.operation.mapper.RemindMapper;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.common.utils.IdUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 通知/提醒服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RemindServiceImpl extends ServiceImpl<RemindMapper, Remind> implements RemindService {

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void createRemind(Remind remind) {
        remind.setId(IdUtils.generateId());
        remind.setState(0); // 未读
        remind.setCreateTime(LocalDateTime.now());
        remind.setUpdateTime(LocalDateTime.now());
        save(remind);
    }

    @Override
    public Page<Remind> pageReminds(int page, int pageSize, String userId) {
        LambdaQueryWrapper<Remind> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Remind::getUserId, userId)
               .orderByDesc(Remind::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markAsRead(String remindId, String userId) {
        Remind remind = getById(remindId);
        if (remind == null) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.NOT_FOUND, "通知不存在");
        }
        if (!java.util.Objects.equals(remind.getUserId(), userId)) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.FORBIDDEN, "无权操作此通知");
        }
        remind.setState(1); // 已读
        remind.setReadTime(LocalDateTime.now());
        remind.setUpdateTime(LocalDateTime.now());
        // 修复Bug#51: 使用CAS原子UPDATE防止并发重复标记已读
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Remind>()
                .eq(Remind::getId, remindId)
                .eq(Remind::getState, 0)
                .set(Remind::getState, 1)
                .set(Remind::getReadTime, LocalDateTime.now())
                .set(Remind::getUpdateTime, LocalDateTime.now()));
    }

    @Override
    public int getUnreadCount(String userId) {
        LambdaQueryWrapper<Remind> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Remind::getUserId, userId)
               .eq(Remind::getState, 0);
        return Math.toIntExact(count(wrapper));
    }
}
