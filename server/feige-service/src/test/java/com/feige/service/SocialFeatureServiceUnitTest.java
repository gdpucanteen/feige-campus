package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.social.entity.SevenDayPerson;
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
assertDoesNotThrow(() ->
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
assertDoesNotThrow(() ->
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
// "未知" 不在校验范围内，只要非空就通过
assertDoesNotThrow(() ->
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
}
