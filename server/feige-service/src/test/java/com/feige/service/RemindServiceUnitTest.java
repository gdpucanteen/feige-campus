package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.operation.entity.Remind;
import com.feige.service.domain.operation.mapper.RemindMapper;
import com.feige.service.domain.operation.service.impl.RemindServiceImpl;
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
 * 通知/提醒服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - createRemind: 生成ID+设置默认值
 *  - pageReminds: 分页查询通知
 *  - markAsRead: 不存在校验/权限校验/CAS原子更新
 *  - getUnreadCount: 未读计数
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class RemindServiceUnitTest extends MybatisPlusTestBase {

    @Mock private RemindMapper remindMapper;

    private RemindServiceImpl remindService;

    @BeforeEach
    void setUp() {
        remindService = spy(new RemindServiceImpl());
        ReflectionTestUtils.setField(remindService, "baseMapper", remindMapper);
        lenient().when(remindMapper.selectList(any())).thenReturn(Collections.emptyList());
    }

    // ==================== createRemind ====================

    @Test
    @DisplayName("createRemind: 生成ID+设置未读状态+时间戳")
    void createRemind_success() {
        Remind remind = new Remind();
        remind.setUserId("user001");
        remind.setType(0);

        when(remindMapper.insert(any(Remind.class))).thenReturn(1);

        remindService.createRemind(remind);

        assertNotNull(remind.getId());
        assertEquals(0, remind.getState()); // 未读
        assertNotNull(remind.getCreateTime());
        assertNotNull(remind.getUpdateTime());
        verify(remindMapper).insert(any(Remind.class));
    }

    // ==================== pageReminds ====================

    @Test
    @DisplayName("pageReminds: 分页查询通知列表")
    void pageReminds_success() {
        Page<Remind> mockPage = new Page<>(1, 10);
        mockPage.setRecords(Collections.emptyList());
        when(remindMapper.selectPage(any(), any(Wrapper.class))).thenReturn(mockPage);

        Page<Remind> result = remindService.pageReminds(1, 10, "user001");

        assertNotNull(result);
        verify(remindMapper).selectPage(any(), any(Wrapper.class));
    }

    // ==================== markAsRead ====================

    @Nested
    @DisplayName("markAsRead 标记已读")
    class MarkAsReadTests {

        @Test
        @DisplayName("通知不存在时抛出NOT_FOUND")
        void notFound_throwsException() {
            when(remindMapper.selectById("remind001")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> remindService.markAsRead("remind001", "user001"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("非本人通知时抛出FORBIDDEN")
        void notOwner_throwsException() {
            Remind remind = new Remind();
            remind.setId("remind001");
            remind.setUserId("user002"); // 他人通知

            when(remindMapper.selectById("remind001")).thenReturn(remind);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> remindService.markAsRead("remind001", "user001"));
            assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("正常标记已读: CAS更新state=1+设置readTime")
        void normalMarkAsRead_success() {
            Remind remind = new Remind();
            remind.setId("remind001");
            remind.setUserId("user001");
            remind.setState(0); // 未读

            when(remindMapper.selectById("remind001")).thenReturn(remind);
            doReturn(true).when(remindService).update(any(Wrapper.class));

            remindService.markAsRead("remind001", "user001");

            assertEquals(1, remind.getState()); // 已读
            assertNotNull(remind.getReadTime());
            verify(remindService).update(any(Wrapper.class));
        }
    }

    // ==================== getUnreadCount ====================

    @Test
    @DisplayName("getUnreadCount: 返回未读通知数")
    void getUnreadCount_success() {
        doReturn(3L).when(remindService).count(any(Wrapper.class));

        int count = remindService.getUnreadCount("user001");
        assertEquals(3, count);
    }

    @Test
    @DisplayName("getUnreadCount: 无未读时返回0")
    void getUnreadCount_zero() {
        doReturn(0L).when(remindService).count(any(Wrapper.class));

        int count = remindService.getUnreadCount("user001");
        assertEquals(0, count);
    }
}
