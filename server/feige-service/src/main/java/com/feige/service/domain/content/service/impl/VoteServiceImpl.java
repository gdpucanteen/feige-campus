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
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class VoteServiceImpl extends ServiceImpl<VoteMapper, Vote> implements VoteService {

    private final StringRedisTemplate redisTemplate;

    // BUG-14: 帖子归属与状态校验需要 ContentService（字段注入以保持构造器兼容）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.content.service.ContentService contentService;

    /**
     * BUG-13 修复: 投票原子 Lua 脚本 — 合并"单选已投检查(SISMEMBER contentVoteKey)"
     * 与"SADD voteKey/contentVoteKey"为同一原子操作，消除 check-then-act 竞态
     * （原实现两个并发请求可同时对同一单选帖的不同选项通过校验，导致双投）。
     * KEYS[1]=voteKey, KEYS[2]=contentVoteKey
     * ARGV[1]=userId, ARGV[2]=isMultiple('0'单选/'1'多选), ARGV[3]=TTL秒
     * 返回: 1=新投票, 0=已投过该项(幂等), -1=单选已投过其他项(拒绝)
     */
    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> VOTE_SCRIPT;
    static {
        VOTE_SCRIPT = new org.springframework.data.redis.core.script.DefaultRedisScript<>();
        VOTE_SCRIPT.setScriptText(
            "if ARGV[2] == '0' and redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then " +
            "  return -1 " +
            "end " +
            "if redis.call('SISMEMBER', KEYS[1], ARGV[1]) == 1 then " +
            "  return 0 " +
            "end " +
            "redis.call('SADD', KEYS[1], ARGV[1]) " +
            "redis.call('EXPIRE', KEYS[1], ARGV[3]) " +
            "if ARGV[2] == '0' then " +
            "  redis.call('SADD', KEYS[2], ARGV[1]) " +
            "  redis.call('EXPIRE', KEYS[2], ARGV[3]) " +
            "end " +
            "return 1");
        VOTE_SCRIPT.setResultType(Long.class);
    }

    @Override
    public List<Vote> getVotesByContentId(String contentId) {
        return list(new LambdaQueryWrapper<Vote>()
                .eq(Vote::getContentId, contentId)
                .orderByAsc(Vote::getCreateTime));
    }

    @Override
    public List<String> getVotedVoteIds(String contentId, String userId) {
        List<Vote> votes = getVotesByContentId(contentId);
        List<String> voted = new ArrayList<>(votes.size());
        for (Vote vote : votes) {
            Boolean member = redisTemplate.opsForSet().isMember("feige:vote:" + vote.getVoteId(), userId);
            if (Boolean.TRUE.equals(member)) {
                voted.add(vote.getVoteId());
            }
        }
        return voted;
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
        // Redis防重复投票 — BUG-13: 单选防重校验与防重标记合并为 Lua 原子操作
        String voteKey = "feige:vote:" + voteId;
        String contentVoteKey = "feige:vote:content:" + vote.getContentId();
        Long result;
        try {
            result = redisTemplate.execute(
                    VOTE_SCRIPT,
                    List.of(voteKey, contentVoteKey),
                    userId,
                    String.valueOf(vote.getIsMultiple()),
                    String.valueOf(Duration.ofDays(30).toSeconds()));
        } catch (Exception e) {
            // BUG-12 修复: Redis 连接异常时拒绝请求，而非静默成功丢弃投票
            log.warn("投票 Redis 脚本执行异常: voteId={}, userId={}, error={}", voteId, userId, e.getMessage());
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "投票服务暂不可用，请稍后重试");
        }
        // BUG-12 修复: execute 返回 null（连接异常）时直接拒绝，此前与"已投过票"同等对待，
        // 防重标记与 ticketNum+1 均未产生，接口却返回成功，用户无法重试
        if (result == null) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "投票服务暂不可用，请稍后重试");
        }
        if (result == -1) {
            // SVC-025: 单选投票已投过其他选项
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "单选投票已投过票，不可重复投票");
        }
        if (result == 0) {
            // 幂等: 已投过该项，直接返回
            return;
        }
        // result == 1: 新投票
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
                redisTemplate.opsForSet().remove(contentVoteKey, userId);
            }
            throw e;
        }
        // Bug #153修复: 注册事务同步回调，如果事务在提交前回滚则回滚Redis操作
        // 原问题：@Transactional只能回滚DB，Redis操作不在事务管理范围内
        // 如果事务在DB更新后回滚（如上层方法抛异常），Redis中用户已被标记为已投票，导致永久无法投票
        final String fVoteKey = voteKey;
        final String fContentVoteKey = vote.getIsMultiple() == 0 ? contentVoteKey : null;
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
        // BUG-14 修复: 校验帖子存在、状态正常且归属当前用户（或管理员），
        // 此前仅校验参数格式，任何用户可向任意帖子无限挂载投票项、刷 bbs_vote 表
        if (contentService != null) {
            com.feige.service.domain.content.entity.Content post = contentService.getById(contentId);
            if (post == null
                    || post.getContentState() != com.feige.common.enums.ContentState.NORMAL.getCode()) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在或不可用");
            }
            String operatorId = com.feige.common.security.SecurityUtils.getCurrentUserId();
            boolean isAdmin = com.feige.common.security.SecurityUtils.isAdmin();
            if (operatorId == null
                    || (!operatorId.equals(post.getUserId()) && !isAdmin)) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "仅帖子作者可创建投票");
            }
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
