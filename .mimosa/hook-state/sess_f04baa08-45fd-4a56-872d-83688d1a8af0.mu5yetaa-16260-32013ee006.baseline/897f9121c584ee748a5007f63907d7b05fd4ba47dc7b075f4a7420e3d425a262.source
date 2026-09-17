package com.feige.service.domain.social.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.social.entity.ScoreRecord;

/**
 * 积分服务接口
 */
public interface ScoreRecordService extends IService<ScoreRecord> {

    /** 增加积分 */
    void addScore(String userId, int actionType, String relatedId, int changeNum);

    /** 分页查询积分记录 */
    Page<ScoreRecord> pageScoreRecords(int page, int pageSize, String userId);

    /** 获取用户当前积分 */
    int getUserScore(String userId);

    /**
     * 兑换扣减积分
     * @param userId 用户ID
     * @param points 消耗积分(正数)
     * @param description 描述
     */
    void redeemScore(String userId, int points, String description);
}
