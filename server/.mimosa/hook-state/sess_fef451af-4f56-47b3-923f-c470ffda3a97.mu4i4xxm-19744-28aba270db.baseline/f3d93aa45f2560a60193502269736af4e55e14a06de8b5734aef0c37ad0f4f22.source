package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.user.entity.UserSchool;
import com.feige.service.domain.user.mapper.UserSchoolMapper;
import com.feige.service.domain.user.service.PiiEncryptionService;
import com.feige.service.domain.user.service.impl.UserSchoolServiceImpl;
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
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 校友认证服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - submitVerification: 参数校验/已有待审核拒绝/已通过拒绝/正常提交
 *  - getMyVerification: 查询最新认证记录
 *  - reviewVerification: 不存在/已审核/CAS更新通过/CAS更新拒绝
 *  - pageVerifications: 分页+过滤
 *  - isVerified: 已认证/未认证
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class UserSchoolServiceUnitTest extends MybatisPlusTestBase {

    @Mock private UserSchoolMapper userSchoolMapper;
    @Mock private PiiEncryptionService piiEncryptionService;

    private UserSchoolServiceImpl userSchoolService;

    @BeforeEach
    void setUp() {
        userSchoolService = spy(new UserSchoolServiceImpl(piiEncryptionService));
        ReflectionTestUtils.setField(userSchoolService, "baseMapper", userSchoolMapper);
        lenient().doReturn(null).when(userSchoolService).getOne(any(Wrapper.class), anyBoolean());
        lenient().when(userSchoolMapper.selectList(any())).thenReturn(Collections.emptyList());
        // T2.5: mock PiiEncryptionService — 直通模式（不加密），测试加密逻辑在独立测试类中
        lenient().when(piiEncryptionService.encrypt(anyString())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(piiEncryptionService.decrypt(anyString())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(piiEncryptionService.maskName(anyString())).thenReturn("张*");
    }

    // ==================== submitVerification ====================

    @Nested
    @DisplayName("submitVerification 提交认证")
    class SubmitVerificationTests {

        @Test
        @DisplayName("userId为空时抛出异常")
        void emptyUserId_throwsException() {
            assertThrows(BusinessException.class,
                    () -> userSchoolService.submitVerification("", 1, "stu001", "张三", "url"));
        }

        @Test
        @DisplayName("schoolId为null时抛出异常")
        void nullSchoolId_throwsException() {
            assertThrows(BusinessException.class,
                    () -> userSchoolService.submitVerification("user001", null, "stu001", "张三", "url"));
        }

        @Test
        @DisplayName("已有待审核申请(state=0)时抛出异常")
        void pendingApplication_throwsException() {
            UserSchool existing = new UserSchool();
            existing.setState(0);
            doReturn(existing).when(userSchoolService).getOne(any(Wrapper.class), anyBoolean());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userSchoolService.submitVerification("user001", 1, "stu001", "张三", "url"));
            assertTrue(ex.getMessage().contains("待审核"));
        }

        @Test
        @DisplayName("已通过认证(state=1)时抛出异常")
        void alreadyVerified_throwsException() {
            UserSchool existing = new UserSchool();
            existing.setState(1);
            doReturn(existing).when(userSchoolService).getOne(any(Wrapper.class), anyBoolean());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userSchoolService.submitVerification("user001", 1, "stu001", "张三", "url"));
            assertTrue(ex.getMessage().contains("已通过"));
        }

        @Test
        @DisplayName("之前被拒绝(state=2)可以重新申请")
        void rejectedCanReapply_success() {
            UserSchool existing = new UserSchool();
            existing.setState(2); // 被拒绝
            doReturn(existing).when(userSchoolService).getOne(any(Wrapper.class), anyBoolean());
            when(userSchoolMapper.insert(any(UserSchool.class))).thenReturn(1);

            UserSchool result = userSchoolService.submitVerification("user001", 1, "stu001", "张三", "url");

            assertNotNull(result.getId());
            assertEquals(0, result.getState());
            assertEquals("user001", result.getUserId());
            assertNotNull(result.getCreateTime());
        }

        @Test
        @DisplayName("无历史记录时正常提交")
        void noHistory_success() {
            doReturn(null).when(userSchoolService).getOne(any(Wrapper.class), anyBoolean());
            when(userSchoolMapper.insert(any(UserSchool.class))).thenReturn(1);

            UserSchool result = userSchoolService.submitVerification("user001", 1, "stu001", "张三", "url");

            assertNotNull(result.getId());
            assertEquals(0, result.getState());
        }
    }

    // ==================== getMyVerification ====================

    @Test
    @DisplayName("getMyVerification: 返回最新认证记录")
    void getMyVerification_success() {
        UserSchool record = new UserSchool();
        record.setId("vs001");
        record.setUserId("user001");
        record.setState(1);

        doReturn(record).when(userSchoolService).getOne(any(Wrapper.class), anyBoolean());

        UserSchool result = userSchoolService.getMyVerification("user001");
        assertNotNull(result);
        assertEquals("vs001", result.getId());
    }

    @Test
    @DisplayName("getMyVerification: 无记录返回null")
    void getMyVerification_notFound() {
        doReturn(null).when(userSchoolService).getOne(any(Wrapper.class), anyBoolean());

        assertNull(userSchoolService.getMyVerification("user001"));
    }

    // ==================== reviewVerification ====================

    @Nested
    @DisplayName("reviewVerification 审核认证")
    class ReviewVerificationTests {

        @Test
        @DisplayName("记录不存在时抛出NOT_FOUND")
        void notFound_throwsException() {
            when(userSchoolMapper.selectById("vs001")).thenReturn(null);

            assertThrows(BusinessException.class,
                    () -> userSchoolService.reviewVerification("vs001", true, null));
        }

        @Test
        @DisplayName("已审核(state!=0)时抛出异常")
        void alreadyReviewed_throwsException() {
            UserSchool record = new UserSchool();
            record.setId("vs001");
            record.setState(1); // 已通过

            when(userSchoolMapper.selectById("vs001")).thenReturn(record);

            assertThrows(BusinessException.class,
                    () -> userSchoolService.reviewVerification("vs001", false, "资料不全"));
        }

        @Test
        @DisplayName("正常审核通过: CAS更新state=1")
        void approve_success() {
            UserSchool record = new UserSchool();
            record.setId("vs001");
            record.setState(0);

            when(userSchoolMapper.selectById("vs001")).thenReturn(record);
            when(userSchoolMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            assertDoesNotThrow(() -> userSchoolService.reviewVerification("vs001", true, null));
            verify(userSchoolMapper).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("正常审核拒绝: CAS更新state=2+设置拒绝原因")
        void reject_success() {
            UserSchool record = new UserSchool();
            record.setId("vs001");
            record.setState(0);

            when(userSchoolMapper.selectById("vs001")).thenReturn(record);
            when(userSchoolMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            assertDoesNotThrow(() -> userSchoolService.reviewVerification("vs001", false, "资料造假"));
        }

        @Test
        @DisplayName("CAS失败(并发审核)时抛出异常")
        void casFailure_throwsException() {
            UserSchool record = new UserSchool();
            record.setId("vs001");
            record.setState(0);

            when(userSchoolMapper.selectById("vs001")).thenReturn(record);
            when(userSchoolMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

            assertThrows(BusinessException.class,
                    () -> userSchoolService.reviewVerification("vs001", true, null));
        }
    }

    // ==================== pageVerifications ====================

    @Test
    @DisplayName("pageVerifications: 分页+过滤查询")
    void pageVerifications_success() {
        Page<UserSchool> mockPage = new Page<>(1, 10);
        mockPage.setRecords(Collections.emptyList());
        doReturn(mockPage).when(userSchoolService).page(any(), any(Wrapper.class));

        Page<UserSchool> result = userSchoolService.pageVerifications(1, 10, 5, 0);
        assertNotNull(result);
    }

    @Test
    @DisplayName("pageVerifications: 页码和页大小应被限制在安全范围")
    void pageVerifications_clampsPageArguments() {
        Page<UserSchool> mockPage = new Page<>(1, 100);
        mockPage.setRecords(Collections.emptyList());
        doAnswer(invocation -> {
            Page<?> requested = invocation.getArgument(0);
            assertEquals(1L, requested.getCurrent());
            assertEquals(100L, requested.getSize());
            return mockPage;
        }).when(userSchoolService).page(any(), any(Wrapper.class));

        Page<UserSchool> result = userSchoolService.pageVerifications(0, 1000, null, null);

        assertNotNull(result);
    }

    // ==================== V2复审修复(V2-2): 管理端专用解密查询 ====================

    @Test
    @DisplayName("pageVerificationsForAdmin: 管理端列表解密realName/idCardUrl(不脱敏)")
    void pageVerificationsForAdmin_decrypts() {
        UserSchool record = new UserSchool();
        record.setId("vs001");
        record.setRealName("enc-name");
        record.setIdCardUrl("enc-url");
        Page<UserSchool> mockPage = new Page<>(1, 10);
        mockPage.setRecords(Collections.singletonList(record));
        doReturn(mockPage).when(userSchoolService).page(any(), any(Wrapper.class));

        Page<UserSchool> result = userSchoolService.pageVerificationsForAdmin(1, 10, null, null);

        assertNotNull(result);
        // decrypt 为直通mock: 解密后原样保留（区别于 pageVerifications 的脱敏+置null）
        assertEquals("enc-name", result.getRecords().get(0).getRealName());
        assertEquals("enc-url", result.getRecords().get(0).getIdCardUrl());
        verify(piiEncryptionService, never()).maskName(anyString());
    }

    @Test
    @DisplayName("getVerificationDetailForAdmin: 详情解密realName/idCardUrl")
    void getVerificationDetailForAdmin_decrypts() {
        UserSchool record = new UserSchool();
        record.setId("vs001");
        record.setRealName("enc-name");
        record.setIdCardUrl("enc-url");
        doReturn(record).when(userSchoolService).getById("vs001");

        UserSchool result = userSchoolService.getVerificationDetailForAdmin("vs001");

        assertNotNull(result);
        assertEquals("enc-name", result.getRealName());
        assertEquals("enc-url", result.getIdCardUrl());
    }

    @Test
    @DisplayName("getVerificationDetailForAdmin: 记录不存在返回null")
    void getVerificationDetailForAdmin_notFound() {
        doReturn(null).when(userSchoolService).getById("missing");
        assertNull(userSchoolService.getVerificationDetailForAdmin("missing"));
    }

    // ==================== isVerified ====================

    @Test
    @DisplayName("isVerified: 已认证返回true")
    void isVerified_true() {
        doReturn(1L).when(userSchoolService).count(any(Wrapper.class));
        assertTrue(userSchoolService.isVerified("user001"));
    }

    @Test
    @DisplayName("isVerified: 未认证返回false")
    void isVerified_false() {
        doReturn(0L).when(userSchoolService).count(any(Wrapper.class));
        assertFalse(userSchoolService.isVerified("user001"));
    }
}
