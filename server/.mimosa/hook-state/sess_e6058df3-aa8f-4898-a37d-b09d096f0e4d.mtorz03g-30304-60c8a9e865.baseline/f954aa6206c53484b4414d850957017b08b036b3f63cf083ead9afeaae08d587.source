package com.feige.service.domain.user.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.user.entity.UserLevel;

import java.util.List;

/**
 * P2-11: 用户等级服务接口
 */
public interface UserLevelService extends IService<UserLevel> {

    /**
     * 初始化用户等级记录（注册时调用）
     */
    void initUserLevel(String userId);

    /**
     * 获取用户等级信息，不存在则初始化
     */
    UserLevel getOrCreate(String userId);

    /**
     * 增加成长值并自动升级
     *
     * @param userId       用户ID
     * @param growthDelta 成长值增量
     * @param statType    统计字段: post/comment/liked/signin
     * @param statDelta   统计增量
     */
    void addGrowth(String userId, int growthDelta, String statType, int statDelta);

    /**
     * 获取用户等级头衔
     */
    String getLevelTitle(int level);

    /**
     * 获取用户等级信息（含头衔、进度、下一等级）
     */
    java.util.Map<String, Object> getUserLevelInfo(String userId);

    /**
     * 检查并颁发勋章（基于等级统计）
     */
    void checkAndAwardBadges(String userId);

    /**
     * 获取等级体系配置（10级配置列表）
     */
    List<java.util.Map<String, Object>> getLevelConfigs();
}
