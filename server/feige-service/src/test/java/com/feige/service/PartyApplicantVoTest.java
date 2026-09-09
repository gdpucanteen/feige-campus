package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.PartyJoin;
import com.feige.service.domain.social.mapper.PartyJoinMapper;
import com.feige.service.domain.social.mapper.PartyKindMapper;
import com.feige.service.domain.social.mapper.PartyMapper;
import com.feige.service.domain.social.service.PartyService.PartyApplicantVO;
import com.feige.service.domain.social.service.impl.PartyServiceImpl;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

/**
 * PM-social P1-6(BUG-17): 组局报名名单联表昵称头像 —
 * 批量查询防 N+1 / 注销·封禁·缺失用户降级显示 / 权限校验行为不变。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PartyApplicantVoTest extends MybatisPlusTestBase {
    @Mock PartyMapper mapper;
    @Mock PartyJoinMapper joinMapper;
    @Mock PartyKindMapper kindMapper;
    @Mock StringRedisTemplate redis;
    @Mock UserService users;
    private PartyServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PartyServiceImpl(redis, kindMapper, joinMapper, users);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    private PartyJoin join(String id, String userId, int state) {
        return new PartyJoin().setId(id).setPartyId("p1").setUserId(userId)
                .setState(state).setJoinTime(LocalDateTime.of(2026, 1, 1, 10, 0));
    }

    private User user(String userId, String nickName, int userState) {
        User u = new User().setUserId(userId).setNickName(nickName)
                .setHeadimgUrl("oss://avatar/" + userId + ".png").setSex(1);
        u.setUserState(userState);
        return u;
    }

    @Test
    @DisplayName("报名名单联表返回昵称/头像，且一次批量查询防 N+1")
    void enrichesApplicantsWithSingleBatchUserQuery() {
        when(joinMapper.selectList(any())).thenReturn(List.of(
                join("j1", "u1", 1), join("j2", "u2", 2)));
        when(users.listByIds(anyCollection())).thenReturn(List.of(
                user("u1", "小明", 0), user("u2", "小红", 0)));

        List<PartyApplicantVO> result = service.getJoinList("p1");

        assertEquals(2, result.size());
        PartyApplicantVO first = result.get(0);
        assertEquals("j1", first.id());
        assertEquals("u1", first.userId());
        assertEquals(1, first.state());
        assertEquals(LocalDateTime.of(2026, 1, 1, 10, 0), first.joinTime());
        assertEquals("小明", first.nickName());
        assertEquals("oss://avatar/u1.png", first.headimgUrl());
        assertEquals(1, first.sex());
        assertEquals("小红", result.get(1).nickName());

        // 防 N+1：无论报名人数多少，user 表只批量查一次，且携带全部去重后的 userId
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<String>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(users, times(1)).listByIds(captor.capture());
        assertEquals(java.util.Set.of("u1", "u2"), java.util.Set.copyOf(captor.getValue()));
    }

    @Test
    @DisplayName("注销(3/4)/封禁(2)/用户缺失降级显示，禁言(1)仍展示真实昵称")
    void degradesDeactivatedBannedAndMissingUsers() {
        when(joinMapper.selectList(any())).thenReturn(List.of(
                join("j1", "uNormal", 1),
                join("j2", "uMuted", 1),
                join("j3", "uBanned", 1),
                join("j4", "uCooling", 2),
                join("j5", "uDeleted", 2),
                join("j6", "uGhost", 1)));
        when(users.listByIds(anyCollection())).thenReturn(List.of(
                user("uNormal", "正常用户", 0),
                user("uMuted", "禁言用户", 1),
                user("uBanned", "违规用户", 2),
                user("uCooling", "冷静期用户", 3),
                user("uDeleted", "已删用户", 4)));

        List<PartyApplicantVO> result = service.getJoinList("p1");

        assertEquals("正常用户", result.get(0).nickName());
        assertNotNull(result.get(0).headimgUrl());

        assertEquals("禁言用户", result.get(1).nickName());

        assertEquals("账号已封禁", result.get(2).nickName());
        assertNull(result.get(2).headimgUrl());
        assertNull(result.get(2).sex());

        assertEquals("已注销用户", result.get(3).nickName());
        assertNull(result.get(3).headimgUrl());

        assertEquals("已注销用户", result.get(4).nickName());
        assertNull(result.get(4).headimgUrl());

        // 用户记录缺失（物理清理/脏数据）同样降级，不抛异常
        assertEquals("已注销用户", result.get(5).nickName());
        assertNull(result.get(5).headimgUrl());
    }

    @Test
    @DisplayName("空名单直接返回且不触发用户查询；userId 为空的记录安全降级")
    void skipsUserQueryOnEmptyListAndHandlesNullUserId() {
        when(joinMapper.selectList(any())).thenReturn(List.of());
        assertTrue(service.getJoinList("p1").isEmpty());
        verify(users, never()).listByIds(anyCollection());

        when(joinMapper.selectList(any())).thenReturn(List.of(join("j1", null, 1)));
        List<PartyApplicantVO> result = service.getJoinList("p1");
        assertEquals(1, result.size());
        assertEquals("已注销用户", result.get(0).nickName());
        verify(users, never()).listByIds(anyCollection());
    }

    @Test
    @DisplayName("权限校验行为不变 — 仅创建者可查看报名名单")
    void checkCanViewApplicantsStillOwnerOnly() {
        Party party = new Party().setId(1).setUserId("owner");
        when(mapper.selectById("1")).thenReturn(party);
        assertThrows(BusinessException.class, () -> service.checkCanViewApplicants("1", "other"));
        assertDoesNotThrow(() -> service.checkCanViewApplicants("1", "owner"));
    }
}
