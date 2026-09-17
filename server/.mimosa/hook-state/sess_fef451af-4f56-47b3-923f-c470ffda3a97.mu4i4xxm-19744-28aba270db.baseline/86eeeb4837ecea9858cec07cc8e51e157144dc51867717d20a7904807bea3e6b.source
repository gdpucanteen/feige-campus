package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.social.entity.Reward;
import com.feige.service.domain.social.mapper.RewardMapper;
import com.feige.service.domain.content.service.CommentService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.social.service.RewardService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 悬赏Service实现
 * 
 * 修复:
 * 1. Controller直注Mapper改为经Service层
 * 2. claimReward校验answerId(评论)归属同一帖子(12.3 bug修复)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RewardServiceImpl extends ServiceImpl<RewardMapper, Reward> implements RewardService {

    private final ContentService contentService;
    private final CommentService commentService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Reward createReward(Reward reward, String userId) {
        // Bug #200: createReward完整参数校验
        if (!StringUtils.hasText(reward.getContentId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "帖子ID不能为空");
        }
        if (!StringUtils.hasText(userId)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "用户ID不能为空");
        }
        // Bug#91修复: rewardNumber可能为null(Integer)，防止自动拆箱NPE
        if (reward.getRewardNumber() == null || reward.getRewardNumber() <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "悬赏数量必须大于0");
        }
        // Bug #200: 悬赏数量上限校验，防止恶意设置超大值
        if (reward.getRewardNumber() > 9999) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "悬赏数量不能超过9999");
        }
        // Bug #200: XSS清洗悬赏分配说明
        if (StringUtils.hasText(reward.getRewardAllocation())) {
            String cleaned = org.jsoup.Jsoup.clean(reward.getRewardAllocation(), org.jsoup.safety.Safelist.basic());
            reward.setRewardAllocation(cleaned);
        }
        // Bug #200: 校验帖子存在且未删除
        Content content = contentService.getContentById(reward.getContentId());
        if (content == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        if (content.getContentState() != 0) {
            throw new BusinessException(ErrorCode.CONTENT_ALREADY_DELETED, "帖子已删除");
        }
        // BUG-12修复: 校验帖子归属 — 原实现接受任意contentId，任何用户可对他人帖子创建悬赏(内容注入/误导)
        if (!java.util.Objects.equals(content.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只能为自己的帖子创建悬赏");
        }
        // BUG-12修复: 查重 — 一帖一悬赏，同一contentId创建第二条记录会使getRewardByContentId的
        // getOne命中多行抛TooManyResultsException，查询接口永久500
        long existingRewardCount = count(new LambdaQueryWrapper<Reward>()
                .eq(Reward::getContentId, reward.getContentId()));
        if (existingRewardCount > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该帖子已存在悬赏");
        }
        reward.setId(IdUtils.generateOrderedId());
        reward.setUserId(userId);
        reward.setRewardState(0);
        reward.setCreateTime(LocalDateTime.now());
        reward.setUpdateTime(LocalDateTime.now());
        try {
            save(reward);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 并发兜底: content_id唯一约束(若已建)冲突时返回友好提示
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该帖子已存在悬赏");
        }

        // 更新帖子的haveReward标记 — 修复Bug#65: 使用原子UPDATE替代read-modify-write
        contentService.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, reward.getContentId())
                .set(Content::getHaveReward, 1)
                .set(Content::getUpdateTime, LocalDateTime.now()));

        log.info("创建悬赏: rewardId={}, contentId={}, userId={}", reward.getId(), reward.getContentId(), userId);
        return reward;
    }

    @Override
    public Reward getRewardByContentId(String contentId) {
        // BUG-12修复: getOne默认throwEx=true，存量重复数据命中多行时抛TooManyResultsException(接口500)
        // 改为不抛异常并LIMIT 1兜底
        return getOne(new LambdaQueryWrapper<Reward>()
                .eq(Reward::getContentId, contentId)
                .last("LIMIT 1"), false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void claimReward(String rewardId, String answerId, String userId) {
        Reward reward = getById(rewardId);
        if (reward == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "悬赏不存在");
        }
        if (!java.util.Objects.equals(reward.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作");
        }

        // 12.3修复: 校验answerId(评论)属于同一帖子
        Comment comment = commentService.getById(answerId);
        if (comment == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "回答不存在");
        }
        if (!java.util.Objects.equals(comment.getContentId(), reward.getContentId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "回答不属于该悬赏帖子");
        }

        // 修复Bug#55: 使用CAS原子UPDATE防止并发状态覆盖
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Reward>()
                        .eq(Reward::getId, rewardId)
                        .eq(Reward::getRewardState, 0)
                        .set(Reward::getAnswerId, answerId)
                        .set(Reward::getRewardState, 1)
                        .set(Reward::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "悬赏状态已变更，请刷新后重试");
        }
        log.info("领取悬赏: rewardId={}, answerId={}", rewardId, answerId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void finishReward(String rewardId, String userId) {
        Reward reward = getById(rewardId);
        if (reward == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "悬赏不存在");
        }
        if (!java.util.Objects.equals(reward.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作");
        }

        // 修复Bug#55: 使用CAS原子UPDATE防止并发状态覆盖
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Reward>()
                        .eq(Reward::getId, rewardId)
                        .eq(Reward::getRewardState, 1)
                        .set(Reward::getRewardState, 2)
                        .set(Reward::getEndTime, LocalDateTime.now())
                        .set(Reward::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "悬赏状态已变更，请刷新后重试");
        }
        log.info("完成悬赏: rewardId={}", rewardId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminSettleReward(String rewardId, String operatorId) {
        Reward reward = getById(rewardId);
        if (reward == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "悬赏不存在");
        }
        // 幂等: 已完成的悬赏重复结赏直接返回成功
        if (reward.getRewardState() == 2) {
            log.info("管理端结赏-幂等返回: rewardId={}, operator={}", rewardId, operatorId);
            return;
        }
        // 状态机校验: 与正常结赏一致，仅"已领取(1)"可结赏为"已完成(2)"
        if (reward.getRewardState() != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    reward.getRewardState() == 0 ? "悬赏尚未被领取，不能结赏" : "悬赏已取消，不能结赏");
        }
        // CAS原子UPDATE，与 finishReward 相同的状态流转(1→2)和 end_time 语义
        // 说明: 现有结赏流程不涉及资金流转（reward_number 为积分/次数语义），此处仅状态流转
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Reward>()
                        .eq(Reward::getId, rewardId)
                        .eq(Reward::getRewardState, 1)
                        .set(Reward::getRewardState, 2)
                        .set(Reward::getEndTime, LocalDateTime.now())
                        .set(Reward::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "悬赏状态已变更，请刷新后重试");
        }
        log.info("管理端结赏悬赏: rewardId={}, operator={}", rewardId, operatorId);
    }
}
