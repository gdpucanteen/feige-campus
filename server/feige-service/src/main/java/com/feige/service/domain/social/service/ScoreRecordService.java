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

    /**
     * 管理端跨用户分页查询积分流水
     * bbs_score_record 表无 school_id 字段，schoolId 过滤通过 User 表解析该校用户集合后 in 查询实现。
     *
     * @param page       页码
     * @param pageSize   页大小
     * @param userId     可选，精确过滤用户
     * @param actionType 可选，积分事件类型 (1发帖/2评论/3被赞/4每日活跃/5被关注/6签到/8支付返积分/9邀请新用户)
     * @param schoolId   可选，学校租户过滤（null=全部，仅超管使用）
     */
    Page<ScoreRecord> pageAllRecords(int page, int pageSize, String userId, Integer actionType, Integer schoolId);

    /** 获取用户当前积分 */
    int getUserScore(String userId);

    /**
     * 兑换扣减积分
     * @param userId 用户ID
     * @param points 消耗积分(正数)
     * @param description 描述
     */
    void redeemScore(String userId, int points, String description);

    /**
     * V8-R1修复(dim-offensive A-3, P1): 退款积分冲销 — 按 CAS（scores &gt;= points）原子扣回，
     * 余额不足时不扣分、不清零、不抛异常，返回 false 由调用方落人工补偿。
     * <p>
     * 流水 actionType=10(退款冲销)，以 relatedId（退款流水号）幂等 — 同一退款流水只冲销一次，
     * 覆盖回调重投/并发重放。与发放侧 actionType=8(支付返积分, relatedId=订单号) 对偶。
     *
     * @param userId 用户ID
     * @param points 冲销积分(正数)
     * @param refundFlowNo 退款流水号（幂等键）
     * @return true=已冲销(含幂等命中)；false=余额不足未冲销（积分保留，需人工补偿）
     */
    boolean clawbackScore(String userId, int points, String refundFlowNo);
}
