package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.service.domain.user.entity.LoginRecord;
import com.feige.service.domain.user.mapper.LoginRecordMapper;
import com.feige.service.domain.user.service.impl.LoginRecordServiceImpl;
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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 登录记录服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - getConsecutiveLoginDays: 连续登录天数计算
 *  - isFirstLoginToday: 今日首次登录判断
 *  - getRecentLogins: 最近N天登录记录
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class LoginRecordServiceUnitTest extends MybatisPlusTestBase {

    @Mock private LoginRecordMapper loginRecordMapper;

    private LoginRecordServiceImpl loginRecordService;

    @BeforeEach
    void setUp() {
        loginRecordService = new LoginRecordServiceImpl(loginRecordMapper);
    }

    // ==================== getConsecutiveLoginDays ====================

    @Nested
    @DisplayName("getConsecutiveLoginDays 连续登录天数")
    class GetConsecutiveLoginDaysTests {

        @Test
        @DisplayName("今天+昨天+前天连续登录3天")
        void threeConsecutiveDays() {
            List<LoginRecord> records = new ArrayList<>();
            records.add(createRecord(LocalDateTime.now()));
            records.add(createRecord(LocalDateTime.now().minusDays(1)));
            records.add(createRecord(LocalDateTime.now().minusDays(2)));

            when(loginRecordMapper.selectList(any(Wrapper.class))).thenReturn(records);

            int days = loginRecordService.getConsecutiveLoginDays("user001");
            assertEquals(3, days);
        }

        @Test
        @DisplayName("仅今天登录: 返回1")
        void onlyToday() {
            List<LoginRecord> records = new ArrayList<>();
            records.add(createRecord(LocalDateTime.now()));

            when(loginRecordMapper.selectList(any(Wrapper.class))).thenReturn(records);

            int days = loginRecordService.getConsecutiveLoginDays("user001");
            assertEquals(1, days);
        }

        @Test
        @DisplayName("今天没登录但昨天登录: 返回0")
        void todayNotLogin() {
            List<LoginRecord> records = new ArrayList<>();
            records.add(createRecord(LocalDateTime.now().minusDays(1)));

            when(loginRecordMapper.selectList(any(Wrapper.class))).thenReturn(records);

            int days = loginRecordService.getConsecutiveLoginDays("user001");
            assertEquals(0, days);
        }

        @Test
        @DisplayName("无登录记录: 返回0")
        void noRecords() {
            when(loginRecordMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());

            int days = loginRecordService.getConsecutiveLoginDays("user001");
            assertEquals(0, days);
        }

        @Test
        @DisplayName("同一天多次登录只算1天")
        void multipleLoginsSameDay() {
            // 修复: 以当日中午为基准，避免凌晨运行时 minusHours 跨天导致 flaky
            LocalDateTime base = LocalDateTime.now().toLocalDate().atTime(12, 0);
            List<LoginRecord> records = new ArrayList<>();
            records.add(createRecord(base));
            records.add(createRecord(base.minusHours(2)));
            records.add(createRecord(base.minusHours(5)));

            when(loginRecordMapper.selectList(any(Wrapper.class))).thenReturn(records);

            int days = loginRecordService.getConsecutiveLoginDays("user001");
            assertEquals(1, days);
        }
    }

    // ==================== isFirstLoginToday ====================

    @Nested
    @DisplayName("isFirstLoginToday 今日首次登录")
    class IsFirstLoginTodayTests {

        @Test
        @DisplayName("今天有1条登录记录: 返回true")
        void oneRecordToday_true() {
            List<LoginRecord> records = new ArrayList<>();
            records.add(createRecord(LocalDateTime.now()));

            when(loginRecordMapper.selectList(any(Wrapper.class))).thenReturn(records);

            assertTrue(loginRecordService.isFirstLoginToday("user001"));
        }

        @Test
        @DisplayName("今天有2条登录记录(同一天): 返回true(Set去重后size=1)")
        void twoRecordsSameDay_true() {
            // 修复: 以当日中午为基准，避免凌晨运行时 minusHours(2) 跨天导致 flaky
            LocalDateTime base = LocalDateTime.now().toLocalDate().atTime(12, 0);
            List<LoginRecord> records = new ArrayList<>();
            records.add(createRecord(base));
            records.add(createRecord(base.minusHours(2)));

            // 显式重置mock，避免跨测试状态泄漏
            org.mockito.Mockito.reset(loginRecordMapper);
            when(loginRecordMapper.selectList(any(Wrapper.class))).thenReturn(records);

            assertTrue(loginRecordService.isFirstLoginToday("user001"));
        }

        @Test
        @DisplayName("昨天和今天都有登录: 返回false(Set size=2)")
        void twoDifferentDays_false() {
            List<LoginRecord> records = new ArrayList<>();
            records.add(createRecord(LocalDateTime.now()));
            records.add(createRecord(LocalDateTime.now().minusDays(1)));

            when(loginRecordMapper.selectList(any(Wrapper.class))).thenReturn(records);

            assertFalse(loginRecordService.isFirstLoginToday("user001"));
        }

        @Test
        @DisplayName("今天无登录记录: 返回false")
        void noRecordToday_false() {
            when(loginRecordMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());

            assertFalse(loginRecordService.isFirstLoginToday("user001"));
        }
    }

    // ==================== getRecentLogins ====================

    @Test
    @DisplayName("getRecentLogins: 查询最近7天登录记录")
    void getRecentLogins_success() {
        LoginRecord r1 = new LoginRecord();
        r1.setUserId("user001");
        r1.setCreateTime(LocalDateTime.now());

        when(loginRecordMapper.selectList(any(Wrapper.class))).thenReturn(List.of(r1));

        List<LoginRecord> result = loginRecordService.getRecentLogins("user001", 7);

        assertNotNull(result);
        assertEquals(1, result.size());
        verify(loginRecordMapper).selectList(any(Wrapper.class));
    }

    @Test
    @DisplayName("getRecentLogins: 无记录返回空列表")
    void getRecentLogins_empty() {
        when(loginRecordMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());

        List<LoginRecord> result = loginRecordService.getRecentLogins("user001", 30);
        assertTrue(result.isEmpty());
    }

    /** 辅助方法: 创建带时间的登录记录 */
    private LoginRecord createRecord(LocalDateTime time) {
        LoginRecord record = new LoginRecord();
        record.setCreateTime(time);
        return record;
    }
}
