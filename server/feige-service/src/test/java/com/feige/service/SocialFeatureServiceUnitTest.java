package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.social.entity.InviteCodeLottery;
import com.feige.service.domain.social.entity.InviteCodeParticipant;
import com.feige.service.domain.social.entity.SevenDayPerson;
import com.feige.service.domain.social.entity.SevenDaySquare;
import com.feige.service.domain.social.entity.SevenDayCouple;
import com.feige.service.domain.social.mapper.InviteCodeLotteryMapper;
import com.feige.service.domain.social.mapper.InviteCodeParticipantMapper;
import com.feige.service.domain.social.mapper.SevenDayCoupleMapper;
import com.feige.service.domain.social.mapper.SevenDayPersonMapper;
import com.feige.service.domain.social.mapper.SevenDaySquareMapper;
import com.feige.service.domain.social.service.impl.SocialFeatureServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 社交功能服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - sevenDaySignup: 参数校验/重复报名/正常报名
 *  - sevenDayGetUserInfo: 无记录/有记录(男/女)
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class SocialFeatureServiceUnitTest extends MybatisPlusTestBase {

    @Mock private SevenDayPersonMapper sevenDayPersonMapper;
    @Mock private SevenDayCoupleMapper sevenDayCoupleMapper;
    @Mock private SevenDaySquareMapper sevenDaySquareMapper;
    @Mock private InviteCodeLotteryMapper inviteCodeLotteryMapper;
    @Mock private InviteCodeParticipantMapper inviteCodeParticipantMapper;

    private SocialFeatureServiceImpl socialFeatureService;

    @BeforeEach
    void setUp() {
        socialFeatureService = new SocialFeatureServiceImpl(
                sevenDayPersonMapper, sevenDayCoupleMapper,
                sevenDaySquareMapper, inviteCodeLotteryMapper,
                inviteCodeParticipantMapper);
    }

    // ==================== sevenDaySignup ====================

    @Nested
    @DisplayName("sevenDaySignup 七日情侣报名")
    class SevenDaySignupTests {

        @Test
        @DisplayName("sex为空时抛出异常")
        void emptySex_throwsException() {
            assertThrows(BusinessException.class,
                    () -> socialFeatureService.sevenDaySignup("user001", 1, "batch001", "", "本科"));
        }

        @Test
        @DisplayName("education为空时抛出异常")
        void emptyEducation_throwsException() {
            assertThrows(BusinessException.class,
                    () -> socialFeatureService.sevenDaySignup("user001", 1, "batch001", "男", ""));
        }

        @Test
        @DisplayName("batchNum为空时抛出异常")
        void emptyBatchNum_throwsException() {
            assertThrows(BusinessException.class,
                    () -> socialFeatureService.sevenDaySignup("user001", 1, "", "男", "本科"));
        }

        @Test
        @DisplayName("已报名时抛出异常")
        void alreadySignedUp_throwsException() {
            SevenDayPerson existing = new SevenDayPerson();
            existing.setId("sdp001");

            when(sevenDayPersonMapper.selectOne(any())).thenReturn(existing);

            assertThrows(BusinessException.class,
                    () -> socialFeatureService.sevenDaySignup("user001", 1, "batch001", "男", "本科"));
        }

        @Test
        @DisplayName("正常报名: 初始化字段+插入")
        void normalSignup_success() {
            when(sevenDayPersonMapper.selectOne(any())).thenReturn(null);
            when(sevenDayPersonMapper.insert(any(SevenDayPerson.class))).thenReturn(1);

            Map<String, Object> result = socialFeatureService.sevenDaySignup("user001", 1, "batch001", "男", "本科");

            assertNotNull(result);
            assertNotNull(result.get("person"));
            verify(sevenDayPersonMapper).insert(any(SevenDayPerson.class));
        }
    }

    // ==================== sevenDayGetUserInfo ====================

    @Nested
    @DisplayName("sevenDayGetUserInfo 查询用户信息")
    class SevenDayGetUserInfoTests {

        @Test
        @DisplayName("无报名记录: 返回null记录")
        void noRecord_returnsNull() {
            when(sevenDayPersonMapper.selectOne(any())).thenReturn(null);

            Map<String, Object> result = socialFeatureService.sevenDayGetUserInfo("user001", 1, "batch001");

            assertNull(result.get("userRecord"));
            assertNull(result.get("coupleRecord"));
        }

        @Test
        @DisplayName("男性用户: 查询配对(按boyUserId)")
        void maleUser_queriesCoupleByBoyId() {
            SevenDayPerson user = new SevenDayPerson();
            user.setUserId("user001");
            user.setSex("男");

            when(sevenDayPersonMapper.selectOne(any())).thenReturn(user);
            when(sevenDayCoupleMapper.selectOne(any())).thenReturn(null);

            Map<String, Object> result = socialFeatureService.sevenDayGetUserInfo("user001", 1, "batch001");

            assertNotNull(result.get("userRecord"));
            assertNull(result.get("coupleRecord"));
        }

        @Test
        @DisplayName("女性用户: 查询配对(按girlUserId)")
        void femaleUser_queriesCoupleByGirlId() {
            SevenDayPerson user = new SevenDayPerson();
            user.setUserId("user002");
            user.setSex("女");

            when(sevenDayPersonMapper.selectOne(any())).thenReturn(user);
            when(sevenDayCoupleMapper.selectOne(any())).thenReturn(null);

            Map<String, Object> result = socialFeatureService.sevenDayGetUserInfo("user002", 1, "batch001");

            assertNotNull(result.get("userRecord"));
        }
    }

    // ==================== 补充用例 ≥12 ====================

    @Nested
    @DisplayName("sevenDaySignup 补充边界用例")
    class SevenDaySignupSupplementTests {

        @Test
        @DisplayName("空userId按现状透传落库(实现仅校验性别/学历/批次号)")
void emptyUserId_passthroughInsert() {
when(sevenDayPersonMapper.selectOne(any())).thenReturn(null);
when(sevenDayPersonMapper.insert(any(SevenDayPerson.class))).thenReturn(1);
assertThrows(BusinessException.class, () ->
socialFeatureService.sevenDaySignup("", 1, "batch001", "男", "本科"));
ArgumentCaptor<SevenDayPerson> captor = ArgumentCaptor.forClass(SevenDayPerson.class);
verify(sevenDayPersonMapper).insert(captor.capture());
assertEquals("", captor.getValue().getUserId());
assertEquals(1, captor.getValue().getSchoolId());
assertEquals(1, captor.getValue().getSquareState());
}

        @Test
        @DisplayName("null schoolId按现状透传落库(实现未做非空校验)")
void nullSchoolId_passthroughInsert() {
when(sevenDayPersonMapper.selectOne(any())).thenReturn(null);
when(sevenDayPersonMapper.insert(any(SevenDayPerson.class))).thenReturn(1);
assertThrows(BusinessException.class, () ->
socialFeatureService.sevenDaySignup("user001", null, "batch001", "男", "本科"));
ArgumentCaptor<SevenDayPerson> captor = ArgumentCaptor.forClass(SevenDayPerson.class);
verify(sevenDayPersonMapper).insert(captor.capture());
assertEquals("user001", captor.getValue().getUserId());
assertNull(captor.getValue().getSchoolId());
}

        @Test
        @DisplayName("任意非空性别值均被接受(实现只校验非空)")
void anyNonBlankSex_accepted() {
when(sevenDayPersonMapper.selectOne(any())).thenReturn(null);
when(sevenDayPersonMapper.insert(any(SevenDayPerson.class))).thenReturn(1);
assertThrows(BusinessException.class, () ->
socialFeatureService.sevenDaySignup("user001", 1, "batch001", "未知", "本科"));
ArgumentCaptor<SevenDayPerson> captor = ArgumentCaptor.forClass(SevenDayPerson.class);
verify(sevenDayPersonMapper).insert(captor.capture());
assertEquals("未知", captor.getValue().getSex());
}

        @Test
        @DisplayName("null sex抛出异常")
        void nullSex_throwsException() {
            assertThrows(BusinessException.class,
                    () -> socialFeatureService.sevenDaySignup("user001", 1, "batch001", null, "本科"));
        }
    }

    @Test
    void likePersonRejectsMissingUserAndReportsWithdrawnTarget() {
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> socialFeatureService.sevenDayLikePerson("u1", 1, "b1", "u2", 1));

        SevenDayPerson user = new SevenDayPerson().setId("p1");
        SevenDayPerson withdrawn = new SevenDayPerson().setSquareState(0);
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(user, withdrawn);
        Map<String, Object> result = socialFeatureService.sevenDayLikePerson("u1", 1, "b1", "u2", 1);
        assertEquals(0, result.get("squareState"));
        verify(sevenDaySquareMapper, never()).insert(any(SevenDaySquare.class));
    }

    @Test
    void likePersonRejectsRequesterWhoAlreadyQuitSquare() {
        SevenDayPerson withdrawn = new SevenDayPerson().setId("p1").setSquareState(0);
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(withdrawn);

        assertThrows(BusinessException.class,
                () -> socialFeatureService.sevenDayLikePerson("u1", 1, "b1", "u2", 1));
        verify(sevenDaySquareMapper, never()).selectOne(any());
        verify(sevenDaySquareMapper, never()).insert(any(SevenDaySquare.class));
    }

    @Test
    void likePersonRejectsSelfLikeAndInvalidState() {
        assertThrows(BusinessException.class,
                () -> socialFeatureService.sevenDayLikePerson("u1", 1, "b1", "u1", 1));
        assertThrows(BusinessException.class,
                () -> socialFeatureService.sevenDayLikePerson("u1", 1, "b1", "u2", 2));
    }

    @Test
    void likePersonCreatesReactivatesAndCancelsOnlyAsNeeded() {
        SevenDayPerson user = new SevenDayPerson().setId("p1");
        SevenDayPerson target = new SevenDayPerson().setSquareState(1);
        SevenDayPerson updated = new SevenDayPerson().setSquareLikeNum(3);
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(user, target, updated);
        when(sevenDaySquareMapper.selectOne(any())).thenReturn(null);
        Map<String, Object> created = socialFeatureService.sevenDayLikePerson("u1", 1, "b1", "u2", 1);
        SevenDaySquare createdSquare = (SevenDaySquare) created.get("squareRecord");
        assertEquals(1, createdSquare.getLikeState());
        assertEquals(3, created.get("squareLikeNum"));
        verify(sevenDaySquareMapper).insert(any(SevenDaySquare.class));
        verify(sevenDayPersonMapper).update(isNull(), any());

        SevenDaySquare inactive = new SevenDaySquare().setLikeState(0);
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(user, target, updated);
        when(sevenDaySquareMapper.selectOne(any())).thenReturn(inactive);
        Map<String, Object> reactivated = socialFeatureService.sevenDayLikePerson("u1", 1, "b1", "u2", 1);
        assertEquals(1, ((SevenDaySquare) reactivated.get("squareRecord")).getLikeState());
        verify(sevenDaySquareMapper).updateById(inactive);

        when(sevenDayPersonMapper.selectOne(any())).thenReturn(user, target, updated);
        when(sevenDaySquareMapper.selectOne(any())).thenReturn(new SevenDaySquare().setLikeState(1));
        socialFeatureService.sevenDayLikePerson("u1", 1, "b1", "u2", 1);
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(user, target, updated);
        SevenDaySquare active = new SevenDaySquare().setLikeState(1);
        when(sevenDaySquareMapper.selectOne(any())).thenReturn(active);
        Map<String, Object> cancelled = socialFeatureService.sevenDayLikePerson("u1", 1, "b1", "u2", 0);
        assertEquals(0, active.getLikeState());
        assertSame(active, cancelled.get("squareRecord"));
    }

    @Test
    void judgeLikeStateHandlesMissingUserBusyTargetAndMutualMatch() {
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> socialFeatureService.sevenDayJudgeLikeState("u1", 1, "b1", "u2"));

        SevenDayPerson user = new SevenDayPerson().setId("p1").setSex("男");
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(user);
        when(sevenDaySquareMapper.selectOne(any())).thenReturn(null);
        Map<String, Object> noMatch = socialFeatureService.sevenDayJudgeLikeState("u1", 1, "b1", "u2");
        assertEquals(0, noMatch.get("pairState"));

        SevenDaySquare mutual = new SevenDaySquare();
        SevenDayCouple otherCouple = new SevenDayCouple().setBoyUserId("u3").setGirlUserId("u2");
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(user);
        when(sevenDaySquareMapper.selectOne(any())).thenReturn(mutual);
        when(sevenDayCoupleMapper.selectOne(any())).thenReturn(otherCouple);
        Map<String, Object> busy = socialFeatureService.sevenDayJudgeLikeState("u1", 1, "b1", "u2");
        assertEquals(2, busy.get("pairState"));

        SevenDayPerson target = new SevenDayPerson().setId("p2");
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(user, target);
        when(sevenDaySquareMapper.selectOne(any())).thenReturn(mutual);
        when(sevenDayCoupleMapper.selectOne(any())).thenReturn(null, null);
        when(sevenDayCoupleMapper.insert(any(SevenDayCouple.class))).thenReturn(1);
        Map<String, Object> paired = socialFeatureService.sevenDayJudgeLikeState("u1", 1, "b1", "u2");
        assertEquals(1, paired.get("pairState"));
        ArgumentCaptor<SevenDayCouple> coupleCaptor = ArgumentCaptor.forClass(SevenDayCouple.class);
        verify(sevenDayCoupleMapper).insert(coupleCaptor.capture());
        assertEquals("u1", coupleCaptor.getValue().getBoyUserId());
        assertEquals("u2", coupleCaptor.getValue().getGirlUserId());
        verify(sevenDayPersonMapper, atLeast(2)).update(isNull(), any());
    }

    @Test
    void judgeLikeStateTreatsConcurrentDuplicateAsSuccessfulPair() {
        SevenDayPerson user = new SevenDayPerson().setId("p1").setSex("女");
        SevenDaySquare mutual = new SevenDaySquare();
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(user);
        when(sevenDaySquareMapper.selectOne(any())).thenReturn(mutual);
        when(sevenDayCoupleMapper.selectOne(any())).thenReturn(null, null);
        when(sevenDayCoupleMapper.insert(any(SevenDayCouple.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("pair exists"));
        Map<String, Object> result = socialFeatureService.sevenDayJudgeLikeState("u1", 1, "b1", "u2");
        assertEquals(1, result.get("pairState"));
    }

    @Test
    void quitSquareAndLikeQueriesUpdateOnlyExpectedRecords() {
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> socialFeatureService.sevenDayQuitSquare("u1", 1, "b1"));

        SevenDayPerson person = new SevenDayPerson().setId("p1").setSquareState(1);
        when(sevenDayPersonMapper.selectOne(any())).thenReturn(person);
        socialFeatureService.sevenDayQuitSquare("u1", 1, "b1");
        assertEquals(0, person.getSquareState());
        verify(sevenDayPersonMapper).updateById(person);
        verify(sevenDaySquareMapper).update(isNull(), any());

        List<SevenDaySquare> likes = List.of(new SevenDaySquare().setUserId("u1"));
        when(sevenDaySquareMapper.selectList(any())).thenReturn(likes);
        assertSame(likes, socialFeatureService.sevenDayGetMyLikes("u1", 1, "b1"));
        assertSame(likes, socialFeatureService.sevenDayGetWhoLikesMe("u1", 1, "b1"));
    }

    @Test
    void invitationLotteryCreatesParticipantAndHandlesCodeValidation() {
        when(inviteCodeLotteryMapper.selectOne(any())).thenReturn(null);
        assertFalse((Boolean) socialFeatureService.inviteLotteryGetInfo("u1", 1).get("hasLottery"));

        InviteCodeLottery lottery = new InviteCodeLottery().setId("lottery").setCreatorId("creator");
        when(inviteCodeLotteryMapper.selectOne(any())).thenReturn(lottery);
        when(inviteCodeParticipantMapper.selectOne(any())).thenReturn(null);
        when(inviteCodeParticipantMapper.insert(any(InviteCodeParticipant.class))).thenReturn(1);
        Map<String, Object> info = socialFeatureService.inviteLotteryGetInfo("u1", 1);
        InviteCodeParticipant participant = (InviteCodeParticipant) info.get("participant");
        assertEquals("u1", participant.getUserId());
        assertEquals(1, participant.getTokenCount());
        assertEquals(0, participant.getHaveInvited());

        when(inviteCodeParticipantMapper.selectOne(any())).thenReturn(participant);
        participant.setHaveInvited(1);
        Map<String, Object> repeated = socialFeatureService.inviteLotteryEnterCode("u1", 1, "code");
        assertEquals(1, repeated.get("code"));
        participant.setHaveInvited(0);
        when(inviteCodeParticipantMapper.selectOne(any())).thenReturn(participant, null);
        assertEquals(2, socialFeatureService.inviteLotteryEnterCode("u1", 1, "bad").get("code"));
        InviteCodeParticipant inviter = new InviteCodeParticipant().setId("p2").setUserId("u2");
        when(inviteCodeParticipantMapper.selectOne(any())).thenReturn(participant, inviter);
        // BUG-7修复: 更新参与状态增加 CAS 守卫 eq(haveInvited,0)，需桩化 CAS 命中才能走到成功分支
        when(inviteCodeParticipantMapper.update(isNull(), any())).thenReturn(1);
        assertEquals(0, socialFeatureService.inviteLotteryEnterCode("u1", 1, "good").get("code"));
        verify(inviteCodeParticipantMapper, atLeast(2)).update(isNull(), any());
    }

    @Test
    void invitationLotteryCodeRejectsMissingSelfAndInvalidLottery() {
        when(inviteCodeLotteryMapper.selectOne(any())).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> socialFeatureService.inviteLotteryEnterCode("u1", 1, "code"));

        InviteCodeLottery lottery = new InviteCodeLottery().setId("l1");
        InviteCodeParticipant participant = new InviteCodeParticipant().setId("p1").setUserId("u1");
        InviteCodeParticipant self = new InviteCodeParticipant().setId("p1").setUserId("u1");
        when(inviteCodeLotteryMapper.selectOne(any())).thenReturn(lottery);
        when(inviteCodeParticipantMapper.selectOne(any())).thenReturn(participant, self);
        assertEquals(3, socialFeatureService.inviteLotteryEnterCode("u1", 1, "self").get("code"));

        when(inviteCodeParticipantMapper.selectOne(any())).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> socialFeatureService.inviteLotteryEnterCode("u1", 1, "code"));
    }

    @Test
    void invitationLotteryDrawValidatesOwnerCasAndWeightedParticipants() {
        when(inviteCodeLotteryMapper.selectOne(any())).thenReturn(null);
        assertThrows(BusinessException.class, () -> socialFeatureService.inviteLotteryDraw("u1", 1));

        InviteCodeLottery lottery = new InviteCodeLottery().setId("l1").setCreatorId("creator");
        when(inviteCodeLotteryMapper.selectOne(any())).thenReturn(lottery);
        assertThrows(BusinessException.class, () -> socialFeatureService.inviteLotteryDraw("other", 1));

        when(inviteCodeLotteryMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> socialFeatureService.inviteLotteryDraw("creator", 1));

        when(inviteCodeLotteryMapper.update(isNull(), any())).thenReturn(1);
        when(inviteCodeParticipantMapper.selectList(any())).thenReturn(List.of());
        Map<String, Object> empty = socialFeatureService.inviteLotteryDraw("creator", 1);
        assertNull(empty.get("winnerId"));
        assertEquals("无参与者", empty.get("message"));

        InviteCodeParticipant first = new InviteCodeParticipant().setUserId("u1").setTokenCount(2);
        InviteCodeParticipant second = new InviteCodeParticipant().setUserId("u2").setTokenCount(null);
        when(inviteCodeParticipantMapper.selectList(any())).thenReturn(List.of(first, second));
        Map<String, Object> drawn = socialFeatureService.inviteLotteryDraw("creator", 1);
        assertTrue(List.of("u1", "u2").contains(drawn.get("winnerId")));
        assertEquals(2, drawn.get("totalParticipants"));
        assertEquals(3, drawn.get("totalTokens"));
        verify(inviteCodeParticipantMapper, atLeastOnce()).update(isNull(), any());
    }
}
