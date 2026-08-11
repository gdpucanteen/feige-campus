package com.feige.service.domain.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.SecurityUtils;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.user.entity.Focus;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.FocusMapper;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.FocusService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 关注关系服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FocusServiceImpl extends ServiceImpl<FocusMapper, Focus> implements FocusService {

    private final UserMapper userMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void follow(String uid, String tid) {
        if (!StringUtils.hasText(uid) || !StringUtils.hasText(tid)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户ID不能为空");
        }
        if (uid.equals(tid)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能关注自己");
        }

        // 检查目标用户是否存在
        User target = userMapper.selectById(tid);
        if (target == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }

        // S6修复: 先做快速检查（幂等），再依赖DB唯一约束防并发竞态
        if (isFollowing(uid, tid)) {
            return; // 幂等：已关注直接返回
        }

        try {
            Focus focus = new Focus();
            focus.setId(IdUtils.generateId());
            focus.setUid(uid);
            focus.setTid(tid);
            focus.setCreateTime(LocalDateTime.now());
            focus.setUpdateTime(LocalDateTime.now());
            save(focus);
            log.info("用户关注成功: uid={}, tid={}", uid, tid);
        } catch (DuplicateKeyException e) {
            // S6修复: 并发场景下唯一约束兜底，重复关注视为成功（幂等）
            log.info("并发关注去重: uid={}, tid={}", uid, tid);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unfollow(String uid, String tid) {
        if (!StringUtils.hasText(uid) || !StringUtils.hasText(tid)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户ID不能为空");
        }
        // INFRA-007修复: 校验uid为当前登录用户，防止越权取关
        String currentUserId = SecurityUtils.getCurrentUserId();
        if (currentUserId != null && !currentUserId.equals(uid)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权代替其他用户取消关注");
        }

        boolean removed = remove(new LambdaQueryWrapper<Focus>()
                .eq(Focus::getUid, uid)
                .eq(Focus::getTid, tid));
        if (removed) {
            log.info("用户取关成功: uid={}, tid={}", uid, tid);
        }
    }

    @Override
    public boolean isFollowing(String uid, String tid) {
        return count(new LambdaQueryWrapper<Focus>()
                .eq(Focus::getUid, uid)
                .eq(Focus::getTid, tid)) > 0;
    }

    @Override
    public Page<User> getFollowingList(String uid, int page, int pageSize) {
        // 先查关注记录
        Page<Focus> focusPage = page(new Page<>(page, pageSize),
                new LambdaQueryWrapper<Focus>()
                        .eq(Focus::getUid, uid)
                        .orderByDesc(Focus::getCreateTime));

        // 根据tid批量查询用户信息
        Page<User> result = new Page<>(page, pageSize, focusPage.getTotal());
        List<String> targetIds = focusPage.getRecords().stream()
                .map(Focus::getTid)
                .collect(Collectors.toList());

        if (!targetIds.isEmpty()) {
            List<User> users = userMapper.selectBatchIds(targetIds);
            // 修复Bug#63: 保持与关注记录相同的顺序，selectBatchIds不保证顺序
            java.util.Map<String, User> userMap = users.stream()
                    .collect(java.util.stream.Collectors.toMap(User::getUserId, u -> u, (a, b) -> a));
            List<User> orderedUsers = targetIds.stream()
                    .map(id -> userMap.get(id))
                    .filter(java.util.Objects::nonNull)
                    .collect(Collectors.toList());
            // 清除敏感信息
            orderedUsers.forEach(u -> {
                u.setPassword(null);
                u.setPhone(null);
                u.setIdCardUrl(null);
            });
            result.setRecords(orderedUsers);
        }
        return result;
    }

    @Override
    public Page<User> getFollowerList(String tid, int page, int pageSize) {
        Page<Focus> focusPage = page(new Page<>(page, pageSize),
                new LambdaQueryWrapper<Focus>()
                        .eq(Focus::getTid, tid)
                        .orderByDesc(Focus::getCreateTime));

        Page<User> result = new Page<>(page, pageSize, focusPage.getTotal());
        List<String> followerIds = focusPage.getRecords().stream()
                .map(Focus::getUid)
                .collect(Collectors.toList());

        if (!followerIds.isEmpty()) {
            List<User> users = userMapper.selectBatchIds(followerIds);
            // 修复Bug#64: 保持与关注记录相同的顺序
            java.util.Map<String, User> userMap = users.stream()
                    .collect(java.util.stream.Collectors.toMap(User::getUserId, u -> u, (a, b) -> a));
            List<User> orderedUsers = followerIds.stream()
                    .map(id -> userMap.get(id))
                    .filter(java.util.Objects::nonNull)
                    .collect(Collectors.toList());
            orderedUsers.forEach(u -> {
                u.setPassword(null);
                u.setPhone(null);
                u.setIdCardUrl(null);
            });
            result.setRecords(orderedUsers);
        }
        return result;
    }

    @Override
    public long getFollowingCount(String uid) {
        return count(new LambdaQueryWrapper<Focus>().eq(Focus::getUid, uid));
    }

    @Override
    public long getFollowerCount(String tid) {
        return count(new LambdaQueryWrapper<Focus>().eq(Focus::getTid, tid));
    }
}
