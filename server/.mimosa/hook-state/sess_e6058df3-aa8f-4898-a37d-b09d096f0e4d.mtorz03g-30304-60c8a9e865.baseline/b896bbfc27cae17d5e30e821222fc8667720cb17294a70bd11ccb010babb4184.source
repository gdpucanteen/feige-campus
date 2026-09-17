package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PartyServiceCoverageTest extends MybatisPlusTestBase {
    @Mock PartyMapper mapper;
    @Mock PartyJoinMapper joinMapper;
    @Mock PartyKindMapper kindMapper;
    @Mock StringRedisTemplate redis;
    @Mock SetOperations<String, String> sets;
    @Mock UserService users;
    private PartyServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PartyServiceImpl(redis, kindMapper, joinMapper, users);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        when(redis.opsForSet()).thenReturn(sets);
        when(mapper.selectPage(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        when(joinMapper.selectPage(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void createAndQueryPartyValidateFieldsAndApplyFilters() {
        assertThrows(BusinessException.class, () -> service.createParty(new Party().setTitle(" ")));
        Party party = new Party().setId(1).setTitle("hiking").setSchoolId(2).setUserId("owner");
        service.createParty(party);
        assertEquals(1, party.getStatus());
        assertEquals(0, party.getNumJoin());
        verify(mapper).insert(party);

        Page<Party> page = new Page<>(1, 10);
        service.pageParties(page, 2);
        verify(mapper).selectPage(eq(page), any());
        when(mapper.selectById("1")).thenReturn(party);
        assertSame(party, service.getPartyDetail("1"));
        when(mapper.selectById("2")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.getPartyDetail("2"));
    }

    @Test
    void joinPartyEnforcesStateCapacitySexAndDuplicateRules() {
        when(mapper.selectById("1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));

        Party closed = new Party().setId(1).setStatus(0);
        when(mapper.selectById("1")).thenReturn(closed);
        assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));

        Party full = new Party().setId(1).setStatus(1).setNum(2).setNumJoin(2);
        when(mapper.selectById("1")).thenReturn(full);
        assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));

        Party gender = new Party().setId(1).setStatus(1).setSexId(1).setNum(5).setNumJoin(0);
        when(mapper.selectById("1")).thenReturn(gender);
        when(users.getPublicUserInfo("u")).thenReturn(new User().setSex(2));
        assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));

        PartyJoin existing = new PartyJoin().setId("j").setState(1);
        when(users.getPublicUserInfo("u")).thenReturn(new User().setSex(1));
        when(joinMapper.selectOne(any())).thenReturn(existing);
        assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));

        when(joinMapper.selectOne(any())).thenReturn(null);
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.joinParty("1", "u");
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
        verify(joinMapper).insert(argThat((PartyJoin j) ->
                "1".equals(j.getPartyId()) && "u".equals(j.getUserId())));
        verify(sets).add("feige:party:join:1", "u");
    }

    @Test
    void leaveAndJoinStateOperationsUseCasAndPermissions() {
        Party party = new Party().setId(1).setUserId("owner").setStatus(1).setNumJoin(1);
        when(mapper.selectById("1")).thenReturn(party);
        PartyJoin joined = new PartyJoin().setPartyId("1").setUserId("u").setState(1);
        when(joinMapper.selectOne(any())).thenReturn(joined);
        when(joinMapper.update(isNull(), any())).thenReturn(1);
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.leaveParty("1", "u");
        service.updateJoinState("1", "u", 0, "owner");
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
        verify(sets, times(2)).remove("feige:party:join:1", "u");

        assertThrows(BusinessException.class, () -> service.updateJoinState("1", "u", 1, "other"));
        when(joinMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.updateJoinState("1", "u", 1, "owner"));
        assertThrows(BusinessException.class, () -> service.checkCanViewApplicants("1", "other"));
        assertDoesNotThrow(() -> service.checkCanViewApplicants("1", "owner"));
    }

    @Test
    void statusKindsJoinListsAndAggregatesCoverEmptyAndNonEmptyBranches() {
        when(mapper.update(isNull(), any())).thenReturn(1);
        Party party = new Party().setId(1).setUserId("owner").setStatus(1);
        when(mapper.selectById("1")).thenReturn(party);
        service.updatePartyStatus("1", 2, "owner");
        assertThrows(BusinessException.class, () -> service.updatePartyStatus("1", 9, "owner"));
        assertThrows(BusinessException.class, () -> service.updatePartyStatus("1", 1, "other"));

        when(kindMapper.selectList(any())).thenReturn(List.of(new PartyKind().setKindId(1)));
        assertEquals(1, service.getKindList(2).size());
        when(joinMapper.selectList(any())).thenReturn(List.of(new PartyJoin()));
        assertEquals(1, service.getJoinList("1").size());

        Page<PartyJoin> joins = new Page<>(1, 10);
        joins.setRecords(List.of(new PartyJoin().setPartyId("1").setUserId("u")));
        when(joinMapper.selectPage(any(), any())).thenAnswer(invocation -> {
            Page<PartyJoin> target = invocation.getArgument(0);
            target.setRecords(joins.getRecords());
            target.setTotal(joins.getTotal());
            return target;
        });
        when(mapper.selectByIds(anyCollection())).thenReturn(List.of(party));
        assertEquals(1, service.myJoins("u", 1, 10).getRecords().size());
        assertSame(service.myPosts("owner", 1, 10).getClass(), Page.class);
        assertSame(service.search("hike", 1, 2, 1, 10).getClass(), Page.class);

        when(mapper.selectMaps(any())).thenReturn(List.of(Map.of("total", 7)));
        assertEquals(7, service.totalPeople(2));
        when(mapper.selectMaps(any())).thenReturn(List.of());
        assertEquals(0, service.totalPeople(null));
    }

    @Test
    void autoEndExpiredPartiesReturnsOnEmptyAndUpdatesBatch() {
        Party expired = new Party().setId(1).setStatus(1);
        when(mapper.selectList(any())).thenReturn(List.of(), List.of(expired));
        service.autoEndExpiredParties();
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.autoEndExpiredParties();
        verify(mapper).update(isNull(), any());
    }
}
