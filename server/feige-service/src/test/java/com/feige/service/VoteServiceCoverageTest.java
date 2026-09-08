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
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * VoteService 覆盖补齐：已投票列表查询、单选重复投票拒绝、
 * 单选成功写入内容级集合、事务回滚回调、createVote 全参数校验
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class VoteServiceCoverageTest extends MybatisPlusTestBase {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private SetOperations<String, String> setOps;
    @Mock private VoteMapper voteMapper;

    private VoteServiceImpl service;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        service = Mockito.spy(new VoteServiceImpl(redisTemplate));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "baseMapper", voteMapper);
    }

    private Vote vote(String voteId, String contentId, int isMultiple) {
        Vote v = new Vote();
        v.setVoteId(voteId);
        v.setContentId(contentId);
        v.setIsMultiple(isMultiple);
        v.setDeadline(LocalDateTime.now().plusDays(7));
        return v;
    }

    /**
     * BUG-13 修复后 vote 使用 Lua 原子脚本（返回 1=新投票/0=已投过/-1=单选拒绝），
     * 统一打桩 redisTemplate.execute
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void stubVoteScript(Long result) {
        when(redisTemplate.execute(any(org.springframework.data.redis.core.script.RedisScript.class),
                anyList(), any(Object[].class))).thenReturn(result);
    }

    @Test
    @DisplayName("getVotedVoteIds 应只返回已投票的项")
    void getVotedIds_filtersMembers() {
        Vote v1 = vote("v1", "c1", 1);
        Vote v2 = vote("v2", "c1", 1);
        doReturn(List.of(v1, v2)).when(service).getVotesByContentId("c1");
        when(setOps.isMember("feige:vote:v1", "u1")).thenReturn(true);
        when(setOps.isMember("feige:vote:v2", "u1")).thenReturn(false);

        List<String> voted = service.getVotedVoteIds("c1", "u1");
        assertEquals(List.of("v1"), voted);
    }

    @Test
    @DisplayName("单选投票已投过该帖子其他选项应拒绝(Lua返回-1)")
    void vote_singleChoiceAlreadyVotedRejected() {
        doReturn(vote("v2", "c1", 0)).when(service).getById("v2");
        stubVoteScript(-1L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.vote("v2", "u1"));
        assertTrue(ex.getMessage().contains("不可重复投票"));
    }

    @Test
    @DisplayName("单选投票成功应由Lua脚本原子写入内容级集合")
    void vote_singleChoiceSuccessWritesContentSet() {
        doReturn(vote("v1", "c1", 0)).when(service).getById("v1");
        stubVoteScript(1L);

        assertDoesNotThrow(() -> service.vote("v1", "u1"));
        // BUG-13: KEYS=[voteKey, contentVoteKey], ARGV=[userId, isMultiple, ttl] 原子交给 Lua
        verify(redisTemplate).execute(any(org.springframework.data.redis.core.script.RedisScript.class),
                eq(List.of("feige:vote:v1", "feige:vote:content:c1")),
                eq("u1"), eq("0"), anyString());
    }

    @Test
    @DisplayName("多选投票成功不写内容级集合")
    void vote_multiChoiceSkipsContentSet() {
        doReturn(vote("v1", "c1", 1)).when(service).getById("v1");
        stubVoteScript(1L);

        assertDoesNotThrow(() -> service.vote("v1", "u1"));
        verify(redisTemplate).execute(any(org.springframework.data.redis.core.script.RedisScript.class),
                eq(List.of("feige:vote:v1", "feige:vote:content:c1")),
                eq("u1"), eq("1"), anyString());
    }

    @Test
    @DisplayName("DB 更新失败且单选时应同时回滚内容级集合")
    void vote_dbFailureRollsBackContentSet() {
        doReturn(vote("v1", "c1", 0)).when(service).getById("v1");
        stubVoteScript(1L);
        when(voteMapper.update(isNull(), any())).thenThrow(new RuntimeException("db down"));

        assertThrows(RuntimeException.class, () -> service.vote("v1", "u1"));
        verify(setOps).remove("feige:vote:v1", "u1");
        verify(setOps).remove("feige:vote:content:c1", "u1");
    }

    @Test
    @DisplayName("事务回滚时应调用注册的回滚回调清理 Redis")
    void vote_transactionRollbackCallbackInvoked() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            doReturn(vote("v1", "c1", 0)).when(service).getById("v1");
            stubVoteScript(1L);

            service.vote("v1", "u1");

            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertFalse(syncs.isEmpty());
            syncs.get(0).afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            verify(setOps).remove("feige:vote:v1", "u1");
            verify(setOps).remove("feige:vote:content:c1", "u1");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("事务回滚回调中 Redis 异常应被吞掉")
    void vote_transactionRollbackCallbackRedisErrorSwallowed() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            doReturn(vote("v1", "c1", 0)).when(service).getById("v1");
            stubVoteScript(1L);

            service.vote("v1", "u1");
            when(setOps.remove(anyString(), anyString())).thenThrow(new RuntimeException("redis down"));

            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertDoesNotThrow(() -> syncs.get(0).afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("createVote 各参数校验分支")
    void createVote_validationBranches() {
        assertThrows(BusinessException.class, () -> service.createVote(null, 0, "选项", 7));
        assertThrows(BusinessException.class, () -> service.createVote("c1", 0, "  ", 7));
        assertThrows(BusinessException.class, () -> service.createVote("c1", 0, "x".repeat(501), 7));
        assertThrows(BusinessException.class, () -> service.createVote("c1", 2, "选项", 7));
        assertThrows(BusinessException.class, () -> service.createVote("c1", 0, "选项", 366));
        assertThrows(BusinessException.class, () -> service.createVote("c1", 0, "选项", -1));
    }

    @Test
    @DisplayName("createVote 合法参数应生成投票并入库")
    void createVote_successSaves() {
        doReturn(true).when(service).save(any(Vote.class));

        Vote created = service.createVote("c1", 1, "选项A", 3);
        assertNotNull(created.getVoteId());
        assertEquals("c1", created.getContentId());
        assertEquals(1, created.getIsMultiple());
        assertEquals(0, created.getTicketNum());
        assertNotNull(created.getDeadline());
        verify(service).save(any(Vote.class));
    }
}
