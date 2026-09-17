package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.PartyJoin;
import com.feige.service.domain.social.entity.PartyKind;
import com.feige.service.domain.social.mapper.PartyJoinMapper;
import com.feige.service.domain.social.mapper.PartyKindMapper;
import com.feige.service.domain.social.mapper.PartyMapper;
import com.feige.service.domain.social.service.impl.PartyServiceImpl;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PartyServiceImpl：创建/分页/详情/加入(全分支)/退出/分类/加入列表/权限/状态 全分支
 */
class PartyServiceCoverage2Test extends MybatisPlusTestBase {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private PartyKindMapper partyKindMapper;
    @Mock private PartyJoinMapper partyJoinMapper;
    @Mock private PartyMapper partyMapper;
    @Mock private UserService userService;
    @Mock private SetOperations<String, String> setOps;

    private PartyServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = spy(new PartyServiceImpl(redisTemplate, partyKindMapper, partyJoinMapper, userService));
        ReflectionTestUtils.setField(service, "baseMapper", partyMapper);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOps);
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void tearDown() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    private Party party(Integer id, Integer status, Integer num, Integer numJoin, Integer sexId, String userId) {
        return new Party().setId(id).setStatus(status).setNum(num).setNumJoin(numJoin)
                .setSexId(sexId).setUserId(userId).setTitle("title");
    }

    private void fireAfterCommit() {
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit);
    }

    private void stubParty(Party p) {
        doReturn(p).when(service).getById(p.getId().toString());
    }

    @Test
    void createParty_branches() {
        assertThrows(BusinessException.class, () -> service.createParty(new Party().setTitle("")));
        Party p = new Party().setTitle("t");
        service.createParty(p);
        assertEquals(0, p.getNumJoin());
        assertEquals(1, p.getStatus());
        verify(service).save(p);
    }

    @Test
    void pageParties_branches() {
        Page<Party> page = new Page<>(1, 10);
        doReturn(page).when(service).page(any(Page.class), any());
        service.pageParties(page, null);
        service.pageParties(page, 3);
        verify(service, times(2)).page(eq(page), any());
    }

    @Test
    void getPartyDetail_branches() {
        doReturn(null).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.getPartyDetail("p1"));
        Party p = party(1, 1, 10, 0, 0, "owner");
        doReturn(p).when(service).getById("p1");
        assertSame(p, service.getPartyDetail("p1"));
    }

    @Test
    void joinParty_notFoundStatusFull() {
        doReturn(null).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.joinParty("p1", "u1"));
        doReturn(party(1, 0, 10, 0, 0, "o")).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.joinParty("p1", "u1"));
        doReturn(party(1, 1, 2, 2, 0, "o")).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.joinParty("p1", "u1"));
    }

    @Test
    void joinParty_sexRestriction() {
        doReturn(party(1, 1, 10, 0, 1, "o")).when(service).getById("p1");
        when(userService.getPublicUserInfo("u1")).thenReturn(new User().setSex(2));
        assertThrows(BusinessException.class, () -> service.joinParty("p1", "u1"));
        doReturn(party(2, 1, 10, 0, 2, "o")).when(service).getById("p2");
        when(userService.getPublicUserInfo("u1")).thenReturn(new User().setSex(1));
        assertThrows(BusinessException.class, () -> service.joinParty("p2", "u1"));
        // 用户不存在 → 跳过性别校验
        doReturn(party(3, 1, 10, 0, 1, "o")).when(service).getById("p3");
        when(userService.getPublicUserInfo("u1")).thenReturn(null);
        when(partyJoinMapper.selectOne(any())).thenReturn(null);
        when(partyJoinMapper.insert(argThat((org.mockito.ArgumentMatcher<PartyJoin>) j -> j != null))).thenReturn(1);
        when(partyMapper.update(isNull(), any())).thenReturn(1);
        service.joinParty("p3", "u1");
        fireAfterCommit();
        verify(setOps).add("feige:party:join:p3", "u1");
    }

    @Test
    void joinParty_existingRejoinAndAlreadyJoined() {
        doReturn(party(1, 1, 10, 0, 0, "o")).when(service).getById("p1");
        PartyJoin rejoin = new PartyJoin().setId("1").setState(0);
        when(partyJoinMapper.selectOne(any())).thenReturn(rejoin);
        when(partyJoinMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.joinParty("p1", "u1"));
        when(partyJoinMapper.update(isNull(), any())).thenReturn(1);
        when(partyMapper.update(isNull(), any())).thenReturn(1);
        service.joinParty("p1", "u1");

        PartyJoin active = new PartyJoin().setId("2").setState(1);
        when(partyJoinMapper.selectOne(any())).thenReturn(active);
        assertThrows(BusinessException.class, () -> service.joinParty("p1", "u1"));
    }

    @Test
    void joinParty_newJoinDuplicateAndFullAfterCas() {
        doReturn(party(1, 1, 10, 0, 0, "o")).when(service).getById("p1");
        when(partyJoinMapper.selectOne(any())).thenReturn(null);
        when(partyJoinMapper.insert(argThat((org.mockito.ArgumentMatcher<PartyJoin>) j -> j != null)))
                .thenThrow(new DuplicateKeyException("dup"));
        assertThrows(BusinessException.class, () -> service.joinParty("p1", "u1"));

        when(partyJoinMapper.insert(argThat((org.mockito.ArgumentMatcher<PartyJoin>) j -> j != null))).thenReturn(1);
        when(partyMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.joinParty("p1", "u1"));

        // maxNum == 0 → 直接 +1 不校验
        doReturn(party(2, 1, 0, 0, 0, "o")).when(service).getById("p2");
        when(partyMapper.update(isNull(), any())).thenReturn(1);
        service.joinParty("p2", "u1");
    }

    @Test
    void leaveParty_branches() {
        doReturn(null).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.leaveParty("p1", "u1"));
        doReturn(party(1, 0, 10, 1, 0, "o")).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.leaveParty("p1", "u1"));
        doReturn(party(1, 2, 10, 1, 0, "o")).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.leaveParty("p1", "u1"));
        // 无加入记录 → 不减
        doReturn(party(1, 1, 10, 1, 0, "o")).when(service).getById("p1");
        when(partyJoinMapper.selectOne(any())).thenReturn(null);
        service.leaveParty("p1", "u1");
        verify(partyMapper, never()).update(isNull(), any());
        // 有记录 → 逻辑删 + 递减
        when(partyJoinMapper.selectOne(any())).thenReturn(new PartyJoin().setId("1").setState(1));
        // BUG-8修复: 仅当记录处于有效状态(state=1)时才执行逻辑删 CAS，CAS 命中才递减 num_join
        when(partyJoinMapper.update(isNull(), any())).thenReturn(1);
        service.leaveParty("p1", "u1");
        verify(partyJoinMapper).update(isNull(), any());
        verify(partyMapper).update(isNull(), any());
        fireAfterCommit();
        verify(setOps).remove("feige:party:join:p1", "u1");
    }

    @Test
    void kindListAndJoinList() {
        when(partyKindMapper.selectList(any())).thenReturn(Collections.singletonList(new PartyKind()));
        assertEquals(1, service.getKindList(null).size());
        assertEquals(1, service.getKindList(3).size());
        when(partyJoinMapper.selectList(any())).thenReturn(Arrays.asList(new PartyJoin(), new PartyJoin()));
        assertEquals(2, service.getJoinList("p1").size());
    }

    @Test
    void checkCanViewApplicants_branches() {
        doReturn(null).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.checkCanViewApplicants("p1", "u1"));
        doReturn(party(1, 1, 10, 0, 0, "owner")).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.checkCanViewApplicants("p1", "other"));
        service.checkCanViewApplicants("p1", "owner");
    }

    @Test
    void updateJoinState_branches() {
        doReturn(null).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.updateJoinState("p1", "u1", 1, "op"));
        doReturn(party(1, 1, 10, 0, 0, "owner")).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.updateJoinState("p1", "u1", 1, "other"));
        when(partyJoinMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.updateJoinState("p1", "u1", 1, "owner"));
        when(partyJoinMapper.update(isNull(), any())).thenReturn(1);
        service.updateJoinState("p1", "u1", 1, "owner");
        // state=0 → redis 移除 + 递减
        when(partyMapper.update(isNull(), any())).thenReturn(1);
        service.updateJoinState("p1", "u1", 0, "owner");
        fireAfterCommit();
        verify(setOps).remove("feige:party:join:p1", "u1");
        verify(partyMapper, times(1)).update(isNull(), any());
    }

    @Test
    void updatePartyStatus_branches() {
        doReturn(null).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.updatePartyStatus("p1", 1, "op"));
        doReturn(party(1, 1, 10, 0, 0, "owner")).when(service).getById("p1");
        assertThrows(BusinessException.class, () -> service.updatePartyStatus("p1", 1, "other"));
        assertThrows(BusinessException.class, () -> service.updatePartyStatus("p1", 5, "owner"));
        when(partyMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.updatePartyStatus("p1", 2, "owner"));
        when(partyMapper.update(isNull(), any())).thenReturn(1);
        service.updatePartyStatus("p1", 2, "owner");
    }

    @Test
    void myJoinsAndMyPosts() {
        doAnswer(inv -> {
            Page<PartyJoin> p = inv.getArgument(0);
            p.setRecords(Arrays.asList(
                    new PartyJoin().setPartyId("1").setState(1),
                    new PartyJoin().setPartyId("2").setState(1)));
            p.setTotal(2);
            return p;
        }).when(partyJoinMapper).selectPage(any(), any());
        when(partyMapper.selectByIds(anyList())).thenReturn(Arrays.asList(
                party(1, 1, 10, 1, 0, "o"), party(2, 1, 10, 1, 0, "o")));
        Page<Party> result = service.myJoins("u1", 1, 10);
        assertEquals(2, result.getRecords().size());
        // 空记录
        doAnswer(inv -> {
            Page<PartyJoin> p = inv.getArgument(0);
            p.setRecords(Collections.emptyList());
            p.setTotal(0);
            return p;
        }).when(partyJoinMapper).selectPage(any(), any());
        assertEquals(0, service.myJoins("u1", 1, 10).getRecords().size());

        Page<Party> myPage = new Page<>(1, 10);
        doReturn(myPage).when(service).page(any(Page.class), any());
        assertSame(myPage, service.myPosts("u1", 1, 10));
    }
}
