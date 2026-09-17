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
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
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
    private final StringRedisTemplate redisTemplate;
    private final MessageProducer messageProducer; // P0-1: 互动通知接线

    // U2: Redis 缓存 key 前缀
    private static final String FOLLOW_KEY = "feige:follow:";       // uid -> Set(tid)
    private static final String FANS_KEY = "feige:fans:";           // tid -> Set(uid)
    private static final String FOLLOW_COUNT_KEY = "feige:follow:count:";  // uid -> count
    private static final String FANS_COUNT_KEY = "feige:fans:count:";      // tid -> count
    private static final long CACHE_TTL_SECONDS = 3600; // 1小时

    /**
     * BUG-10修复: 关注集合缓存不存在时从 DB 回填完整集合。
     * 原实现只在 follow() 时向缓存 add 单个 tid，TTL 过期后重建的集合只包含新关注对象，
     * 历史关注关系会被 isFollowing 误报为"未关注"。
     * 无关注记录时不创建空集合，保持"key 不存在 → 走 DB"的语义。
     */
    private void ensureFollowingCache(String uid) {
        String key = FOLLOW_KEY + uid;
        if (Boolean.TRUE.equals(redisTemplate.hasKey(key))) {
            return;
        }
        List<Focus> rows = list(new LambdaQueryWrapper<Focus>().eq(Focus::getUid, uid));
        if (rows.isEmpty()) {
            return;
        }
        List<String> tids = rows.stream().map(Focus::getTid).collect(Collectors.toList());
        redisTemplate.opsForSet().add(key, tids.toArray(new String[0]));
        redisTemplate.expire(key, java.time.Duration.ofSeconds(CACHE_TTL_SECONDS));
    }

    /** BUG-10修复: 粉丝集合缓存不存在时从 DB 回填完整集合（同 ensureFollowingCache） */
    private void ensureFansCache(String tid) {
        String key = FANS_KEY + tid;
        if (Boolean.TRUE.equals(redisTemplate.hasKey(key))) {
            return;
        }
        List<Focus> rows = list(new LambdaQueryWrapper<Focus>().eq(Focus::getTid, tid));
        if (rows.isEmpty()) {
            return;
        }
        List<String> uids = rows.stream().map(Focus::getUid).collect(Collectors.toList());
        redisTemplate.opsForSet().add(key, uids.toArray(new String[0]));
        redisTemplate.expire(key, java.time.Duration.ofSeconds(CACHE_TTL_SECONDS));
    }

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
            focus.setId(IdUtils.generateOrderedId());
            focus.setUid(uid);
            focus.setTid(tid);
            focus.setCreateTime(LocalDateTime.now());
            focus.setUpdateTime(LocalDateTime.now());
            save(focus);
            log.info("用户关注成功: uid={}, tid={}", uid, tid);

            // U2: 更新 Redis 缓存
            try {
                // BUG-10修复: 集合缓存不存在时先从 DB 回填全量，再叠加本次关注，避免"从1重建"
                ensureFollowingCache(uid);
                ensureFansCache(tid);
                redisTemplate.opsForSet().add(FOLLOW_KEY + uid, tid);
                redisTemplate.opsForSet().add(FANS_KEY + tid, uid);
                // BUG-10修复: 计数缓存不存在时以 DB count（本事务内已含新插入行）初始化，
                // 而非 increment 从 0 重建导致关注/粉丝数错报为 1
                if (Boolean.TRUE.equals(redisTemplate.hasKey(FOLLOW_COUNT_KEY + uid))) {
                    redisTemplate.opsForValue().increment(FOLLOW_COUNT_KEY + uid);
                } else {
                    redisTemplate.opsForValue().set(FOLLOW_COUNT_KEY + uid,
                            String.valueOf(count(new LambdaQueryWrapper<Focus>().eq(Focus::getUid, uid))),
                            java.time.Duration.ofSeconds(CACHE_TTL_SECONDS));
                }
                if (Boolean.TRUE.equals(redisTemplate.hasKey(FANS_COUNT_KEY + tid))) {
                    redisTemplate.opsForValue().increment(FANS_COUNT_KEY + tid);
                } else {
                    redisTemplate.opsForValue().set(FANS_COUNT_KEY + tid,
                            String.valueOf(count(new LambdaQueryWrapper<Focus>().eq(Focus::getTid, tid))),
                            java.time.Duration.ofSeconds(CACHE_TTL_SECONDS));
                }
                redisTemplate.expire(FOLLOW_KEY + uid, java.time.Duration.ofSeconds(CACHE_TTL_SECONDS));
                redisTemplate.expire(FANS_KEY + tid, java.time.Duration.ofSeconds(CACHE_TTL_SECONDS));
                redisTemplate.expire(FOLLOW_COUNT_KEY + uid, java.time.Duration.ofSeconds(CACHE_TTL_SECONDS));
                redisTemplate.expire(FANS_COUNT_KEY + tid, java.time.Duration.ofSeconds(CACHE_TTL_SECONDS));
            } catch (Exception e) {
                log.warn("更新关注Redis缓存失败: {}", e.getMessage());
            }
        } catch (DuplicateKeyException e) {
            invalidateCountCaches(uid, tid);
            // S6修复: 并发场景下唯一约束兜底，重复关注视为成功（幂等）
            log.info("并发关注去重: uid={}, tid={}", uid, tid);
        }

        // P0-1: 互动通知接线 — 关注后通知被关注者
        try {
            messageProducer.sendNotification(NotificationMessage.builder()
                    .type(NotificationMessage.NotificationType.FOLLOW)
                    .toUserId(tid)
                    .fromUserId(uid)
                    .title("你有一个新的关注者")
                    .content("用户关注了你")
                    .bizId(uid)
                    .build());
        } catch (Exception e) {
            log.warn("关注通知发送失败: uid={}, tid={}, error={}", uid, tid, e.getMessage());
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

            // U2: 更新 Redis 缓存
            try {
                redisTemplate.opsForSet().remove(FOLLOW_KEY + uid, tid);
                redisTemplate.opsForSet().remove(FANS_KEY + tid, uid);
                decrementCountIfPresent(FOLLOW_COUNT_KEY + uid);
                decrementCountIfPresent(FANS_COUNT_KEY + tid);
            } catch (Exception e) {
                log.warn("更新取关Redis缓存失败: {}", e.getMessage());
            }
        }
    }

    @Override
    public boolean isFollowing(String uid, String tid) {
        // U2: 优先从 Redis 缓存查询
        try {
            String key = FOLLOW_KEY + uid;
            Boolean exists = redisTemplate.hasKey(key);
            if (!Boolean.TRUE.equals(exists)) {
                // BUG-10修复: 缓存不存在时回源 DB 回填完整集合后再查，
                // 避免对"部分集合"（仅含新关注的重建集合）做 SISMEMBER 得到错误结论
                ensureFollowingCache(uid);
                exists = redisTemplate.hasKey(key);
            }
            if (Boolean.TRUE.equals(exists)) {
                return Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(key, tid));
            }
        } catch (Exception e) {
            log.warn("Redis查询关注状态失败: {}", e.getMessage());
        }
        // 回退到 DB 查询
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
            List<User> users = userMapper.selectByIds(targetIds);
            // 修复Bug#63: 保持与关注记录相同的顺序，selectByIds不保证顺序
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
            List<User> users = userMapper.selectByIds(followerIds);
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
        // U2: 优先从 Redis 缓存查询
        try {
            String countStr = redisTemplate.opsForValue().get(FOLLOW_COUNT_KEY + uid);
            if (countStr != null) {
                return Math.max(0L, Long.parseLong(countStr));
            }
        } catch (Exception e) {
            log.warn("Redis查询关注数失败: {}", e.getMessage());
        }
        long dbCount = count(new LambdaQueryWrapper<Focus>().eq(Focus::getUid, uid));
        // BUG-10修复: 回源时以 DB count 初始化计数缓存，防止后续 increment 从 0 重建
        try {
            redisTemplate.opsForValue().set(FOLLOW_COUNT_KEY + uid, String.valueOf(dbCount),
                    java.time.Duration.ofSeconds(CACHE_TTL_SECONDS));
        } catch (Exception e) {
            log.warn("回填关注数缓存失败: {}", e.getMessage());
        }
        return dbCount;
    }

    @Override
    public long getFollowerCount(String tid) {
        // U2: 优先从 Redis 缓存查询
        try {
            String countStr = redisTemplate.opsForValue().get(FANS_COUNT_KEY + tid);
            if (countStr != null) {
                return Math.max(0L, Long.parseLong(countStr));
            }
        } catch (Exception e) {
            log.warn("Redis查询粉丝数失败: {}", e.getMessage());
        }
        long dbCount = count(new LambdaQueryWrapper<Focus>().eq(Focus::getTid, tid));
        // BUG-10修复: 回源时以 DB count 初始化计数缓存，防止后续 increment 从 0 重建
        try {
            redisTemplate.opsForValue().set(FANS_COUNT_KEY + tid, String.valueOf(dbCount),
                    java.time.Duration.ofSeconds(CACHE_TTL_SECONDS));
        } catch (Exception e) {
            log.warn("回填粉丝数缓存失败: {}", e.getMessage());
        }
        return dbCount;
    }

    /**
     * AL2: 批量查询互关状态 — 利用 Redis Set 求交集
     * 返回与当前用户互相关注的 userId 集合
     */
    @Override
    public java.util.Set<String> getMutualFollowIds(String uid) {
        try {
            // BUG-10修复: 求交集前先确保两侧集合为全量（必要时从 DB 回填），避免部分集合失配
            ensureFollowingCache(uid);
            ensureFansCache(uid);
            // Redis SINTER 求交集
            var mutualIds = redisTemplate.opsForSet().intersect(FOLLOW_KEY + uid, FANS_KEY + uid);
            if (mutualIds != null && !mutualIds.isEmpty()) {
                return new java.util.HashSet<>(mutualIds);
            }
        } catch (Exception e) {
            log.warn("Redis查询互关失败，降级DB: {}", e.getMessage());
        }
        // BUG-10修复: 降级分支实现真实 DB 互关查询（我关注的人中，对方也关注我）；
        // 原实现直接返回空集合，任一 key 过期即失配
        List<Focus> following = list(new LambdaQueryWrapper<Focus>().eq(Focus::getUid, uid));
        if (following.isEmpty()) {
            return new java.util.HashSet<>();
        }
        List<String> tids = following.stream().map(Focus::getTid).collect(Collectors.toList());
        List<Focus> mutualRows = list(new LambdaQueryWrapper<Focus>()
                .in(Focus::getUid, tids)
                .eq(Focus::getTid, uid));
        return mutualRows.stream()
                .map(Focus::getUid)
                .collect(Collectors.toCollection(java.util.HashSet::new));
    }

    private void decrementCountIfPresent(String key) {
        if (!Boolean.TRUE.equals(redisTemplate.hasKey(key))) {
            return;
        }
        Long value = redisTemplate.opsForValue().decrement(key);
        if (value != null && value < 0) {
            redisTemplate.opsForValue().set(key, "0", java.time.Duration.ofSeconds(CACHE_TTL_SECONDS));
        }
        redisTemplate.expire(key, java.time.Duration.ofSeconds(CACHE_TTL_SECONDS));
    }

    private void invalidateCountCaches(String uid, String tid) {
        try {
            redisTemplate.delete(FOLLOW_COUNT_KEY + uid);
            redisTemplate.delete(FANS_COUNT_KEY + tid);
        } catch (Exception ignored) {
            // Cache invalidation is best effort; DB remains authoritative.
        }
    }
}
