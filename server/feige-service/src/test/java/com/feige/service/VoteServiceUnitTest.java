package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.entity.Vote;
import com.feige.service.domain.content.entity.VoteResult;
import com.feige.service.domain.content.mapper.VoteMapper;
import com.feige.service.domain.content.mapper.VoteResultMapper;
import com.feige.service.domain.content.service.impl.VoteServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 投票服务单元测试 — 纯Mockito
 *
 * 覆盖核心业务逻辑:
 *  - vote: Redis加速判定/明细落库幂等(DIMC-04)/单选DB守卫/ticketNum更新/Redis镜像
 *  - createVote: 正常创建/默认截止时间7天
 *
 * 更新: 适配 DIMC-04 (投票明细落库 bbs_voteresult，Redis 降级为加速层:
 *       键丢失后不可重复投票；Redis 异常时降级 DB 不再拒绝请求)
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class VoteServiceUnitTest extends MybatisPlusTestBase {

    @Mock private VoteMapper voteMapper;
    @Mock private VoteResultMapper voteResultMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private SetOperations<String, String> setOperations;

    private VoteServiceImpl voteService;

    @BeforeEach
    void setUp() {
        voteService = new VoteServiceImpl(redisTemplate, voteResultMapper);
        ReflectionTestUtils.setField(voteService, "baseMapper", voteMapper);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        // DIMC-01: 明细落库默认成功；单选守卫默认无历史投票
        lenient().when(voteResultMapper.insert(any(VoteResult.class))).thenReturn(1);
        lenient().when(voteResultMapper.selectCount(any())).thenReturn(0L);
    }

    // ==================== vote ====================

    /**
     * BUG-13 修复后 vote 使用 Lua 原子脚本作 Redis 加速判定（返回 1=新投票/0=已投过/-1=单选拒绝），
     * DIMC-04 后 Redis 键丢失/异常时降级 DB 事实源，统一打桩 redisTemplate.execute
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void stubVoteScript(Long result) {
        lenient().when(redisTemplate.execute(any(org.springframework.data.redis.core.script.RedisScript.class),
                anyList(), any(Object[].class))).thenReturn(result);
    }

    private Vote vote(int isMultiple) {
        Vote vote = new Vote();
        vote.setContentId("c1");
        vote.setIsMultiple(isMultiple);
        vote.setDeadline(LocalDateTime.now().plusDays(7));
        return vote;
    }

    @Test
    @DisplayName("vote-投票不存在时抛出NOT_FOUND")
    void vote_notFound_throwsException() {
        when(voteMapper.selectById("vote001")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> voteService.vote("vote001", "user001"));
    }

    @Test
    @DisplayName("vote-投票已截止时抛出异常")
    void vote_expired_throwsException() {
        Vote v = vote(1);
        v.setDeadline(LocalDateTime.now().minusDays(1)); // 昨天
        when(voteMapper.selectById("vote001")).thenReturn(v);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> voteService.vote("vote001", "user001"));
        assertTrue(ex.getMessage().contains("截止"));
    }

    @Test
    @DisplayName("vote-首次投票: 明细落库+ticketNum+1+Redis镜像")
    void vote_firstTime_success() {
        when(voteMapper.selectById("vote001")).thenReturn(vote(1));
        stubVoteScript(1L);
        when(voteMapper.update(any(), any())).thenReturn(1); // lambdaUpdate → mapper.update

        assertDoesNotThrow(() -> voteService.vote("vote001", "user001"));

        // DIMC-04: 事实源明细落库 + 计数更新 + 加速层镜像
        verify(voteResultMapper).insert(any(VoteResult.class));
        verify(voteMapper).update(any(), any());
        verify(setOperations).add("feige:vote:vote001", "user001");
        verify(redisTemplate).expire(eq("feige:vote:vote001"), any(Duration.class));
    }

    @Test
    @DisplayName("vote-重复投票: Lua加速判定返回0, 不触DB")
    void vote_alreadyVoted_noAction() {
        when(voteMapper.selectById("vote001")).thenReturn(vote(1));
        stubVoteScript(0L); // 已投过该项

        assertDoesNotThrow(() -> voteService.vote("vote001", "user001"));

        verify(voteResultMapper, never()).insert(any(VoteResult.class));
        verify(voteMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("DIMC-04: Redis键丢失(脚本返回1但DB已有明细) — 唯一键幂等, ticketNum不虚增")
    void vote_redisLost_duplicateInsert_idempotent() {
        when(voteMapper.selectById("vote001")).thenReturn(vote(1));
        stubVoteScript(1L); // Redis 丢失后误判"未投票"
        when(voteResultMapper.insert(any(VoteResult.class)))
                .thenThrow(new DuplicateKeyException("uk_voteresult_vote_user"));

        assertDoesNotThrow(() -> voteService.vote("vote001", "user001"));

        // 幂等返回: 不更新票数
        verify(voteMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("DIMC-04: 单选投票 Redis 丢失 — DB 明细守卫拒绝投第二个选项")
    void vote_singleChoice_redisLost_dbGuardRejects() {
        when(voteMapper.selectById("vote001")).thenReturn(vote(0));
        stubVoteScript(null); // Redis 不可用
        when(voteResultMapper.selectCount(any())).thenReturn(1L); // 该用户已投过此帖其他选项

        BusinessException ex = assertThrows(BusinessException.class,
                () -> voteService.vote("vote001", "user001"));
        assertTrue(ex.getMessage().contains("不可重复投票"));
        verify(voteResultMapper, never()).insert(any(VoteResult.class));
    }

    @Test
    @DisplayName("DIMC-04: Redis不可用时降级DB投票成功(不再拒绝请求)")
    void vote_redisUnavailable_degradesToDb() {
        when(voteMapper.selectById("vote001")).thenReturn(vote(0));
        stubVoteScript(null); // Redis 连接异常
        when(voteMapper.update(any(), any())).thenReturn(1);

        assertDoesNotThrow(() -> voteService.vote("vote001", "user001"));

        verify(voteResultMapper).insert(any(VoteResult.class));
        verify(voteMapper).update(any(), any());
    }

    @Test
    @DisplayName("vote-DB更新失败时抛出异常且不写Redis镜像(明细随事务回滚)")
    void vote_dbFailure_noRedisMirror() {
        when(voteMapper.selectById("vote001")).thenReturn(vote(1));
        stubVoteScript(1L);
        when(voteMapper.update(any(), any())).thenThrow(new RuntimeException("DB失败"));

        assertThrows(RuntimeException.class,
                () -> voteService.vote("vote001", "user001"));

        // DIMC-04: 镜像在 DB 成功后才写 — 失败路径不污染加速层
        verify(setOperations, never()).add(anyString(), anyString());
    }

    // ==================== getVotedVoteIds (DIMC-04: Redis miss 回源) ====================

    @Test
    @DisplayName("DIMC-04: getVotedVoteIds — Redis miss 回源 bbs_voteresult 并回填缓存")
    void getVotedVoteIds_redisMiss_fallsBackToDb() {
        when(voteMapper.selectList(any())).thenReturn(java.util.List.of(
                new Vote().setVoteId("v1").setContentId("c1"),
                new Vote().setVoteId("v2").setContentId("c1")));
        when(setOperations.isMember("feige:vote:v1", "u1")).thenReturn(false);
        when(setOperations.isMember("feige:vote:v2", "u1")).thenReturn(false);
        when(voteResultMapper.selectList(any())).thenReturn(java.util.List.of(
                new VoteResult().setVoteId("v2").setUserId("u1")));

        java.util.List<String> voted = voteService.getVotedVoteIds("c1", "u1");

        assertEquals(java.util.List.of("v2"), voted);
        verify(setOperations).add("feige:vote:v2", "u1");
        verify(redisTemplate).expire(eq("feige:vote:v2"), any(Duration.class));
    }

    // ==================== createVote ====================

    @Test
    @DisplayName("createVote-正常创建: 默认截止7天+票数0")
    void createVote_normal_success() {
        when(voteMapper.insert(any(Vote.class))).thenReturn(1);

        Vote result = voteService.createVote("content001", 0, "[\"选项A\",\"选项B\"]", 7);

        assertNotNull(result.getVoteId());
        assertEquals(0, result.getTicketNum());
        assertNotNull(result.getDeadline());
        verify(voteMapper).insert(any(Vote.class));
    }

    @Test
    @DisplayName("createVote-deadlineDays为0时默认7天")
    void createVote_zeroDays_defaultsTo7() {
        when(voteMapper.insert(any(Vote.class))).thenReturn(1);

        Vote result = voteService.createVote("content001", 0, "[]", 0);

        // deadlineDays=0时应使用默认7天
        assertNotNull(result.getDeadline());
        assertTrue(result.getDeadline().isAfter(LocalDateTime.now().plusDays(6)));
    }

    // ==================== getVotesByContentId ====================

    @Test
    @DisplayName("getVotesByContentId-正常返回投票列表")
    void getVotesByContentId_success() {
        Vote v1 = new Vote();
        v1.setVoteId("v1");
        v1.setContentId("content001");
        when(voteMapper.selectList(any())).thenReturn(java.util.List.of(v1));

        java.util.List<Vote> result = voteService.getVotesByContentId("content001");
        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("v1", result.get(0).getVoteId());
    }

    @Test
    @DisplayName("getVotesByContentId-无投票返回空列表")
    void getVotesByContentId_empty() {
        when(voteMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
        java.util.List<Vote> result = voteService.getVotesByContentId("content001");
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("createVote-null contentId时抛出校验异常")
    void createVote_nullContentId_throws() {
        assertThrows(BusinessException.class,
                () -> voteService.createVote(null, 0, "[\"A\",\"B\"]", 7));
    }
}
