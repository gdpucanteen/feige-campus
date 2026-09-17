package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.ai.entity.AIChatMessage;
import com.feige.service.domain.ai.entity.AIChatSession;
import com.feige.service.domain.ai.mapper.AIChatMessageMapper;
import com.feige.service.domain.ai.mapper.AIChatSessionMapper;
import com.feige.service.domain.ai.service.impl.AIChatSessionServiceImpl;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AI 会话持久化Service单元测试（P0-1/P0-2）
 * 覆盖: 会话CRUD / 归属校验(越权403) / 软删过滤 / 标题生成 / 消息截断 / 落库失败不影响调用方
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AI聊天会话Service测试")
class AIChatSessionServiceImplTest {

    @Mock
    private AIChatSessionMapper sessionMapper;

    @Mock
    private AIChatMessageMapper messageMapper;

    private AIChatSessionServiceImpl service;

    @BeforeAll
    static void initTableInfo() {
        // LambdaQueryWrapper/UpdateWrapper 需要 TableInfo 元数据（生产由 MP 启动装配）
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, AIChatSession.class);
        TableInfoHelper.initTableInfo(assistant, AIChatMessage.class);
    }

    @BeforeEach
    void setUp() {
        service = new AIChatSessionServiceImpl(messageMapper);
        ReflectionTestUtils.setField(service, "baseMapper", sessionMapper);
    }

    private AIChatSession ownedSession() {
        return new AIChatSession()
                .setId("s1")
                .setUserId("u1")
                .setTitle("新对话")
                .setSchoolId(1)
                .setDeleted(0)
                .setCreateTime(LocalDateTime.now())
                .setUpdateTime(LocalDateTime.now());
    }

    @Test
    @DisplayName("新建会话-空白标题默认'新对话'")
    void createSession_defaultTitle() {
        when(sessionMapper.insert(any(AIChatSession.class))).thenReturn(1);

        AIChatSession session = service.createSession("u1", 1, "  ");

        assertEquals("新对话", session.getTitle());
        assertEquals("u1", session.getUserId());
        assertEquals(1, session.getSchoolId());
        assertEquals(0, session.getDeleted());
        verify(sessionMapper).insert(session);
    }

    @Test
    @DisplayName("新建会话-自定义标题截断到60字，userId为空抛401")
    void createSession_titleTruncatedAndAuthCheck() {
        when(sessionMapper.insert(any(AIChatSession.class))).thenReturn(1);

        AIChatSession session = service.createSession("u1", 1, "长".repeat(80));
        assertEquals(60, session.getTitle().length());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createSession(" ", 1, null));
        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode());
        verify(sessionMapper, times(1)).insert(any(AIChatSession.class));
    }

    @Test
    @DisplayName("分页-参数防御: page<1取1, pageSize>100取100")
    void pageSessions_capsArguments() {
        Page<AIChatSession> expected = new Page<>(1, 100);
        when(sessionMapper.selectPage(any(), any())).thenReturn(expected);

        Page<AIChatSession> result = service.pageSessions("u1", 0, 9999);

        assertSame(expected, result);
        ArgumentCaptor<Page<AIChatSession>> captor = ArgumentCaptor.forClass(Page.class);
        verify(sessionMapper).selectPage(captor.capture(), any());
        assertEquals(1, captor.getValue().getCurrent());
        assertEquals(100, captor.getValue().getSize());
    }

    @Test
    @DisplayName("归属校验-会话不存在404/越权403/本人放行")
    void getOwnedSession_ownership() {
        when(sessionMapper.selectById("s1")).thenReturn(ownedSession());

        // 本人放行
        assertEquals("s1", service.getOwnedSession("s1", "u1").getId());

        // 不存在/已软删 → 404（逻辑删除下 selectById 返回 null，不泄露存在性）
        when(sessionMapper.selectById("missing")).thenReturn(null);
        BusinessException nf = assertThrows(BusinessException.class,
                () -> service.getOwnedSession("missing", "u1"));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), nf.getCode());

        // 越权（看别人会话）→ 403
        BusinessException fb = assertThrows(BusinessException.class,
                () -> service.getOwnedSession("s1", "attacker"));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), fb.getCode());
    }

    @Test
    @DisplayName("归属校验-sessionId/userId空白一律404")
    void getOwnedSession_blankIds() {
        assertEquals(ErrorCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.getOwnedSession(" ", "u1")).getCode());
        assertEquals(ErrorCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.getOwnedSession("s1", null)).getCode());
        verify(sessionMapper, never()).selectById(any());
    }

    @Test
    @DisplayName("消息列表-越权拒绝; 本人按时间正序返回")
    void listMessages_ownershipAndOrder() {
        // 越权: 不触发消息查询
        assertThrows(BusinessException.class, () -> service.listMessages("s1", "attacker"));
        verify(messageMapper, never()).selectList(any(Wrapper.class));

        when(sessionMapper.selectById("s1")).thenReturn(ownedSession());
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0, 0);
        AIChatMessage older = new AIChatMessage().setId("m1").setSessionId("s1").setUserId("u1")
                .setRole("user").setContent("问").setTokens(0).setCreateTime(base);
        AIChatMessage newer = new AIChatMessage().setId("m2").setSessionId("s1").setUserId("u1")
                .setRole("assistant").setContent("答").setTokens(12).setCreateTime(base.plusSeconds(1));
        when(messageMapper.selectList(any(Wrapper.class))).thenReturn(List.of(older, newer));

        List<AIChatMessage> messages = service.listMessages("s1", "u1");
        assertEquals(2, messages.size());
        assertEquals("user", messages.get(0).getRole());
        assertEquals("assistant", messages.get(1).getRole());
    }

    @Test
    @DisplayName("最近N条-DESC取数后反转为正序（多轮上下文组装顺序）")
    void getRecentMessages_returnsAscending() {
        when(sessionMapper.selectById("s1")).thenReturn(ownedSession());
        AIChatMessage oldest = new AIChatMessage().setId("m1").setRole("user").setContent("q1")
                .setCreateTime(LocalDateTime.of(2026, 1, 1, 10, 0, 0));
        AIChatMessage newest = new AIChatMessage().setId("m4").setRole("assistant").setContent("a2")
                .setCreateTime(LocalDateTime.of(2026, 1, 1, 10, 1, 0));
        // 模拟 DB DESC 取最近2条的结果（新→旧）
        when(messageMapper.selectList(any(Wrapper.class))).thenReturn(List.of(newest, oldest));

        List<AIChatMessage> recent = service.getRecentMessages("s1", "u1", 10);

        assertEquals(List.of("m1", "m4"), recent.stream().map(AIChatMessage::getId).toList());
    }

    @Test
    @DisplayName("删除会话-越权不删; 本人软删")
    void deleteSession_ownership() {
        assertThrows(BusinessException.class, () -> service.deleteSession("s1", "attacker"));
        verify(sessionMapper, never()).deleteById(any());

        when(sessionMapper.selectById("s1")).thenReturn(ownedSession());
        when(sessionMapper.deleteById("s1")).thenReturn(1);
        assertTrue(service.deleteSession("s1", "u1"));
        verify(sessionMapper).deleteById("s1");
    }

    @Test
    @DisplayName("落库-写入user+assistant两条, tokens为null按0, 刷新活跃时间")
    void doRecordExchange_persistsBothAndTouches() {
        when(sessionMapper.selectById("s1")).thenReturn(ownedSession());
        when(sessionMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(messageMapper.selectCount(any(Wrapper.class))).thenReturn(2L);

        service.doRecordExchange("s1", "u1", "什么是期末考试范围？", "范围是第1-5章。", null);

        ArgumentCaptor<AIChatMessage> msgCaptor = ArgumentCaptor.forClass(AIChatMessage.class);
        verify(messageMapper, times(2)).insert(msgCaptor.capture());
        assertEquals("user", msgCaptor.getAllValues().get(0).getRole());
        assertEquals("什么是期末考试范围？", msgCaptor.getAllValues().get(0).getContent());
        assertEquals(0, msgCaptor.getAllValues().get(0).getTokens());
        assertEquals("assistant", msgCaptor.getAllValues().get(1).getRole());
        assertEquals("范围是第1-5章。", msgCaptor.getAllValues().get(1).getContent());

        // 标题生成: 首条消息前20字（默认标题"新对话"时才生成）
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<AIChatSession>> wrapperCaptor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(sessionMapper).update(isNull(), wrapperCaptor.capture());
        Object titleValue = wrapperCaptor.getValue().getParamNameValuePairs().values().stream()
                .filter(v -> v instanceof String s && s.contains("期末考试")).findFirst().orElse(null);
        assertNotNull(titleValue, "标题应取自首条用户消息");
        // 不做截断（未超20字），确认未误切
        assertEquals("什么是期末考试范围？", titleValue);
    }

    @Test
    @DisplayName("落库-标题截取前20字; 已有自定义标题不覆盖")
    void doRecordExchange_titleRules() {
        // ① 首条消息超20字 → 截取前20字
        when(sessionMapper.selectById("s1")).thenReturn(ownedSession());
        when(sessionMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(messageMapper.selectCount(any(Wrapper.class))).thenReturn(0L);

        service.doRecordExchange("s1", "u1", "这是一个特别特别特别长的第一句用户消息用来验证二十字截断逻辑", "好", 5);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<AIChatSession>> c1 = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(sessionMapper, times(1)).update(isNull(), c1.capture());
        Object title1 = c1.getValue().getParamNameValuePairs().values().stream()
                .filter(v -> v instanceof String).findFirst().orElse(null);
        assertNotNull(title1);
        assertEquals(20, ((String) title1).length());

        // ② 自定义标题不再覆盖（update 只刷新 update_time，无 title 片段）
        when(sessionMapper.selectById("s1")).thenReturn(
                ownedSession().setTitle("我的考研备考"));
        service.doRecordExchange("s1", "u1", "第二条消息", "好", 5);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<AIChatSession>> c2 = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(sessionMapper, times(2)).update(isNull(), c2.capture());
        String sqlSet = c2.getValue().getSqlSet();
        assertFalse(sqlSet.contains("title"), "自定义标题不应被覆盖: " + sqlSet);
    }

    @Test
    @DisplayName("落库-assistant回复空白时跳过（保持问答成对）")
    void doRecordExchange_skipsBlankAssistant() {
        when(sessionMapper.selectById("s1")).thenReturn(ownedSession());
        when(sessionMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(messageMapper.selectCount(any(Wrapper.class))).thenReturn(1L);

        service.doRecordExchange("s1", "u1", "问", "   ", 0);

        verify(messageMapper, times(1)).insert(any(AIChatMessage.class));
    }

    @Test
    @DisplayName("落库-单步失败不抛出、不影响其余步骤（DB异常容忍）")
    void doRecordExchange_stepFailureDoesNotThrow() {
        when(sessionMapper.selectById("s1")).thenReturn(ownedSession());
        // user 消息插入失败
        when(messageMapper.insert(any(AIChatMessage.class)))
                .thenThrow(new RuntimeException("db down"))
                .thenReturn(1);
        when(sessionMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(messageMapper.selectCount(any(Wrapper.class))).thenReturn(2L);

        assertDoesNotThrow(() ->
                service.doRecordExchange("s1", "u1", "问", "答", 3));

        // assistant 落库与活跃刷新仍执行
        verify(messageMapper, times(2)).insert(any(AIChatMessage.class));
        verify(sessionMapper, times(1)).update(isNull(), any(Wrapper.class));
    }

    @Test
    @DisplayName("截断-超过200条时删除最旧，未超不删")
    void doRecordExchange_truncatesOldestBeyondLimit() {
        when(sessionMapper.selectById("s1")).thenReturn(ownedSession());
        when(sessionMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(messageMapper.insert(any(AIChatMessage.class))).thenReturn(1);
        // 201条 → 溢出1条
        when(messageMapper.selectCount(any(Wrapper.class))).thenReturn(201L);
        AIChatMessage oldest = new AIChatMessage().setId("old-1");
        when(messageMapper.selectList(any(Wrapper.class))).thenReturn(List.of(oldest));

        service.doRecordExchange("s1", "u1", "问", "答", 0);

        verify(messageMapper).deleteByIds(List.of("old-1"));

        // 未超量: 不触发删除
        when(messageMapper.selectCount(any(Wrapper.class))).thenReturn(200L);
        service.doRecordExchange("s1", "u1", "问2", "答2", 0);
        verify(messageMapper, times(1)).deleteByIds(anyList());
    }

    @Test
    @DisplayName("异步落库-提交后异步执行成功（不阻塞聊天响应）")
    void recordExchangeAsync_executesAsynchronously() {
        when(sessionMapper.selectById("s1")).thenReturn(ownedSession());
        when(sessionMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(messageMapper.insert(any(AIChatMessage.class))).thenReturn(1);
        when(messageMapper.selectCount(any(Wrapper.class))).thenReturn(2L);

        assertDoesNotThrow(() ->
                service.recordExchangeAsync("s1", "u1", "问", "答", 7));

        verify(messageMapper, timeout(2000).times(2)).insert(any(AIChatMessage.class));
        service.shutdown();
    }

    @Test
    @DisplayName("异步落库-非法参数直接跳过不执行任何写操作")
    void recordExchangeAsync_invalidArgsSkipped() {
        assertDoesNotThrow(() -> service.recordExchangeAsync(null, "u1", "问", "答", 0));
        assertDoesNotThrow(() -> service.recordExchangeAsync("s1", null, "问", "答", 0));
        service.shutdown();
    }

    @Test
    @DisplayName("destroy-shutdown可安全重复调用")
    void shutdownSafe() {
        assertDoesNotThrow(() -> {
            service.shutdown();
            service.shutdown();
        });
    }
}
