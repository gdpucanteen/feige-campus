package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.PartyJoin;
import com.feige.service.domain.social.mapper.PartyJoinMapper;
import com.feige.service.domain.social.mapper.PartyKindMapper;
import com.feige.service.domain.social.mapper.PartyMapper;
import com.feige.service.domain.social.service.impl.PartyServiceImpl;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PartyServiceImpl 剩余缺口覆盖
 * 覆盖: joinParty 性别限制/已加入/被踢重入CAS失败/并发重复/人数已满CAS失败/无限制,
 *       leaveParty 结束状态/无记录不递减, checkCanViewApplicants 越权,
 *       updateJoinState 状态位与踢出Redis, myJoins 顺序与空页
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PartyServiceImplCoverageTest extends MybatisPlusTestBase {
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private SetOperations<String, String> setOperations;
    @Mock private PartyKindMapper partyKindMapper;
    @Mock private PartyJoinMapper partyJoinMapper;
    @Mock private UserService userService;
    @Mock private PartyMapper mapper;

    private PartyServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PartyServiceImpl(redisTemplate, partyKindMapper, partyJoinMapper, userService);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
    }

    private Party party(Integer id, Integer num, Integer numJoin, Integer sexId, Integer status, String userId) {
        return new Party().setId(id).setNum(num).setNumJoin(numJoin).setSexId(sexId).setStatus(status).setUserId(userId);
    }

    private void initTx() {
        TransactionSynchronizationManager.initSynchronization();
    }

    private void commitTx() {
        try {
            for (org.springframework.transaction.support.TransactionSynchronization s :
                    TransactionSynchronizationManager.getSynchronizations()) {
                s.afterCommit();
            }
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void joinParty_sexRestrictionsRejectWrongGender() {
        when(mapper.selectById("1")).thenReturn(party(1, 10, 1, 1, 1, "owner"));
        when(userService.getPublicUserInfo("girl")).thenReturn(new User().setSex(2));
        assertThrows(BusinessException.class, () -> service.joinParty("1", "girl"));

        when(mapper.selectById("1")).thenReturn(party(1, 10, 1, 2, 1, "owner"));
        when(userService.getPublicUserInfo("boy")).thenReturn(new User().setSex(1));
        assertThrows(BusinessException.class, () -> service.joinParty("1", "boy"));
    }

    @Test
    void joinParty_unknownUserAllowedAndMissingPartyRejected() {
        when(mapper.selectById("1")).thenReturn(party(1, 10, 1, 1, 1, "owner"));
        when(userService.getPublicUserInfo("ghost")).thenReturn(null);
        when(partyJoinMapper.selectOne(any())).thenReturn(null);
        when(partyJoinMapper.insert(any(PartyJoin.class))).thenReturn(1);
        when(mapper.update(isNull(), any())).thenReturn(1);
        initTx();
        service.joinParty("1", "ghost");
        commitTx();
        verify(setOperations).add("feige:party:join:1", "ghost");

        when(mapper.selectById("99")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.joinParty("99", "u"));
    }

    @Test
    void joinParty_closedOrFullPartyRejected() {
        when(mapper.selectById("2")).thenReturn(party(2, 10, 1, 0, 0, "o"));
        assertThrows(BusinessException.class, () -> service.joinParty("2", "u"));
        when(mapper.selectById("3")).thenReturn(party(3, 2, 2, 0, 1, "o"));
        assertThrows(BusinessException.class, () -> service.joinParty("3", "u"));
    }

    @Test
    void joinParty_kickedUserCasFailureAndAlreadyJoined() {
        when(mapper.selectById("1")).thenReturn(party(1, 10, 1, 0, 1, "owner"));
        PartyJoin kicked = new PartyJoin().setId("k1").setState(0);
        when(partyJoinMapper.selectOne(any())).thenReturn(kicked);
        when(partyJoinMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));

        kicked.setState(1);
        when(partyJoinMapper.selectOne(any())).thenReturn(kicked);
        assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));
    }

    @Test
    void joinParty_duplicateKeyOnInsertMapsToAlreadyJoined() {
        when(mapper.selectById("1")).thenReturn(party(1, 0, 0, 0, 1, "owner"));
        when(partyJoinMapper.selectOne(any())).thenReturn(null);
        doThrow(new org.springframework.dao.DuplicateKeyException("dup"))
                .when(partyJoinMapper).insert(any(PartyJoin.class));
        assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));
    }

    @Test
    void joinParty_maxNumCasFailureRollsBack() {
        when(mapper.selectById("1")).thenReturn(party(1, 5, 4, 0, 1, "owner"));
        when(partyJoinMapper.selectOne(any())).thenReturn(null);
        when(partyJoinMapper.insert(any(PartyJoin.class))).thenReturn(1);
        when(mapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));
    }

    @Test
    void leaveParty_endedOrMissingRecordBranches() {
        when(mapper.selectById("1")).thenReturn(party(1, 10, 1, 0, 0, "o"));
        assertThrows(BusinessException.class, () -> service.leaveParty("1", "u"));
        when(mapper.selectById("1")).thenReturn(party(1, 10, 1, 0, 2, "o"));
        assertThrows(BusinessException.class, () -> service.leaveParty("1", "u"));
        when(mapper.selectById("1")).thenReturn(party(1, 10, 1, 0, 1, "o"));
        when(partyJoinMapper.selectOne(any())).thenReturn(null);
        initTx();
        service.leaveParty("1", "u");
        commitTx();
        verify(mapper, never()).update(isNull(), any());
    }

    @Test
    void checkCanViewApplicants_permissions() {
        when(mapper.selectById("1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.checkCanViewApplicants("1", "u"));
        when(mapper.selectById("1")).thenReturn(party(1, 1, 1, 0, 1, "owner"));
        assertThrows(BusinessException.class, () -> service.checkCanViewApplicants("1", "other"));
        assertDoesNotThrow(() -> service.checkCanViewApplicants("1", "owner"));
    }

    @Test
    void updateJoinState_permissionsAndKickFlow() {
        when(mapper.selectById("1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.updateJoinState("1", "u", 1, "op"));
        when(mapper.selectById("1")).thenReturn(party(1, 1, 1, 0, 1, "owner"));
        assertThrows(BusinessException.class, () -> service.updateJoinState("1", "u", 1, "intruder"));
        when(partyJoinMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.updateJoinState("1", "u", 1, "owner"));
        when(partyJoinMapper.update(isNull(), any())).thenReturn(1);
        initTx();
        service.updateJoinState("1", "u", 0, "owner");
        commitTx();
        verify(setOperations).remove("feige:party:join:1", "u");
        verify(mapper, atLeastOnce()).update(isNull(), any());
    }

    @Test
    void myJoins_ordersPartiesAndHandlesMissing() {
        Page<PartyJoin> joinPage = new Page<>(1, 10);
        joinPage.setRecords(List.of(new PartyJoin().setPartyId("1"), new PartyJoin().setPartyId("2")));
        joinPage.setTotal(2);
        when(partyJoinMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<PartyJoin> p = inv.getArgument(0);
            p.setRecords(joinPage.getRecords());
            p.setTotal(2);
            return p;
        });
        when(mapper.selectByIds(any())).thenReturn(List.of(party(1, 1, 1, 0, 1, "o")));
        Page<Party> result = service.myJoins("u", 1, 10);
        assertEquals(1, result.getRecords().size());
        assertEquals(1, result.getRecords().get(0).getId());

        doAnswer(inv -> {
            Page<PartyJoin> p = inv.getArgument(0);
            p.setRecords(List.of());
            return p;
        }).when(partyJoinMapper).selectPage(any(), any());
        assertEquals(0, service.myJoins("u", 1, 10).getTotal());
    }
}
