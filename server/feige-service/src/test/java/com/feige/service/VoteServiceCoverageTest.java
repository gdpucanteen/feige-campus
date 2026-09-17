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
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * VoteService 覆盖补齐：已投票列表查询(Redis miss 回源)、单选重复投票拒绝(Redis加速+DB守卫)、
 * 明细落库幂等(DIMC-04)、事务回滚回调、createVote 全参数校验
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class VoteServiceCoverageTest extends MybatisPlusTestBase {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private SetOperations<String, String> setOps;
    @Mock private VoteMapper voteMapper;
    @Mock private VoteResultMapper voteResultMapper;

    private VoteServiceImpl service;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        service = Mockito.spy(new VoteServiceImpl(redisTemplate, voteResultMapper));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "baseMapper", voteMapper);
        // DIMC-04: 明细落库默认成功；单选守卫默认无历史投票
        lenient().when(voteResultMapper.insert(any(VoteResult.class))).thenReturn(1);
        lenient().when(voteResultMapper.selectCount(any())).thenReturn(0L);
        lenient().when(voteMapper.update(any(), any())).thenReturn(1);
        lenient().doReturn(true).when(service).save(any(Vote.class));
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
     * BUG-13 修复后 vote 使用 Lua 原子脚本作 Redis 加速判定（返回 1=新投票/0=已投过/-1=单选拒绝），
     * DIMC-04 后 Redis 键丢失/异常时降级 DB 事实源，统一打桩 redisTemplate.execute
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void stubVoteScript(Long result) {
        when(redisTemplate.execute(any(org.springframework.data.redis.core.script.RedisScript.class),
                anyList(), any(Object[].class))).thenReturn(result);
    }

    @Test
    @DisplayName("getVotedVoteIds 应只返回已投票的项(Redis命中)")
    void getVotedIds_filtersMembers() {
        doReturn(List.of(vote("v1", "c1", 1), vote("v2", "c1", 1))).when(service).getVotesByContentId("c1");
        when(setOps.isMember("feige:vote:v1", "u1")).thenReturn(true);
        when(setOps.isMember("feige:vote:v2", "u1")).thenReturn(false);

        List<String> voted = service.getVotedVoteIds("c1", "u1");
        assertEquals(List.of("v1"), voted);
    }

    @Test
    @DisplayName("DIMC-04: getVotedVoteIds Redis miss 回源 bbs_voteresult 并回填")
    void getVotedIds_redisMissFallsBackToDb() {
        doReturn(List.of(vote("v1", "c1", 1), vote("v2", "c1", 1))).when(service).getVotesByContentId("c1");
        when(setOps.isMember(anyString(), anyString())).thenReturn(false);
        when(voteResultMapper.selectList(any())).thenReturn(List.of(new VoteResult().setVoteId("v2").setUserId("u1")));

        List<String> voted = service.getVotedVoteIds("c1", "u1");
        assertEquals(List.of("v2"), voted);
        verify(setOps).add("feige:vote:v2", "u1");
    }

    @Test
    @DisplayName("单选投票已投过该帖子其他选项应拒绝(Redis加速判定返回-1)")
    void vote_singleChoiceAlreadyVotedRejected() {
        doReturn(vote("v2", "c1", 0)).when(service).getById("v2");
        stubVoteScript(-1L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.vote("v2", "u1"));
        assertTrue(ex.getMessage().contains("不可重复投票"));
    }

    @Test
    @DisplayName("DIMC-04: 单选 Redis 键丢失 → DB 明细守卫拒绝(不可投第二选项)")
    void vote_singleChoice_redisLost_dbGuardRejects() {
        doReturn(vote("v2", "c1", 0)).when(service).getById("v2");
        stubVoteScript(null);
        when(voteResultMapper.selectCount(any())).thenReturn(1L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.vote("v2", "u1"));
        assertTrue(ex.getMessage().contains("不可重复投票"));
        verify(voteResultMapper, never()).insert(any(VoteResult.class));
    }

    @Test
    @DisplayName("DIMC-04: 明细落库撞唯一键应幂等返回且不加票数")
    void vote_duplicateInsert_idempotent() {
        doReturn(vote("v1", "c1", 1)).when(service).getById("v1");
        stubVoteScript(1L);
        when(voteResultMapper.insert(any(VoteResult.class)))
                .thenThrow(new DuplicateKeyException("uk_voteresult_vote_user"));

        assertDoesNotThrow(() -> service.vote("v1", "u1"));
        verify(voteMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("单选投票成功应镜像内容级集合(DIMC-04: 加速层)")
    void vote_singleChoiceSuccessWritesContentSet() {
        doReturn(vote("v1", "c1", 0)).when(service).getById("v1");
        stubVoteScript(1L);

        assertDoesNotThrow(() -> service.vote("v1", "u1"));
        // DIMC-04: KEYS=[voteKey, contentVoteKey] 加速判定 + 事实源明细 + 镜像
        verify(redisTemplate).execute(any(org.springframework.data.redis.core.script.RedisScript.class),
                eq(List.of("feige:vote:v1", "feige:vote:content:c1")),
                eq("u1"), eq("0"), anyString());
        verify(voteResultMapper).insert(any(VoteResult.class));
        verify(setOps).add("feige:vote:content:c1", "u1");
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
        verify(setOps, never()).add(eq("feige:vote:content:c1"), anyString());
    }

    @Test
    @DisplayName("DIMC-04: DB 更新失败不污染加速层(镜像在 DB 成功后才写)")
    void vote_dbFailure_noRedisMirror() {
        doReturn(vote("v1", "c1", 0)).when(service).getById("v1");
        stubVoteScript(1L);
        when(voteMapper.update(isNull(), any())).thenThrow(new RuntimeException("db down"));

        assertThrows(RuntimeException.class, () -> service.vote("v1", "u1"));
        verify(setOps, never()).add(anyString(), anyString());
    }

    @Test
    @DisplayName("事务回滚时应调用注册的回滚回调清理 Redis 镜像")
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
