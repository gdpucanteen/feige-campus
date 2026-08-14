package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.entity.Vote;
import com.feige.service.domain.content.mapper.VoteMapper;
import com.feige.service.domain.content.service.impl.VoteServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 投票服务单元测试 — 纯Mockito
 *
 * 覆盖核心业务逻辑:
 *  - vote: Redis防重复投票/DB失败时Redis回滚/投票截止时间校验
 *  - createVote: 正常创建/默认截止时间7天
 */
@ExtendWith(MockitoExtension.class)
@Tag("unit")
class VoteServiceUnitTest extends MybatisPlusTestBase {

    @Mock private VoteMapper voteMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private SetOperations<String, String> setOperations;

    @InjectMocks
    private VoteServiceImpl voteService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(voteService, "baseMapper", voteMapper);
        ReflectionTestUtils.setField(voteService, "redisTemplate", redisTemplate);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
    }

    // ==================== vote ====================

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
        Vote vote = new Vote();
        vote.setDeadline(LocalDateTime.now().minusDays(1)); // 昨天
        when(voteMapper.selectById("vote001")).thenReturn(vote);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> voteService.vote("vote001", "user001"));
        assertTrue(ex.getMessage().contains("截止"));
    }

    @Test
    @DisplayName("vote-首次投票: Redis新增+DB更新+设置30天TTL")
    void vote_firstTime_success() {
        Vote vote = new Vote();
        vote.setDeadline(LocalDateTime.now().plusDays(7));
        when(voteMapper.selectById("vote001")).thenReturn(vote);
        when(setOperations.add("feige:vote:vote001", "user001")).thenReturn(1L);
        when(voteMapper.update(any(), any())).thenReturn(1); // lambdaUpdate → mapper.update

        assertDoesNotThrow(() -> voteService.vote("vote001", "user001"));

        verify(setOperations).add("feige:vote:vote001", "user001");
        verify(redisTemplate).expire(eq("feige:vote:vote001"), any());
    }

    @Test
    @DisplayName("vote-重复投票: Redis已存在不新增")
    void vote_alreadyVoted_noAction() {
        Vote vote = new Vote();
        vote.setDeadline(LocalDateTime.now().plusDays(7));
        when(voteMapper.selectById("vote001")).thenReturn(vote);
        when(setOperations.add("feige:vote:vote001", "user001")).thenReturn(0L); // 已存在

        assertDoesNotThrow(() -> voteService.vote("vote001", "user001"));

        // 不应更新DB
        verify(voteMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("vote-DB更新失败时Redis回滚(防永久标记已投票)")
    void vote_dbFailure_rollsBackRedis() {
        Vote vote = new Vote();
        vote.setDeadline(LocalDateTime.now().plusDays(7));
        when(voteMapper.selectById("vote001")).thenReturn(vote);
        when(setOperations.add("feige:vote:vote001", "user001")).thenReturn(1L);
        when(voteMapper.update(any(), any())).thenThrow(new RuntimeException("DB失败"));

        assertThrows(RuntimeException.class,
                () -> voteService.vote("vote001", "user001"));

        // 验证Redis已回滚
        verify(setOperations).remove("feige:vote:vote001", "user001");
    }

    @Test
    @DisplayName("vote-Redis返回null时安全处理(连接异常防护)")
    void vote_redisNull_safeHandling() {
        Vote vote = new Vote();
        vote.setDeadline(LocalDateTime.now().plusDays(7));
        when(voteMapper.selectById("vote001")).thenReturn(vote);
        when(setOperations.add("feige:vote:vote001", "user001")).thenReturn(null);

        // null时不应触发DB更新，也不应NPE
        assertDoesNotThrow(() -> voteService.vote("vote001", "user001"));
        verify(voteMapper, never()).update(any(), any());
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
    @DisplayName("createVote-null contentId时仍可创建(无校验)")
    void createVote_nullContentId_success() {
        when(voteMapper.insert(any(Vote.class))).thenReturn(1);
        Vote result = voteService.createVote(null, 0, "[\"A\",\"B\"]", 7);
        assertNotNull(result.getVoteId());
    }
}
