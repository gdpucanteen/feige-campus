package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.content.entity.Admire;
import com.feige.service.domain.content.mapper.AdmireMapper;
import com.feige.service.domain.content.service.AdmireService;
import com.feige.common.utils.IdUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 点赞/点踩服务实现
 *
 * 修复（基于改善报告 13.7.1）:
 * 1. 取消点赞/踩时同步删除DB记录（原仅删Redis导致重复行堆积）
 * 2. 赞踩互斥：点赞时清除踩，点踩时清除赞
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdmireServiceImpl extends ServiceImpl<AdmireMapper, Admire> implements AdmireService {

    private final StringRedisTemplate redisTemplate;

    /**
     * B2修复: 根据 isContent 值构建 Redis key 前缀
     * isContent=1 → content(帖子点赞)
     * isContent=2 → collect(帖子收藏)
     * 其他 → comment(评论点赞)
     */
    private String getTypePrefix(int isContent) {
        if (isContent == 1) return "content:";
        if (isContent == 2) return "collect:";
        return "comment:";
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void toggleLike(String targetId, String userId, int isContent) {
        String typePrefix = getTypePrefix(isContent);
        String likeKey = "feige:admire:like:" + typePrefix + targetId;
        String dislikeKey = "feige:admire:dislike:" + typePrefix + targetId;
        Boolean isMember = redisTemplate.opsForSet().isMember(likeKey, userId);

        if (Boolean.TRUE.equals(isMember)) {
            // 取消点赞: Redis + DB 同步删除
            redisTemplate.opsForSet().remove(likeKey, userId);
            remove(new LambdaQueryWrapper<Admire>()
                    .eq(Admire::getTargetId, targetId)
                    .eq(Admire::getUserId, userId)
                    .eq(Admire::getIsLike, 1)
                    .eq(Admire::getIsContent, isContent));
        } else {
            // 点赞: Redis + DB 同步新增
            redisTemplate.opsForSet().add(likeKey, userId);
            // 修复Bug#43: Redis Set设置TTL防止内存泄漏
            redisTemplate.expire(likeKey, java.time.Duration.ofDays(30));
            // 互斥: 清除踩
            redisTemplate.opsForSet().remove(dislikeKey, userId);
            remove(new LambdaQueryWrapper<Admire>()
                    .eq(Admire::getTargetId, targetId)
                    .eq(Admire::getUserId, userId)
                    .eq(Admire::getIsLike, 2)
                    .eq(Admire::getIsContent, isContent));

            Admire admire = new Admire();
            admire.setId(IdUtils.generateId());
            admire.setUserId(userId);
            admire.setTargetId(targetId);
            admire.setIsLike(1);
            admire.setIsContent(isContent);
            admire.setCreateTime(LocalDateTime.now());
            admire.setUpdateTime(LocalDateTime.now());
            save(admire);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void toggleDislike(String targetId, String userId, int isContent) {
        String typePrefix = getTypePrefix(isContent);
        String likeKey = "feige:admire:like:" + typePrefix + targetId;
        String dislikeKey = "feige:admire:dislike:" + typePrefix + targetId;
        Boolean isMember = redisTemplate.opsForSet().isMember(dislikeKey, userId);

        if (Boolean.TRUE.equals(isMember)) {
            // 取消踩: Redis + DB 同步删除
            redisTemplate.opsForSet().remove(dislikeKey, userId);
            remove(new LambdaQueryWrapper<Admire>()
                    .eq(Admire::getTargetId, targetId)
                    .eq(Admire::getUserId, userId)
                    .eq(Admire::getIsLike, 2)
                    .eq(Admire::getIsContent, isContent));
        } else {
            // 点踩: Redis + DB 同步新增
            redisTemplate.opsForSet().add(dislikeKey, userId);
            // 修复Bug#43: Redis Set设置TTL防止内存泄漏
            redisTemplate.expire(dislikeKey, java.time.Duration.ofDays(30));
            // 互斥: 清除赞
            redisTemplate.opsForSet().remove(likeKey, userId);
            remove(new LambdaQueryWrapper<Admire>()
                    .eq(Admire::getTargetId, targetId)
                    .eq(Admire::getUserId, userId)
                    .eq(Admire::getIsLike, 1)
                    .eq(Admire::getIsContent, isContent));

            Admire admire = new Admire();
            admire.setId(IdUtils.generateId());
            admire.setUserId(userId);
            admire.setTargetId(targetId);
            admire.setIsLike(2);
            admire.setIsContent(isContent);
            admire.setCreateTime(LocalDateTime.now());
            admire.setUpdateTime(LocalDateTime.now());
            save(admire);
        }
    }

    @Override
    public boolean isLiked(String targetId, String userId, int isContent) {
        String typePrefix = getTypePrefix(isContent);
        String likeKey = "feige:admire:like:" + typePrefix + targetId;
        return Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(likeKey, userId));
    }
}
