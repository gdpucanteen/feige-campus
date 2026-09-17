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
     * 增加成长值并自动升级（DIMC-08修复: 支持负增量 — 删除/撤销路径传负值同步递减，
     * 如删帖 addGrowth(userId, -5, "post", -1)；所有列以 GREATEST(0,...) 为地板，
     * 等级 CAS 只升不降的设计不变）
     *
     * @param userId       用户ID
     * @param growthDelta 成长值增量（可为负）
     * @param statType    统计字段: post/comment/liked/signin
     * @param statDelta   统计增量（可为负）
     */
    void addGrowth(String userId, int growthDelta, String statType, int statDelta);

    /**
     * DIMC-08修复(dim-consistency A-6): 按事实源（bbs_content / bbs_comment 聚合）
     * 对账回填 bbs_user_level 的 total_posts/total_comments/total_liked（只增不减漂移修复）。
     * 单条原子 UPDATE，幂等可重入；返回实际发生变化的用户行数。
     * 周期调度见 UserLevelServiceImpl#reconcileUserTotalsScheduled（ShedLock 互斥）。
     */
    int reconcileUserTotalsFromFactSource();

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
