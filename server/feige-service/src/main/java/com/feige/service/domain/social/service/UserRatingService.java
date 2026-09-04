package com.feige.service.domain.social.service;

import com.feige.service.domain.social.entity.UserRating;

import java.util.List;
import java.util.Map;

/**
 * 用户评分服务（social 限界上下文）
 * 对外暴露用户评分的读写与聚合能力，供其他限界上下文（如 rating）通过服务调用，
 * 避免跨上下文直接访问 UserRatingMapper。
 */
public interface UserRatingService {

    /** 按评分对象与用户查询评分记录（用于幂等校验） */
    UserRating getByObjectAndUser(Long objectId, String userId);

    /** 保存一条评分记录（唯一约束冲突时抛出 DuplicateKeyException，由调用方兜底） */
    void save(UserRating rating);

    /**
     * 聚合查询指定对象的平均分与评分数（仅统计 status=1）
     * @return 含 {@code avg_score}（Double）与 {@code cnt}（Long）的 Map
     */
    Map<String, Object> getScoreAggregate(Long objectId);

    /** 按对象查询生效中的评分列表（按点赞数、创建时间倒序） */
    List<UserRating> listByObject(Long objectId);

    /** Bug #227: 按对象分页查询评分列表 */
    com.baomidou.mybatisplus.extension.plugins.pagination.Page<UserRating> pageByObject(Long objectId, int pageNum, int pageSize);

    /** 按ID查询评分记录 */
    UserRating getById(Long ratingId);

    /** 原子自增点赞数 */
    void incrementLikeCount(Long ratingId);

    /** 原子递减点赞数（不为负） */
    void decrementLikeCount(Long ratingId);
}
