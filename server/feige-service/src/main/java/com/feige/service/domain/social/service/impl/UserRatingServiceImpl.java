package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.feige.service.domain.social.entity.UserRating;
import com.feige.service.domain.social.mapper.UserRatingMapper;
import com.feige.service.domain.social.service.UserRatingService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 用户评分服务实现（social 限界上下文）
 */
@Service
@RequiredArgsConstructor
public class UserRatingServiceImpl implements UserRatingService {

    private final UserRatingMapper userRatingMapper;

    @Override
    public UserRating getByObjectAndUser(Long objectId, String userId) {
        return userRatingMapper.selectOne(
                new LambdaQueryWrapper<UserRating>()
                        .eq(UserRating::getObjectId, objectId)
                        .eq(UserRating::getUserId, userId));
    }

    @Override
    public void save(UserRating rating) {
        userRatingMapper.insert(rating);
    }

    @Override
    public Map<String, Object> getScoreAggregate(Long objectId) {
        // P9修复: 使用SQL聚合查询替代内存计算，避免加载全量评分到内存
        QueryWrapper<UserRating> aggWrapper = new QueryWrapper<UserRating>()
                .select("ROUND(AVG(score), 2) AS avg_score", "COUNT(*) AS cnt")
                .eq("object_id", objectId)
                .eq("status", 1);
        List<Map<String, Object>> aggResult = userRatingMapper.selectMaps(aggWrapper);
        return (aggResult != null && !aggResult.isEmpty()) ? aggResult.get(0) : null;
    }

    @Override
    public List<UserRating> listByObject(Long objectId) {
        return userRatingMapper.selectList(
                new LambdaQueryWrapper<UserRating>()
                        .eq(UserRating::getObjectId, objectId)
                        .eq(UserRating::getStatus, 1)
                        .orderByDesc(UserRating::getLikeCount)
                        .orderByDesc(UserRating::getCreateTime));
    }

    @Override
    public UserRating getById(Long ratingId) {
        return userRatingMapper.selectById(ratingId);
    }

    @Override
    public void incrementLikeCount(Long ratingId) {
        userRatingMapper.update(null,
                new LambdaUpdateWrapper<UserRating>()
                        .eq(UserRating::getId, ratingId)
                        .setSql("like_count = like_count + 1"));
    }

    @Override
    public void decrementLikeCount(Long ratingId) {
        userRatingMapper.update(null,
                new LambdaUpdateWrapper<UserRating>()
                        .eq(UserRating::getId, ratingId)
                        .setSql("like_count = GREATEST(0, like_count - 1)"));
    }
}
