package com.feige.service.domain.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.user.entity.Badge;
import com.feige.service.domain.user.entity.UserBadge;
import com.feige.service.domain.user.mapper.BadgeMapper;
import com.feige.service.domain.user.mapper.UserBadgeMapper;
import com.feige.service.domain.user.service.BadgeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * P2-12: 勋章服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BadgeServiceImpl extends ServiceImpl<BadgeMapper, Badge> implements BadgeService {

    private final UserBadgeMapper userBadgeMapper;

    @Override
    public List<Badge> getEnabledBadges() {
        return list(new LambdaQueryWrapper<Badge>()
                .eq(Badge::getState, 0)
                .orderByAsc(Badge::getSortOrder));
    }

    @Override
    public List<Badge> getUserBadges(String userId) {
        // 查询用户已获得的勋章ID
        List<UserBadge> userBadges = userBadgeMapper.selectList(
                new LambdaQueryWrapper<UserBadge>()
                        .eq(UserBadge::getUserId, userId));

        if (userBadges.isEmpty()) {
            return Collections.emptyList();
        }

        List<String> badgeIds = userBadges.stream()
                .map(UserBadge::getBadgeId)
                .toList();

        // 查询勋章详情
        return list(new LambdaQueryWrapper<Badge>()
                .in(Badge::getId, badgeIds)
                .orderByAsc(Badge::getSortOrder));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void awardBadge(String userId, String badgeId, String awardedBy) {
        // 验证勋章存在
        Badge badge = getById(badgeId);
        if (badge == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "勋章不存在");
        }

        // 检查是否已获得
        Long count = userBadgeMapper.selectCount(
                new LambdaQueryWrapper<UserBadge>()
                        .eq(UserBadge::getUserId, userId)
                        .eq(UserBadge::getBadgeId, badgeId));
        if (count > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户已获得该勋章");
        }

        UserBadge userBadge = new UserBadge();
        userBadge.setUserId(userId);
        userBadge.setBadgeId(badgeId);
        userBadge.setAwardedTime(LocalDateTime.now());
        userBadge.setAwardedBy(awardedBy);
        userBadge.setCreateTime(LocalDateTime.now());
        userBadgeMapper.insert(userBadge);
        log.info("手动颁发勋章: userId={}, badge={}, by={}", userId, badge.getName(), awardedBy);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void revokeBadge(String userId, String badgeId) {
        int deleted = userBadgeMapper.delete(
                new LambdaQueryWrapper<UserBadge>()
                        .eq(UserBadge::getUserId, userId)
                        .eq(UserBadge::getBadgeId, badgeId));
        if (deleted == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户未获得该勋章");
        }
        log.info("撤销勋章: userId={}, badgeId={}", userId, badgeId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void autoAwardBadges(String userId, String conditionType, int currentValue) {
        // 查找满足条件的启用勋章
        List<Badge> badges = list(new LambdaQueryWrapper<Badge>()
                .eq(Badge::getConditionType, conditionType)
                .eq(Badge::getState, 0)
                .le(Badge::getConditionValue, currentValue));

        for (Badge badge : badges) {
            // 检查是否已获得
            Long count = userBadgeMapper.selectCount(
                    new LambdaQueryWrapper<UserBadge>()
                            .eq(UserBadge::getUserId, userId)
                            .eq(UserBadge::getBadgeId, badge.getId()));
            if (count == 0) {
                UserBadge userBadge = new UserBadge();
                userBadge.setUserId(userId);
                userBadge.setBadgeId(badge.getId());
                userBadge.setAwardedTime(LocalDateTime.now());
                userBadge.setCreateTime(LocalDateTime.now());
                userBadgeMapper.insert(userBadge);
                log.info("自动颁发勋章: userId={}, badge={}", userId, badge.getName());
            }
        }
    }

    @Override
    public Map<String, Object> getUserBadgeDetail(String userId) {
        Map<String, Object> result = new LinkedHashMap<>();

        // 获取用户已获得勋章
        List<Badge> earnedBadges = getUserBadges(userId);
        Set<String> earnedIds = new HashSet<>();
        List<Map<String, Object>> earned = new ArrayList<>();
        for (Badge badge : earnedBadges) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", badge.getId());
            item.put("name", badge.getName());
            item.put("description", badge.getDescription());
            item.put("iconUrl", badge.getIconUrl());
            item.put("category", badge.getCategory());
            item.put("earned", true);
            earned.add(item);
            earnedIds.add(badge.getId());
        }

        // 获取所有启用勋章
        List<Badge> allBadges = getEnabledBadges();
        List<Map<String, Object>> unearned = new ArrayList<>();
        for (Badge badge : allBadges) {
            if (!earnedIds.contains(badge.getId())) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", badge.getId());
                item.put("name", badge.getName());
                item.put("description", badge.getDescription());
                item.put("iconUrl", badge.getIconUrl());
                item.put("category", badge.getCategory());
                item.put("conditionType", badge.getConditionType());
                item.put("conditionValue", badge.getConditionValue());
                item.put("earned", false);
                unearned.add(item);
            }
        }

        result.put("earned", earned);
        result.put("unearned", unearned);
        result.put("totalEarned", earned.size());
        result.put("totalAvailable", allBadges.size());
        return result;
    }
}
