package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.content.entity.Vote;
import com.feige.service.domain.content.mapper.VoteMapper;
import com.feige.service.domain.content.service.VoteService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class VoteServiceImpl extends ServiceImpl<VoteMapper, Vote> implements VoteService {

    private final StringRedisTemplate redisTemplate;

    @Override
    public List<Vote> getVotesByContentId(String contentId) {
        return list(new LambdaQueryWrapper<Vote>()
                .eq(Vote::getContentId, contentId)
                .orderByAsc(Vote::getCreateTime));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void vote(String voteId, String userId) {
        // Bug修复: 校验投票是否已过截止时间
        Vote vote = this.getById(voteId);
        if (vote == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "投票不存在");
        }
        if (vote.getDeadline() != null && vote.getDeadline().isBefore(LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "投票已截止");
        }
        // SVC-025修复: 单选投票限制 — isMultiple==0时用户已投过票则拒绝
        if (vote.getIsMultiple() == 0) {
            // 单选投票: 检查用户是否已对该帖子的任何投票项投过票
            String contentVoteKey = "feige:vote:content:" + vote.getContentId();
            Boolean alreadyVoted = redisTemplate.opsForSet().isMember(contentVoteKey, userId);
            if (Boolean.TRUE.equals(alreadyVoted)) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "单选投票已投过票，不可重复投票");
            }
        }
        // Redis防重复投票
        String voteKey = "feige:vote:" + voteId;
        // Bug修复: opsForSet().add()返回Long，Redis连接异常时返回null，直接>0比较会NPE
        Long added = redisTemplate.opsForSet().add(voteKey, userId);
        if (added != null && added > 0) {
            redisTemplate.expire(voteKey, Duration.ofDays(30));
            // SVC-025修复: 单选投票记录到内容级别的Set中
            if (vote.getIsMultiple() == 0) {
                String contentVoteKey = "feige:vote:content:" + vote.getContentId();
                redisTemplate.opsForSet().add(contentVoteKey, userId);
                redisTemplate.expire(contentVoteKey, Duration.ofDays(30));
            }
            // 更新投票数
            try {
                lambdaUpdate().eq(Vote::getVoteId, voteId)
                        .setSql("ticketNum = ticketNum + 1")
                        .update();
                log.info("投票成功: voteId={}, userId={}", voteId, userId);
            } catch (Exception e) {
                // Bug修复: DB更新失败时回滚Redis，防止用户被永久标记为已投票
                redisTemplate.opsForSet().remove(voteKey, userId);
                // SVC-025: 同步回滚内容级投票记录
                if (vote.getIsMultiple() == 0) {
                    redisTemplate.opsForSet().remove("feige:vote:content:" + vote.getContentId(), userId);
                }
                throw e;
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Vote createVote(String contentId, int isMultiple, String optionText, int deadlineDays) {
        Vote vote = new Vote();
        vote.setVoteId(IdUtils.generateId());
        vote.setContentId(contentId);
        vote.setIsMultiple(isMultiple);
        vote.setTicketNum(0);
        vote.setOptionText(optionText);
        vote.setDeadline(LocalDateTime.now().plusDays(deadlineDays > 0 ? deadlineDays : 7));
        vote.setCreateTime(LocalDateTime.now());
        vote.setUpdateTime(LocalDateTime.now());
        save(vote);
        log.info("投票创建: voteId={}, contentId={}", vote.getVoteId(), contentId);
        return vote;
    }
}
