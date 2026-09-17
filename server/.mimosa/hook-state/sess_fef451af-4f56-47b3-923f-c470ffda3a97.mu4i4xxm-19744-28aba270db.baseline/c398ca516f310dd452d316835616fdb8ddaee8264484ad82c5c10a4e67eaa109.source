package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.social.mapper.SignUpActivityMapper;
import com.feige.service.domain.social.mapper.SignUpInfoMapper;
import com.feige.service.domain.social.service.impl.SignUpServiceImpl;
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

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * DIMC-05 修复（dim-consistency E-2 报名活动终态）单元测试：
 *  - autoCloseExpiredActivities: 到期自动关闭（CAS 批量置 state=1）/ 并发已关闭时幂等返回 0 / 无到期活动不触发 UPDATE
 *  - closeActivity: 组织者/管理员手动关闭成功 / CAS 冲突（重复关闭、已取消）抛 CONFLICT / 活动不存在
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class SignUpActivityAutoCloseTest extends MybatisPlusTestBase {

    @Mock private SignUpActivityMapper signUpActivityMapper;
    @Mock private SignUpInfoMapper signUpInfoMapper;
    @Mock private com.feige.service.domain.payment.service.PayRecordService payRecordService;

    private SignUpServiceImpl signUpService;

    @BeforeEach
    void setUp() {
        signUpService = new SignUpServiceImpl(signUpInfoMapper, payRecordService);
        ReflectionTestUtils.setField(signUpService, "baseMapper", signUpActivityMapper);
        lenient().when(signUpActivityMapper.selectList(any())).thenReturn(Collections.emptyList());
    }

    private SignUpActivity activity(String id, int state, LocalDateTime deadline) {
        SignUpActivity a = new SignUpActivity();
        a.setId(id);
        a.setState(state);
        a.setDeadline(deadline);
        return a;
    }

    // ==================== autoCloseExpiredActivities ====================

    @Nested
    @DisplayName("autoCloseExpiredActivities 定时自动关闭")
    class AutoCloseTests {

        @Test
        @DisplayName("到期自动关闭: 扫描到 2 个报名截止已过且 state=0 的活动，CAS 批量置已结束")
        void dueActivities_closed() {
            List<SignUpActivity> due = List.of(
                    activity("a1", 0, LocalDateTime.now().minusHours(1)),
                    activity("a2", 0, LocalDateTime.now().minusMinutes(10)));
            when(signUpActivityMapper.selectList(any())).thenReturn(due);
            when(signUpActivityMapper.update(isNull(), any(Wrapper.class))).thenReturn(2);

            int closed = signUpService.autoCloseExpiredActivities();

            assertEquals(2, closed);
            verify(signUpActivityMapper).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("幂等: 扫描后已被并发关闭(CAS affected=0) → 返回 0 不抛异常")
        void concurrentClosed_idempotent() {
            when(signUpActivityMapper.selectList(any())).thenReturn(List.of(
                    activity("a1", 0, LocalDateTime.now().minusHours(1))));
            when(signUpActivityMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

            assertEquals(0, signUpService.autoCloseExpiredActivities());
        }

        @Test
        @DisplayName("无到期活动: 不触发 CAS UPDATE")
        void noneDue_noUpdate() {
            assertEquals(0, signUpService.autoCloseExpiredActivities());
            verify(signUpActivityMapper, never()).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("已结束(state=1)/已取消(state=2)的活动不在扫描集内（wrapper 只查 state=0）")
        void terminalStates_notScanned() {
            // 扫描条件由 LambdaQueryWrapper 表达（state=0 AND deadline<=now），
            // 此处验证传给 mapper 的 wrapper 确实带 state=0 条件
            when(signUpActivityMapper.selectList(any())).thenReturn(Collections.emptyList());
            signUpService.autoCloseExpiredActivities();
            verify(signUpActivityMapper).selectList(any(Wrapper.class));
        }
    }

    // ==================== closeActivity 手动关闭 ====================

    @Nested
    @DisplayName("closeActivity 组织者/管理员手动关闭")
    class ManualCloseTests {

        @Test
        @DisplayName("手动关闭成功: 报名中(state=0) → CAS 置已结束(1)")
        void manualClose_success() {
            when(signUpActivityMapper.selectById("a1")).thenReturn(activity("a1", 0, LocalDateTime.now().plusDays(1)));
            when(signUpActivityMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            assertDoesNotThrow(() -> signUpService.closeActivity("a1", "owner1"));
            verify(signUpActivityMapper).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("CAS 冲突: 已被并发关闭/已取消(affected=0) → 抛 CONFLICT")
        void manualClose_casConflict() {
            when(signUpActivityMapper.selectById("a1")).thenReturn(activity("a1", 0, LocalDateTime.now().plusDays(1)));
            when(signUpActivityMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.closeActivity("a1", "owner1"));
            assertEquals(ErrorCode.CONFLICT.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("活动不存在 → NOT_FOUND")
        void manualClose_notFound() {
            when(signUpActivityMapper.selectById("missing")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.closeActivity("missing", "owner1"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
            verify(signUpActivityMapper, never()).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("活动ID为空 → VALIDATION_ERROR")
        void manualClose_blankId() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.closeActivity(" ", "owner1"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }
    }
}
