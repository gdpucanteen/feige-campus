package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.content.entity.Admire;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.LikeRecord;
import com.feige.service.domain.content.mapper.AdmireMapper;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.AdmireService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import com.feige.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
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
 * BUG-20: 点赞切换幂等化 — 并发双击撞唯一键返回 500、Redis 不随事务回滚的问题修复
 * BUG-7: 与 likeContent 写入路径收敛为同一存储（feige:like:content:* / bbs_like_record），
 *        详情页状态检查(/v1/admire/check)不再恒返回 false
 */
@Slf4j
@Service
public class AdmireServiceImpl extends ServiceImpl<AdmireMapper, Admire> implements AdmireService {

    private final StringRedisTemplate redisTemplate;
    private final ContentService contentService; // P2-11: 点赞时查询帖子作者
    private final UserLevelService userLevelService; // P2-11: 成长值
    private final ScoreRecordService scoreRecordService; // P2-13: 创作激励
    private final MessageProducer messageProducer; // P0-1: 点赞通知接线

    // BUG-7: 统一点赞/收藏存储（bbs_like_record），字段注入保持既有构造器兼容
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private LikeRecordMapper likeRecordMapper;

    public AdmireServiceImpl(StringRedisTemplate redisTemplate,
                             @Lazy ContentService contentService,
                             UserLevelService userLevelService,
                             ScoreRecordService scoreRecordService,
                             MessageProducer messageProducer) {
        this.redisTemplate = redisTemplate;
        this.contentService = contentService;
        this.userLevelService = userLevelService;
        this.scoreRecordService = scoreRecordService;
        this.messageProducer = messageProducer;
    }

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

    /**
     * BUG-7 修复: 帖子点赞(isContent=1)/收藏(isContent=2)同步到与 likeContent/toggleCollect
     * 相同的统一存储（feige:like:content:* / feige:collect:content:* + bbs_like_record），
     * 使 /v1/admire/like 与 /v1/content/{id}/like 两条路径的状态互通，消除双存储脑裂。
     *
     * @param liked true=点赞/收藏（写统一存储），false=取消（清统一存储）
     */
    private void syncToUnifiedStore(int isContent, String targetId, String userId, boolean liked) {
        if (isContent != 1 && isContent != 2) {
            return; // 评论点赞不走统一存储
        }
        String unifiedKey = (isContent == 1 ? "feige:like:content:" : "feige:collect:content:") + targetId;
        int recordType = isContent == 1 ? 0 : 1;
        try {
            if (liked) {
                redisTemplate.opsForSet().add(unifiedKey, userId);
                if (likeRecordMapper != null) {
                    LikeRecord rec = new LikeRecord();
                    rec.setUserId(userId);
                    rec.setContentId(targetId);
                    rec.setRecordType(recordType);
                    rec.setCreateTime(LocalDateTime.now());
                    try {
                        likeRecordMapper.insert(rec);
                    } catch (DuplicateKeyException ignored) {
                        // 已存在（可能由 contentService 路径写入），幂等
                    }
                }
                // 加入脏标记集合，由定时同步任务对账（与 likeContent 同一机制）
                redisTemplate.opsForSet().add("feige:like:dirty", targetId);
            } else {
                redisTemplate.opsForSet().remove(unifiedKey, userId);
                if (likeRecordMapper != null) {
                    likeRecordMapper.delete(new LambdaQueryWrapper<LikeRecord>()
                            .eq(LikeRecord::getUserId, userId)
                            .eq(LikeRecord::getContentId, targetId)
                            .eq(LikeRecord::getRecordType, recordType));
                }
            }
        } catch (Exception e) {
            log.warn("同步点赞/收藏到统一存储失败: isContent={}, targetId={}, userId={}, liked={}, error={}",
                    isContent, targetId, userId, liked, e.getMessage());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void toggleLike(String targetId, String userId, int isContent) {
        String typePrefix = getTypePrefix(isContent);
        String likeKey = "feige:admire:like:" + typePrefix + targetId;
        String dislikeKey = "feige:admire:dislike:" + typePrefix + targetId;
        // V2复审修复(V2-D2-03): toggle 状态判定收敛到统一存储 — 复用 isLiked 的同一判定顺序
        // （统一存储 Redis → bbs_like_record → bbs_admire）。原判定只读 admire 自有存储，
        // 用户经 /v1/content/{id}/like 点赞（写 feige:like:content:* + bbs_like_record，不写 bbs_admire）后
        // 调本接口会被误判为"未点赞" → 重复发放奖励/通知；再 toggle 一次又会走取消分支误清统一存储。
        // newlyLiked 由 save() 是否新落 bbs_admire 决定，与统一判定口径天然对齐（已点赞不会进新增分支）。
        boolean isMember = (isContent == 1 || isContent == 2)
                ? isLiked(targetId, userId, isContent)
                : Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(likeKey, userId))
                        || hasDbReaction(targetId, userId, isContent, 1);

        if (isMember) {
            // 取消点赞: Redis + DB 同步删除
            redisTemplate.opsForSet().remove(likeKey, userId);
            remove(new LambdaQueryWrapper<Admire>()
                    .eq(Admire::getTargetId, targetId)
                    .eq(Admire::getUserId, userId)
                    .eq(Admire::getIsLike, 1)
                    .eq(Admire::getIsContent, isContent));
            // BUG-7: 同步清理统一存储
            syncToUnifiedStore(isContent, targetId, userId, false);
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
            admire.setId(IdUtils.generateOrderedId());
            admire.setUserId(userId);
            admire.setTargetId(targetId);
            admire.setIsLike(1);
            admire.setIsContent(isContent);
            admire.setCreateTime(LocalDateTime.now());
            admire.setUpdateTime(LocalDateTime.now());
            boolean newlyLiked;
            try {
                save(admire);
                newlyLiked = true;
            } catch (DuplicateKeyException e) {
                // BUG-20 修复: 并发双击撞 uk_admire_user_target_content 唯一键，
                // 原实现直接抛 500 且事务回滚后 Redis SADD 残留。改为幂等成功，
                // 不重复发放成长值/积分/通知
                log.info("重复点赞幂等处理: targetId={}, userId={}, isContent={}", targetId, userId, isContent);
                newlyLiked = false;
            } catch (RuntimeException e) {
                // BUG-20 修复: DB 失败事务回滚后补偿清理 Redis，防止 30 天 TTL 内状态虚高
                compensateRedis(likeKey, dislikeKey, targetId, userId, isContent);
                throw e;
            }

            // BUG-7: 同步写入统一存储（Redis 状态 + bbs_like_record）
            syncToUnifiedStore(isContent, targetId, userId, true);

            // P2-11/P2-13: 点赞帖子时给作者增加成长值(被赞+1)和积分(actionType=3 → 2分)
            // P0-1: 同时发送点赞通知给帖子作者（BUG-20: 仅首次点赞发放，幂等重入不重复发）
            if (newlyLiked && isContent == 1) {
                try {
                    Content content = contentService.getById(targetId);
                    if (content != null && !content.getUserId().equals(userId)) {
                        userLevelService.addGrowth(content.getUserId(), 1, "liked", 1);
                        scoreRecordService.addScore(content.getUserId(), 3, targetId, 2);
                        // P0-1: 发送点赞通知
                        messageProducer.sendNotification(NotificationMessage.builder()
                                .type(NotificationMessage.NotificationType.LIKE)
                                .toUserId(content.getUserId())
                                .fromUserId(userId)
                                .title("你的帖子收到了一个赞")
                                .content(content.getTitle() != null && content.getTitle().length() > 100 ? content.getTitle().substring(0, 100) : content.getTitle())
                                .bizId(targetId)
                                .build());
                    }
                } catch (Exception e) {
                    log.warn("点赞成长值/积分/通知发送失败: targetId={}, error={}", targetId, e.getMessage());
                }
            }
        }
    }

    /**
     * BUG-20 修复: 点赞 DB 落库失败（事务回滚）后补偿清理 Redis 状态
     */
    private void compensateRedis(String likeKey, String dislikeKey, String targetId, String userId, int isContent) {
        try {
            redisTemplate.opsForSet().remove(likeKey, userId);
            String unifiedKey = (isContent == 1 ? "feige:like:content:" : "feige:collect:content:") + targetId;
            if (isContent == 1 || isContent == 2) {
                redisTemplate.opsForSet().remove(unifiedKey, userId);
            }
        } catch (Exception e) {
            log.warn("补偿清理Redis点赞状态失败: targetId={}, userId={}, error={}", targetId, userId, e.getMessage());
        }
        try {
            redisTemplate.opsForSet().remove(dislikeKey, userId);
        } catch (Exception ignored) {
            // 补偿尽力而为
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void toggleDislike(String targetId, String userId, int isContent) {
        String typePrefix = getTypePrefix(isContent);
        String likeKey = "feige:admire:like:" + typePrefix + targetId;
        String dislikeKey = "feige:admire:dislike:" + typePrefix + targetId;
        Boolean isMember = redisTemplate.opsForSet().isMember(dislikeKey, userId);
        if (!Boolean.TRUE.equals(isMember) && hasDbReaction(targetId, userId, isContent, 2)) {
            isMember = true;
        }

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
            // BUG-7: 赞踩互斥时同步清理统一存储中的点赞记录
            syncToUnifiedStore(isContent, targetId, userId, false);

            Admire admire = new Admire();
            admire.setId(IdUtils.generateOrderedId());
            admire.setUserId(userId);
            admire.setTargetId(targetId);
            admire.setIsLike(2);
            admire.setIsContent(isContent);
            admire.setCreateTime(LocalDateTime.now());
            admire.setUpdateTime(LocalDateTime.now());
            try {
                save(admire);
            } catch (DuplicateKeyException e) {
                // BUG-20 修复: 并发点踩撞唯一键幂等处理，不再抛 500
                log.info("重复点踩幂等处理: targetId={}, userId={}, isContent={}", targetId, userId, isContent);
            }
        }
    }

    @Override
    public boolean isLiked(String targetId, String userId, int isContent) {
        // BUG-7 修复: 详情页状态检查此前只读 admire 自有存储（feige:admire:like:* + bbs_admire），
        // 而小程序点赞走 contentService 路径（feige:like:content:* + bbs_like_record），
        // 点赞后刷新页面状态恒为 false。这里优先读统一存储，并兼容历史 bbs_admire 记录。
        if (isContent == 1 || isContent == 2) {
            String unifiedKey = (isContent == 1 ? "feige:like:content:" : "feige:collect:content:") + targetId;
            int recordType = isContent == 1 ? 0 : 1;
            try {
                if (Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(unifiedKey, userId))) {
                    return true;
                }
            } catch (Exception e) {
                log.debug("统一存储点赞状态查询失败，降级DB: {}", e.getMessage());
            }
            if (likeRecordMapper != null) {
                Long recordCount = likeRecordMapper.selectCount(new LambdaQueryWrapper<LikeRecord>()
                        .eq(LikeRecord::getUserId, userId)
                        .eq(LikeRecord::getContentId, targetId)
                        .eq(LikeRecord::getRecordType, recordType));
                if (recordCount != null && recordCount > 0) {
                    return true;
                }
            }
        }
        String typePrefix = getTypePrefix(isContent);
        String likeKey = "feige:admire:like:" + typePrefix + targetId;
        try {
            if (Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(likeKey, userId))) {
                return true;
            }
        } catch (Exception e) {
            log.debug("Redis like lookup failed, falling back to DB: {}", e.getMessage());
        }
        return hasDbReaction(targetId, userId, isContent, 1);
    }

    private boolean hasDbReaction(String targetId, String userId, int isContent, int isLike) {
        return count(new LambdaQueryWrapper<Admire>()
                .eq(Admire::getTargetId, targetId)
                .eq(Admire::getUserId, userId)
                .eq(Admire::getIsContent, isContent)
                .eq(Admire::getIsLike, isLike)) > 0;
    }
}
