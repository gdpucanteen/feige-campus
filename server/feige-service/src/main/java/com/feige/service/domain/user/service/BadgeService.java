package com.feige.service.domain.user.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.user.entity.Badge;
import com.feige.service.domain.user.entity.UserBadge;

import java.util.List;

/**
 * P2-12: 勋章服务接口
 */
public interface BadgeService extends IService<Badge> {

    /**
     * 获取所有启用的勋章
     */
    List<Badge> getEnabledBadges();

    /**
     * 获取用户已获得的勋章
     */
    List<Badge> getUserBadges(String userId);

    /**
     * 手动颁发勋章（管理员操作）
     */
    void awardBadge(String userId, String badgeId, String awardedBy);

    /**
     * 撤销用户勋章（管理员操作）
     */
    void revokeBadge(String userId, String badgeId);

    /**
     * 批量检查用户是否满足勋章条件并自动颁发
     */
    void autoAwardBadges(String userId, String conditionType, int currentValue);

    /**
     * 获取用户勋章及未获得的勋章列表
     */
    java.util.Map<String, Object> getUserBadgeDetail(String userId);
}
