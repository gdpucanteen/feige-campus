package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.social.entity.BlindBoxRecord;
import com.feige.service.domain.social.entity.BlindBoxUnpackRecord;
import com.feige.service.domain.social.entity.SevenDayPerson;
import com.feige.service.domain.social.mapper.BlindBoxRecordMapper;
import com.feige.service.domain.social.mapper.BlindBoxUnpackRecordMapper;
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
 *  - blindBoxJoin: 参数校验/已有记录更新/新记录创建
 *  - blindBoxGetRecord: 查询记录
 *  - blindBoxUnpack: 未加入/无次数/无候选/正常拆盒
 *  - blindBoxConfirmUnpack: 参数校验/XSS过滤/正常保存
 *  - blindBoxForward: 首次转发CAS/已转发
 *  - blindBoxShare: 首次分享CAS/已分享
 *  - blindBoxGetUnpackRecords: 查询拆盒记录
 *  - sevenDaySignup: 参数校验/重复报名/正常报名
 *  - sevenDayGetUserInfo: 无记录/有记录(男/女)
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class SocialFeatureServiceUnitTest extends MybatisPlusTestBase {

    @Mock private BlindBoxRecordMapper blindBoxRecordMapper;
    @Mock private BlindBoxUnpackRecordMapper blindBoxUnpackRecordMapper;
    @Mock private SevenDayPersonMapper sevenDayPersonMapper;
    @Mock private SevenDayCoupleMapper sevenDayCoupleMapper;
    @Mock private SevenDaySquareMapper sevenDaySquareMapper;
    @Mock private InviteCodeLotteryMapper inviteCodeLotteryMapper;
    @Mock private InviteCodeParticipantMapper inviteCodeParticipantMapper;

    private SocialFeatureServiceImpl socialFeatureService;

    @BeforeEach
    void setUp() {
        socialFeatureService = new SocialFeatureServiceImpl(
                blindBoxRecordMapper, blindBoxUnpackRecordMapper,
                sevenDayPersonMapper, sevenDayCoupleMapper,
                sevenDaySquareMapper, inviteCodeLotteryMapper,
                inviteCodeParticipantMapper);
    }

    // ==================== blindBoxJoin ====================

    @Nested
    @DisplayName("blindBoxJoin 盲盒加入")
    class BlindBoxJoinTests {

        @Test
        @DisplayName("sex为空时抛出异常")
        void emptySex_throwsException() {
            assertThrows(BusinessException.class,
                    () -> socialFeatureService.blindBoxJoin("user001", 1, "", "batch001", "nick"));
        }

        @Test
        @DisplayName("batchNumber为空时抛出异常")
        void emptyBatch_throwsException() {
            assertThrows(BusinessException.class,
                    () -> socialFeatureService.blindBoxJoin("user001", 1, "男", "", "nick"));
        }

        @Test
        @DisplayName("已有记录: 更新性别")
        void existingRecord_updatesSex() {
            BlindBoxRecord existing = new BlindBoxRecord();
            existing.setId("bb001");
            existing.setUserId("user001");
            existing.setSex("女");

            when(blindBoxRecordMapper.selectOne(any())).thenReturn(existing);
            when(blindBoxRecordMapper.updateById(any(BlindBoxRecord.class))).thenReturn(1);

            Map<String, Object> result = socialFeatureService.blindBoxJoin("user001", 1, "男", "batch001", "nick");

            assertNotNull(result);
            verify(blindBoxRecordMapper).updateById(any(BlindBoxRecord.class));
            verify(blindBoxRecordMapper, never()).insert(any(BlindBoxRecord.class));
        }

        @Test
        @DisplayName("新记录: 创建盲盒记录+初始化字段")
        void newRecord_createsNew() {
            when(blindBoxRecordMapper.selectOne(any())).thenReturn(null);
            when(blindBoxRecordMapper.insert(any(BlindBoxRecord.class))).thenReturn(1);

            Map<String, Object> result = socialFeatureService.blindBoxJoin("user001", 1, "男", "batch001", "nick");

            assertNotNull(result);
            verify(blindBoxRecordMapper).insert(any(BlindBoxRecord.class));
        }
    }

    // ==================== blindBoxGetRecord ====================

    @Test
    @DisplayName("blindBoxGetRecord: 有记录时返回record+hasRecord=true")
    void getRecord_withRecord() {
        BlindBoxRecord record = new BlindBoxRecord();
        record.setId("bb001");
        when(blindBoxRecordMapper.selectOne(any())).thenReturn(record);

        Map<String, Object> result = socialFeatureService.blindBoxGetRecord("user001", 1, "batch001");

        assertNotNull(result.get("record"));
        assertEquals(true, result.get("hasRecord"));
    }

    @Test
    @DisplayName("blindBoxGetRecord: 无记录时返回null+hasRecord=false")
    void getRecord_noRecord() {
        when(blindBoxRecordMapper.selectOne(any())).thenReturn(null);

        Map<String, Object> result = socialFeatureService.blindBoxGetRecord("user001", 1, "batch001");

        assertNull(result.get("record"));
        assertEquals(false, result.get("hasRecord"));
    }

    // ==================== blindBoxUnpack ====================

    @Nested
    @DisplayName("blindBoxUnpack 盲盒拆盒")
    class BlindBoxUnpackTests {

        @Test
        @DisplayName("未加入盲盒时返回code=0")
        void notJoined_returnsCode0() {
            when(blindBoxRecordMapper.selectOne(any())).thenReturn(null);

            Map<String, Object> result = socialFeatureService.blindBoxUnpack("user001", 1, "男", "batch001", 5);

            assertEquals(0, result.get("code"));
            assertTrue(result.get("message").toString().contains("请先加入"));
        }

        @Test
        @DisplayName("拆盒次数为0时返回code=10")
        void noOpenCount_returnsCode10() {
            BlindBoxRecord record = new BlindBoxRecord();
            record.setId("bb001");
            record.setOpenCount(0);

            when(blindBoxRecordMapper.selectOne(any())).thenReturn(record);

            Map<String, Object> result = socialFeatureService.blindBoxUnpack("user001", 1, "男", "batch001", 5);

            assertEquals(10, result.get("code"));
        }

        @Test
        @DisplayName("openCount为null时安全处理为0返回code=10")
        void nullOpenCount_returnsCode10() {
            BlindBoxRecord record = new BlindBoxRecord();
            record.setId("bb001");
            record.setOpenCount(null);

            when(blindBoxRecordMapper.selectOne(any())).thenReturn(record);

            Map<String, Object> result = socialFeatureService.blindBoxUnpack("user001", 1, "男", "batch001", 5);

            assertEquals(10, result.get("code"));
        }

        @Test
        @DisplayName("无候选盲盒时返回code=20")
        void noCandidates_returnsCode20() {
            BlindBoxRecord record = new BlindBoxRecord();
            record.setId("bb001");
            record.setOpenCount(1);
            record.setUserId("user001");

            when(blindBoxRecordMapper.selectOne(any())).thenReturn(record);
            when(blindBoxUnpackRecordMapper.selectList(any())).thenReturn(Collections.emptyList());
            when(blindBoxRecordMapper.selectList(any())).thenReturn(Collections.emptyList()); // 无候选

            Map<String, Object> result = socialFeatureService.blindBoxUnpack("user001", 1, "男", "batch001", 5);

            assertEquals(20, result.get("code"));
        }

        @Test
        @DisplayName("有候选: CAS扣减成功→返回选中用户")
        void hasCandidates_success() {
            BlindBoxRecord userRecord = new BlindBoxRecord();
            userRecord.setId("bb001");
            userRecord.setOpenCount(1);
            userRecord.setUserId("user001");

            BlindBoxRecord candidate = new BlindBoxRecord();
            candidate.setId("bb002");
            candidate.setUserId("user002");
            candidate.setNickName("用户2");
            candidate.setSelectedCount(0);

            when(blindBoxRecordMapper.selectOne(any())).thenReturn(userRecord);
            when(blindBoxUnpackRecordMapper.selectList(any())).thenReturn(Collections.emptyList());
            when(blindBoxRecordMapper.selectList(any())).thenReturn(List.of(candidate));
            when(blindBoxRecordMapper.update(isNull(), any())).thenReturn(1); // CAS成功

            Map<String, Object> result = socialFeatureService.blindBoxUnpack("user001", 1, "男", "batch001", 5);

            assertEquals(0, result.get("code"));
            assertEquals("user002", result.get("selectedUserId"));
            assertEquals("用户2", result.get("selectedNickName"));
        }

        @Test
        @DisplayName("CAS扣减失败(并发用完)→返回code=10")
        void casFailure_returnsCode10() {
            BlindBoxRecord userRecord = new BlindBoxRecord();
            userRecord.setId("bb001");
            userRecord.setOpenCount(1);
            userRecord.setUserId("user001");

            BlindBoxRecord candidate = new BlindBoxRecord();
            candidate.setId("bb002");
            candidate.setUserId("user002");
            candidate.setNickName("用户2");

            when(blindBoxRecordMapper.selectOne(any())).thenReturn(userRecord);
            when(blindBoxUnpackRecordMapper.selectList(any())).thenReturn(Collections.emptyList());
            when(blindBoxRecordMapper.selectList(any())).thenReturn(List.of(candidate));
            when(blindBoxRecordMapper.update(isNull(), any())).thenReturn(0); // CAS失败

            Map<String, Object> result = socialFeatureService.blindBoxUnpack("user001", 1, "男", "batch001", 5);

            assertEquals(10, result.get("code"));
        }

        @Test
        @DisplayName("已拆过的用户被过滤掉")
        void alreadyUnpacked_filtered() {
            BlindBoxRecord userRecord = new BlindBoxRecord();
            userRecord.setId("bb001");
            userRecord.setOpenCount(1);
            userRecord.setUserId("user001");

            BlindBoxRecord candidate = new BlindBoxRecord();
            candidate.setId("bb002");
            candidate.setUserId("user002");
            candidate.setNickName("用户2");

            BlindBoxUnpackRecord unpacked = new BlindBoxUnpackRecord();
            unpacked.setSelectUserId("user002"); // 已拆过user002

            when(blindBoxRecordMapper.selectOne(any())).thenReturn(userRecord);
            when(blindBoxUnpackRecordMapper.selectList(any())).thenReturn(List.of(unpacked));
            when(blindBoxRecordMapper.selectList(any())).thenReturn(List.of(candidate));

            Map<String, Object> result = socialFeatureService.blindBoxUnpack("user001", 1, "男", "batch001", 5);

            assertEquals(20, result.get("code")); // user002被过滤，无候选
        }
    }

    // ==================== blindBoxConfirmUnpack ====================

    @Nested
    @DisplayName("blindBoxConfirmUnpack 确认拆盒")
    class BlindBoxConfirmUnpackTests {

        @Test
        @DisplayName("selectUserInfo为null时抛出异常")
        void nullInfo_throwsException() {
            assertThrows(BusinessException.class,
                    () -> socialFeatureService.blindBoxConfirmUnpack("user001", 1, "batch001", null));
        }

        @Test
        @DisplayName("selectUserId为空时抛出异常")
        void emptySelectUserId_throwsException() {
            Map<String, Object> info = new HashMap<>();
            info.put("selectUserId", "");
            assertThrows(BusinessException.class,
                    () -> socialFeatureService.blindBoxConfirmUnpack("user001", 1, "batch001", info));
        }

        @Test
        @DisplayName("selectUserId为null时抛出异常")
        void nullSelectUserId_throwsException() {
            Map<String, Object> info = new HashMap<>();
            assertThrows(BusinessException.class,
                    () -> socialFeatureService.blindBoxConfirmUnpack("user001", 1, "batch001", info));
        }

        @Test
        @DisplayName("正常保存: XSS过滤+插入记录")
        void normalSave_success() {
            Map<String, Object> info = new HashMap<>();
            info.put("selectUserId", "user002");
            info.put("selectUserNickName", "<script>恶意</script>正常昵称");
            info.put("selectUserGrade", "大三");

            when(blindBoxUnpackRecordMapper.insert(any(BlindBoxUnpackRecord.class))).thenReturn(1);

            assertDoesNotThrow(() ->
                    socialFeatureService.blindBoxConfirmUnpack("user001", 1, "batch001", info));

            verify(blindBoxUnpackRecordMapper).insert(argThat((BlindBoxUnpackRecord r) ->
                    r.getSelectUserId().equals("user002") &&
                    !r.getSelectUserNickName().contains("<script>") &&
                    r.getSelectUserNickName().contains("正常昵称")));
        }
    }

    // ==================== blindBoxForward ====================

    @Nested
    @DisplayName("blindBoxForward 转发")
    class BlindBoxForwardTests {

        @Test
        @DisplayName("首次转发: CAS成功→code=0")
        void firstForward_casSuccess() {
            BlindBoxRecord record = new BlindBoxRecord();
            record.setId("bb001");
            record.setForwardCount(0);

            when(blindBoxRecordMapper.selectOne(any())).thenReturn(record);
            when(blindBoxRecordMapper.update(isNull(), any())).thenReturn(1); // CAS成功

            Map<String, Object> result = socialFeatureService.blindBoxForward("user001", 1, "batch001");

            assertEquals(0, result.get("code"));
        }

        @Test
        @DisplayName("已转发过: code=30")
        void alreadyForwarded_code30() {
            BlindBoxRecord record = new BlindBoxRecord();
            record.setId("bb001");
            record.setForwardCount(1); // 已转发

            when(blindBoxRecordMapper.selectOne(any())).thenReturn(record);
            when(blindBoxRecordMapper.update(isNull(), any())).thenReturn(1);

            Map<String, Object> result = socialFeatureService.blindBoxForward("user001", 1, "batch001");

            assertEquals(30, result.get("code"));
        }

        @Test
        @DisplayName("CAS失败: 视为已转发→code=30")
        void casFailure_code30() {
            BlindBoxRecord record = new BlindBoxRecord();
            record.setId("bb001");
            record.setForwardCount(0);

            when(blindBoxRecordMapper.selectOne(any())).thenReturn(record);
            when(blindBoxRecordMapper.update(isNull(), any())).thenReturn(0); // CAS失败

            Map<String, Object> result = socialFeatureService.blindBoxForward("user001", 1, "batch001");

            assertEquals(30, result.get("code"));
        }
    }

    // ==================== blindBoxShare ====================

    @Nested
    @DisplayName("blindBoxShare 分享")
    class BlindBoxShareTests {

        @Test
        @DisplayName("首次分享: CAS成功→code=0")
        void firstShare_casSuccess() {
            BlindBoxRecord record = new BlindBoxRecord();
            record.setId("bb001");
            record.setShareCount(0);

            when(blindBoxRecordMapper.selectOne(any())).thenReturn(record);
            when(blindBoxRecordMapper.update(isNull(), any())).thenReturn(1);

            Map<String, Object> result = socialFeatureService.blindBoxShare("user001", 1, "batch001");

            assertEquals(0, result.get("code"));
        }

        @Test
        @DisplayName("已分享过: code=40")
        void alreadyShared_code40() {
            BlindBoxRecord record = new BlindBoxRecord();
            record.setId("bb001");
            record.setShareCount(1);

            when(blindBoxRecordMapper.selectOne(any())).thenReturn(record);
            when(blindBoxRecordMapper.update(isNull(), any())).thenReturn(1);

            Map<String, Object> result = socialFeatureService.blindBoxShare("user001", 1, "batch001");

            assertEquals(40, result.get("code"));
        }
    }

    // ==================== blindBoxGetUnpackRecords ====================

    @Test
    @DisplayName("blindBoxGetUnpackRecords: 查询用户拆盒记录")
    void getUnpackRecords_success() {
        BlindBoxUnpackRecord r1 = new BlindBoxUnpackRecord();
        r1.setSelectUserId("user002");

        when(blindBoxUnpackRecordMapper.selectList(any())).thenReturn(List.of(r1));

        Object result = socialFeatureService.blindBoxGetUnpackRecords("user001");

        assertNotNull(result);
        assertTrue(result instanceof List);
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
}
