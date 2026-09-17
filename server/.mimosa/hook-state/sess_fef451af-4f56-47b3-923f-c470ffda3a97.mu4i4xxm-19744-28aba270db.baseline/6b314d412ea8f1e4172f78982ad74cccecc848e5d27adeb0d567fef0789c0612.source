package com.feige.service.domain.operation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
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
        remind.setId(IdUtils.generateOrderedId());
        remind.setState(0); // 未读
        remind.setCreateTime(LocalDateTime.now());
        remind.setUpdateTime(LocalDateTime.now());
        save(remind);
    }

    @Override
    public Page<Remind> pageReminds(int page, int pageSize, String userId) {
        // R07-BUG-8修复: 登录态分页接口 pageSize 夹紧，防超大 pageSize 放大查询
        page = Math.max(page, 1);
        pageSize = clampPageSize(pageSize);
        LambdaQueryWrapper<Remind> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Remind::getUserId, userId)
               .orderByDesc(Remind::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markAsRead(String remindId, String userId) {
        // INFRA-042: 移除冗余 getById 查询，CAS 更新条件中直接校验 userId
        // CAS 条件: id + userId + state=0 → 原子更新，同时完成权限校验和幂等处理
        boolean updated = update(new LambdaUpdateWrapper<Remind>()
                .eq(Remind::getId, remindId)
                .eq(Remind::getUserId, userId)
                .eq(Remind::getState, 0)
                .set(Remind::getState, 1)
                .set(Remind::getReadTime, LocalDateTime.now())
                .set(Remind::getUpdateTime, LocalDateTime.now()));
        if (!updated) {
            // CAS 更新0行: 通知不存在、无权操作、或已是已读状态 — 幂等处理，静默返回
            log.debug("标记已读CAS未命中，可能已读或不存在: remindId={}, userId={}", remindId, userId);
        }
    }

    @Override
    public int getUnreadCount(String userId) {
        LambdaQueryWrapper<Remind> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Remind::getUserId, userId)
               .eq(Remind::getState, 0);
        // BUG-P2-38修复: count()返回long，直接toIntExact在超大数量时溢出
        // 改用Math.min限制上限，防止ArithmeticException
        long unreadCount = count(wrapper);
        return (int) Math.min(unreadCount, Integer.MAX_VALUE);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markAllAsRead(String userId) {
        update(new LambdaUpdateWrapper<Remind>()
                .eq(Remind::getUserId, userId)
                .eq(Remind::getState, 0)
                .set(Remind::getState, 1)
                .set(Remind::getReadTime, LocalDateTime.now())
                .set(Remind::getUpdateTime, LocalDateTime.now()));
    }

    @Override
    public Page<Remind> pageRemindsByType(int type, int page, int pageSize, String userId) {
        // R07-BUG-8修复: 同 pageReminds，分页参数夹紧
        page = Math.max(page, 1);
        pageSize = clampPageSize(pageSize);
        LambdaQueryWrapper<Remind> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Remind::getUserId, userId)
               .eq(Remind::getType, type)
               .orderByDesc(Remind::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    /** R07-BUG-8修复: pageSize 统一上限 */
    private static int clampPageSize(int pageSize) {
        if (pageSize > 100) return 100;
        return Math.max(pageSize, 1);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteRemind(String remindId, String userId) {
        // AA2: 删除通知（校验归属权）
        remove(new LambdaQueryWrapper<Remind>()
                .eq(Remind::getId, remindId)
                .eq(Remind::getUserId, userId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void batchDeleteReminds(java.util.List<String> remindIds, String userId) {
        // AA2: 批量删除通知
        if (remindIds == null || remindIds.isEmpty()) return;
        remove(new LambdaQueryWrapper<Remind>()
                .in(Remind::getId, remindIds)
                .eq(Remind::getUserId, userId));
    }
}
