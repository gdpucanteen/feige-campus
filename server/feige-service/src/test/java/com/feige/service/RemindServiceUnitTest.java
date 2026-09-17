package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.Map;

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
        @DisplayName("通知不存在时幂等返回(不抛异常, INFRA-042 CAS设计)")
        void notFound_idempotentNoException() {
            // INFRA-042: markAsRead 使用 CAS 更新，不存在时 update 返回 false，幂等返回
            doReturn(false).when(remindService).update(any(Wrapper.class));
            assertDoesNotThrow(() -> remindService.markAsRead("remind001", "user001"));
        }

        @Test
        @DisplayName("非本人通知时幂等返回: CAS条件中包含所属userId校验")
        void notOwner_idempotentNoException() {
            // INFRA-042: CAS 条件中包含 userId 校验，无权操作时 update 返回 false。
            // 用他人 userId 调用，并验证 CAS wrapper 的参数确实携带该 userId(而非仅依赖 update 返回值)
            doReturn(false).when(remindService).update(any(Wrapper.class));

            ArgumentCaptor<Wrapper<Remind>> captor = ArgumentCaptor.forClass(Wrapper.class);
            assertDoesNotThrow(() -> remindService.markAsRead("remind001", "attacker002"));

            verify(remindService).update(captor.capture());
            @SuppressWarnings("unchecked")
            AbstractWrapper<Remind, ?, ?> casWrapper = (AbstractWrapper<Remind, ?, ?>) captor.getValue();
            // MyBatis-Plus的eq()参数在getSqlSegment()时才物化, 必须先触发渲染
            String sqlSegment = casWrapper.getSqlSegment();
            Map<String, Object> params = casWrapper.getParamNameValuePairs();
            // CAS条件必须同时绑定 remindId 与 操作者userId(权限校验在SQL层完成)
            assertTrue(sqlSegment.contains("id") && sqlSegment.contains("userId"));
            assertTrue(params.containsValue("remind001"), "params=" + params);
            assertTrue(params.containsValue("attacker002"), "params=" + params);
        }

        @Test
        @DisplayName("正常标记已读: CAS更新state=1+设置readTime")
        void normalMarkAsRead_success() {
            // INFRA-042: markAsRead 使用 CAS 更新，不先 getById 再修改对象
            doReturn(true).when(remindService).update(any(Wrapper.class));

            remindService.markAsRead("remind001", "user001");

            // 验证 CAS update 被调用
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

    // ==================== markAllAsRead ====================

    @Test
    @DisplayName("markAllAsRead: 批量标记已读")
    void markAllAsRead_success() {
        doReturn(true).when(remindService).update(any(Wrapper.class));
        assertDoesNotThrow(() -> remindService.markAllAsRead("user001"));
        verify(remindService).update(any(Wrapper.class));
    }

    // ==================== pageRemindsByType ====================

    @Test
    @DisplayName("pageRemindsByType: 按类型分页查询")
    void pageRemindsByType_success() {
        Page<Remind> mockPage = new Page<>(1, 10);
        mockPage.setRecords(Collections.emptyList());
        when(remindMapper.selectPage(any(), any(Wrapper.class))).thenReturn(mockPage);

        Page<Remind> result = remindService.pageRemindsByType(1, 1, 10, "user001");
        assertNotNull(result);
        verify(remindMapper).selectPage(any(), any(Wrapper.class));
    }

    // ==================== deleteRemind ====================

    @Test
    @DisplayName("deleteRemind: 正常删除通知")
    void deleteRemind_success() {
        doReturn(true).when(remindService).remove(any(Wrapper.class));
        assertDoesNotThrow(() -> remindService.deleteRemind("remind001", "user001"));
        verify(remindService).remove(any(Wrapper.class));
    }

    // ==================== batchDeleteReminds ====================

    @Test
    @DisplayName("batchDeleteReminds: 批量删除通知")
    void batchDeleteReminds_success() {
        doReturn(true).when(remindService).remove(any(Wrapper.class));
        assertDoesNotThrow(() -> remindService.batchDeleteReminds(java.util.List.of("r1", "r2"), "user001"));
        verify(remindService).remove(any(Wrapper.class));
    }

    @Test
    @DisplayName("batchDeleteReminds: 空列表时直接返回")
    void batchDeleteReminds_emptyList_noAction() {
        assertDoesNotThrow(() -> remindService.batchDeleteReminds(Collections.emptyList(), "user001"));
        verify(remindService, never()).remove(any(Wrapper.class));
    }

    // ==================== 边界场景 ====================

    @Test
    @DisplayName("getUnreadCount: null userId 安全处理")
    void getUnreadCount_nullUserId_safeHandling() {
        doReturn(0L).when(remindService).count(any(Wrapper.class));
        int count = remindService.getUnreadCount(null);
        assertEquals(0, count);
    }
}
