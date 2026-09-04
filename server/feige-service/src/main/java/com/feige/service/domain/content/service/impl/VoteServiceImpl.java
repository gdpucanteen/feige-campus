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
            // Bug #153修复: 注册事务同步回调，如果事务在提交前回滚则回滚Redis操作
            // 原问题：@Transactional只能回滚DB，Redis操作不在事务管理范围内
            // 如果事务在DB更新后回滚（如上层方法抛异常），Redis中用户已被标记为已投票，导致永久无法投票
            final String fVoteKey = voteKey;
            final String fContentVoteKey = vote.getIsMultiple() == 0
                    ? "feige:vote:content:" + vote.getContentId() : null;
            final String fUserId = userId;
            final int fIsMultiple = vote.getIsMultiple();
            // 直接调用服务（例如异步消费或单元测试）可能没有事务同步上下文；
            // 此时 DB 失败已在上方即时回滚，不能再调用 registerSynchronization 触发 IllegalStateException。
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override
                            public void afterCompletion(int status) {
                                if (status == STATUS_ROLLED_BACK) {
                                    try {
                                        redisTemplate.opsForSet().remove(fVoteKey, fUserId);
                                        if (fIsMultiple == 0 && fContentVoteKey != null) {
                                            redisTemplate.opsForSet().remove(fContentVoteKey, fUserId);
                                        }
                                        log.info("事务回滚，已回滚Redis投票记录: voteId={}, userId={}", voteId, fUserId);
                                    } catch (Exception ex) {
                                        log.error("回滚Redis投票记录失败: voteId={}, userId={}", voteId, fUserId, ex);
                                    }
                                }
                            }
                        });
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Vote createVote(String contentId, int isMultiple, String optionText, int deadlineDays) {
        // Bug #152: createVote完整参数校验
        if (contentId == null || contentId.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "帖子ID不能为空");
        }
        if (optionText == null || optionText.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "投票选项文本不能为空");
        }
        if (optionText.length() > 500) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "投票选项文本过长");
        }
        if (isMultiple != 0 && isMultiple != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "投票类型参数无效");
        }
        if (deadlineDays < 0 || deadlineDays > 365) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "投票截止天数应在0-365天之间");
        }
        Vote vote = new Vote();
        vote.setVoteId(IdUtils.generateOrderedId());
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
