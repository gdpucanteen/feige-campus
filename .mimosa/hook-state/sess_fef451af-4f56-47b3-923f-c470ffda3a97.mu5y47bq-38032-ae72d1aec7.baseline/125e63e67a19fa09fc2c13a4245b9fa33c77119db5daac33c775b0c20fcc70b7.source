package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.content.entity.Vote;
import com.feige.service.domain.content.entity.VoteResult;
import com.feige.service.domain.content.mapper.VoteMapper;
import com.feige.service.domain.content.mapper.VoteResultMapper;
import com.feige.service.domain.content.service.VoteService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class VoteServiceImpl extends ServiceImpl<VoteMapper, Vote> implements VoteService {

    private final StringRedisTemplate redisTemplate;
    private final VoteResultMapper voteResultMapper; // DIMC-04: 投票明细事实源 (bbs_voteresult)

    // BUG-14: 帖子归属与状态校验需要 ContentService（字段注入以保持构造器兼容）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.content.service.ContentService contentService;

    /**
     * BUG-13 修复: 投票原子 Lua 脚本 — 合并"单选已投检查(SISMEMBER contentVoteKey)"
     * 与"SADD voteKey/contentVoteKey"为同一原子操作，消除 check-then-act 竞态
     * （原实现两个并发请求可同时对同一单选帖的不同选项通过校验，导致双投）。
     * DIMC-04 后本脚本降级为加速层快速路径: 命中已投标记时免 DB 查询；
     * Redis 键丢失/异常时返回 null/1，由 bbs_voteresult 事实源兜底防重。
     * KEYS[1]=voteKey, KEYS[2]=contentVoteKey
     * ARGV[1]=userId, ARGV[2]=isMultiple('0'单选/'1'多选), ARGV[3]=TTL秒
     * 返回: 1=新投票, 0=已投过该项(幂等), -1=单选已投过其他项(拒绝)
     */
    private static final DefaultRedisScript<Long> VOTE_SCRIPT;
    static {
        VOTE_SCRIPT = new DefaultRedisScript<>();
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

    /**
     * DIMC-04 修复（audit A-8/C-2）: 已投票项判定 — Redis 加速层优先，
     * miss 批量回源 bbs_voteresult 并回填缓存。Redis 键过期/丢失后判定不再永久失真。
     */
    @Override
    public List<String> getVotedVoteIds(String contentId, String userId) {
        List<Vote> votes = getVotesByContentId(contentId);
        List<String> voted = new ArrayList<>(votes.size());
        List<String> missVoteIds = new ArrayList<>();
        for (Vote vote : votes) {
            try {
                Boolean member = redisTemplate.opsForSet().isMember("feige:vote:" + vote.getVoteId(), userId);
                if (Boolean.TRUE.equals(member)) {
                    voted.add(vote.getVoteId());
                } else {
                    missVoteIds.add(vote.getVoteId());
                }
            } catch (Exception e) {
                missVoteIds.add(vote.getVoteId());
                log.debug("读取投票加速层失败: voteId={}", vote.getVoteId());
            }
        }
        if (missVoteIds.isEmpty()) {
            return voted;
        }
        try {
            List<VoteResult> rows = voteResultMapper.selectList(new LambdaQueryWrapper<VoteResult>()
                    .eq(VoteResult::getUserId, userId)
                    .in(VoteResult::getVoteId, missVoteIds));
            for (VoteResult row : rows) {
                voted.add(row.getVoteId());
                // 回填加速层（best-effort，键格式与 TTL 不变）
                try {
                    String voteKey = "feige:vote:" + row.getVoteId();
                    redisTemplate.opsForSet().add(voteKey, userId);
                    redisTemplate.expire(voteKey, Duration.ofDays(30));
                } catch (Exception e) {
                    log.debug("回填投票加速层失败: voteId={}", row.getVoteId());
                }
            }
        } catch (Exception e) {
            log.warn("投票状态回源失败: contentId={}, userId={}, error={}", contentId, userId, e.getMessage());
        }
        return voted;
    }

    /**
     * DIMC-04 修复（audit A-8/C-2）: 投票以 DB 表 bbs_voteresult 为事实源，
     * Redis {@code feige:vote:{voteId}} / {@code feige:vote:content:{contentId}}
     * （键格式与 30 天 TTL 不变）降级为加速层。
     * <ul>
     *   <li>明细落库: INSERT bbs_voteresult，命中 uk(vote_id,user_id) 抛 DuplicateKeyException
     *       → 幂等返回，ticketNum 不再虚增（Redis 键丢失后可防重复投票）；</li>
     *   <li>单选 DB 守卫: isMultiple=0 时按 (user_id, content_id) 查明细表，
     *       feige:vote:content:* 丢失后仍不可投同一帖子的第二个选项；</li>
     *   <li>Redis 异常/键丢失时降级走 DB（替代 BUG-12 的"拒绝请求"——Redis 仅为加速层，
     *       不再阻断投票主流程）。</li>
     * </ul>
     */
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
        String voteKey = "feige:vote:" + voteId;
        String contentVoteKey = "feige:vote:content:" + vote.getContentId();

        // DIMC-04: Redis 加速判定 — 命中已投标记时快速返回；丢失/异常(null)时走 DB 事实源
        Long result = tryRunVoteScript(voteKey, contentVoteKey, vote.getIsMultiple(), userId);
        if (result != null) {
            if (result == -1) {
                // SVC-025: 单选投票已投过其他选项（Redis 加速判定）
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "单选投票已投过票，不可重复投票");
            }
            if (result == 0) {
                // 幂等: 已投过该项，直接返回
                return;
            }
        }
        // result == 1（或 Redis 不可用）→ 以 DB 事实源判定

        // DIMC-04: 单选 DB 侧防重 — feige:vote:content:* 丢失后仍不可绕过单选约束
        if (vote.getIsMultiple() == 0) {
            Long votedCount = voteResultMapper.selectCount(new LambdaQueryWrapper<VoteResult>()
                    .eq(VoteResult::getUserId, userId)
                    .eq(VoteResult::getContentId, vote.getContentId()));
            if (votedCount != null && votedCount > 0) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "单选投票已投过票，不可重复投票");
            }
        }

        // DIMC-04: 投票明细落库 — uk(vote_id,user_id) 幂等兜底
        VoteResult voteResult = new VoteResult()
                .setVoteId(voteId)
                .setUserId(userId)
                .setContentId(vote.getContentId())
                .setCreateTime(LocalDateTime.now());
        try {
            voteResultMapper.insert(voteResult);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            log.info("投票幂等命中唯一约束(已投过该项): voteId={}, userId={}", voteId, userId);
            return;
        }

        // 新投票 → 票数 +1（与明细插入同事务，DB 失败时明细一并回滚）
        lambdaUpdate().eq(Vote::getVoteId, voteId)
                .setSql("ticketNum = ticketNum + 1")
                .update();
        log.info("投票成功: voteId={}, userId={}", voteId, userId);

        // DIMC-04: Redis 加速层镜像（best-effort，键格式与 TTL 不变）
        mirrorVoteToRedis(voteKey, contentVoteKey, vote.getIsMultiple(), userId);

        // Bug #153修复: 注册事务同步回调，如果事务在提交前回滚则回滚Redis操作
        // 原问题：@Transactional只能回滚DB，Redis操作不在事务管理范围内
        // 如果事务在DB更新后回滚（如上层方法抛异常），Redis中用户已被标记为已投票，导致永久无法投票
        registerVoteRollbackCompensation(voteKey, contentVoteKey, vote.getIsMultiple(), userId);
    }

    /**
     * DIMC-04: Redis 加速判定（BUG-13 的 Lua 原子脚本保留为快速路径）。
     * 返回 null 表示 Redis 不可用（连接异常/返回 null），调用方回退 DB 事实源，
     * 不再像 BUG-12 时代那样拒绝请求。
     */
    private Long tryRunVoteScript(String voteKey, String contentVoteKey, int isMultiple, String userId) {
        try {
            return redisTemplate.execute(
                    VOTE_SCRIPT,
                    List.of(voteKey, contentVoteKey),
                    userId,
                    String.valueOf(isMultiple),
                    String.valueOf(Duration.ofDays(30).toSeconds()));
        } catch (Exception e) {
            log.warn("投票 Redis 脚本执行异常(降级DB事实源): voteKey={}, userId={}, error={}",
                    voteKey, userId, e.getMessage());
            return null;
        }
    }

    /** DIMC-04: Redis 加速层镜像（best-effort，失败不阻塞 DB 事实写入） */
    private void mirrorVoteToRedis(String voteKey, String contentVoteKey, int isMultiple, String userId) {
        try {
            redisTemplate.opsForSet().add(voteKey, userId);
            redisTemplate.expire(voteKey, Duration.ofDays(30));
            if (isMultiple == 0) {
                redisTemplate.opsForSet().add(contentVoteKey, userId);
                redisTemplate.expire(contentVoteKey, Duration.ofDays(30));
            }
        } catch (Exception e) {
            log.warn("投票 Redis 镜像失败(加速层可丢失): voteKey={}, userId={}, error={}",
                    voteKey, userId, e.getMessage());
        }
    }

    /**
     * BUG #153: 事务回滚补偿 — 回滚后撤销本次写入的 Redis 镜像。
     * 直接调用服务（例如异步消费或单元测试）可能没有事务同步上下文，此时跳过注册
     * （DB 失败时明细行随事务即时回滚，镜像尚未写入，无需补偿）。
     */
    private void registerVoteRollbackCompensation(String voteKey, String contentVoteKey, int isMultiple, String userId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                try {
                    redisTemplate.opsForSet().remove(voteKey, userId);
                    if (isMultiple == 0) {
                        redisTemplate.opsForSet().remove(contentVoteKey, userId);
                    }
                    log.info("事务回滚，已回滚Redis投票记录: voteKey={}, userId={}", voteKey, userId);
                } catch (Exception ex) {
                    log.error("回滚Redis投票记录失败: voteKey={}, userId={}", voteKey, userId, ex);
                }
            }
        });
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
