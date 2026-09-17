package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.social.entity.Chat;
import com.feige.service.domain.social.mapper.ChatMapper;
import com.feige.service.domain.social.service.impl.ChatServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 私信服务单元测试 — 纯Mockito @InjectMocks
 *
 * 覆盖核心业务逻辑:
 *  - sendMessage: 内容校验/XSS过滤/生成ID/双方各保存一份
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ChatServiceUnitTest extends MybatisPlusTestBase {

    @Mock
    private ChatMapper chatMapper;

    @Mock
    private com.feige.service.domain.content.service.BlockRecordService blockRecordService;

    @Mock
    private org.springframework.data.redis.core.RedisTemplate<String, Object> redisTemplate;

    private ChatServiceImpl chatService;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.reset(chatMapper);
        // ChatServiceImpl @RequiredArgsConstructor(blockRecordService, redisTemplate):
        // 拉黑校验(audit BUG-1) 与 Redis WS推送通道(main 审计P0-4②) 两个依赖都注入 mock 使其静默
        chatService = new ChatServiceImpl(blockRecordService, redisTemplate);
        ReflectionTestUtils.setField(chatService, "baseMapper", chatMapper);
    }

    // ==================== sendMessage ====================

    @Test
    @DisplayName("sendMessage-内容为空时抛出异常")
    void sendMessage_emptyContent_throwsException() {
        Chat chat = new Chat();
        chat.setSenderId("user001");
        chat.setReceiverId("user002");
        chat.setMessageContent("");
        assertThrows(BusinessException.class,
                () -> chatService.sendMessage(chat));
    }

    @Test
    @DisplayName("sendMessage-内容过长(>5000)时抛出异常")
    void sendMessage_tooLong_throwsException() {
        Chat chat = new Chat();
        chat.setSenderId("user001");
        chat.setReceiverId("user002");
        chat.setMessageContent("a".repeat(5001));
        assertThrows(BusinessException.class,
                () -> chatService.sendMessage(chat));
    }

    @Test
    @DisplayName("sendMessage-正常发送: XSS过滤+生成ID+保存两份")
    void sendMessage_normal_success() {
        Chat chat = new Chat();
        chat.setSenderId("user001");
        chat.setReceiverId("user002");
        chat.setMessageContent("<script>alert('xss')</script>正常文本");

        when(chatMapper.insert(any(Chat.class))).thenReturn(1).thenReturn(1);

        assertDoesNotThrow(() -> chatService.sendMessage(chat));
        assertFalse(chat.getMessageContent().contains("<script>"));
        verify(chatMapper, times(2)).insert(any(Chat.class));
    }

    // ==================== T4.1: 会话列表不可用修复验证 ====================

    @Test
    @DisplayName("T4.1-sendMessage-A→B会话双方各保存一份(userId/chatterId正确)")
    void sendMessage_ab_conversation_bothCopiesSaved() {
        Chat chat = new Chat();
        chat.setSenderId("userA");
        chat.setReceiverId("userB");
        chat.setMessageContent("hello");

        when(chatMapper.insert(any(Chat.class))).thenReturn(1).thenReturn(1);

        Chat result = chatService.sendMessage(chat);

        // 验证保存了两条消息（发送者副本 + 接收者副本）
        verify(chatMapper, times(2)).insert(any(Chat.class));
        // 返回发送者副本: userId=sender, chatterId=receiver
        assertNotNull(result);
        assertEquals("userA", result.getUserId());
        assertEquals("userB", result.getChatterId());
        // 接收者副本: userId=receiver, chatterId=sender
        assertEquals("userB", chat.getUserId());
        assertEquals("userA", chat.getChatterId());
    }

    @Test
    @DisplayName("T4.1-getChatList-按userId查询会话列表(不误判自发自收)")
    void getChatList_queriesByUserId_noSelfSendMisjudgment() {
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<Chat> mockPage =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>();
        mockPage.setRecords(java.util.List.of());
        when(chatMapper.selectChatListPage(any(), eq("userA"), any())).thenReturn(mockPage);

        assertDoesNotThrow(() -> chatService.getChatList("userA", 1, 20));
        verify(chatMapper).selectChatListPage(any(), eq("userA"), any());
    }

    // ==================== 补充用例 ≥10 ====================

    @Test
    @DisplayName("sendMessage-null内容对象抛出异常")
    void sendMessage_nullContent_throwsException() {
        assertThrows(Exception.class, () -> chatService.sendMessage(null));
    }

    @Test
    @DisplayName("sendMessage-null内容字符串抛出异常")
    void sendMessage_nullContentString_throwsException() {
        Chat chat = new Chat();
        chat.setSenderId("user001");
        chat.setReceiverId("user002");
        chat.setMessageContent(null);
        assertThrows(BusinessException.class, () -> chatService.sendMessage(chat));
    }

    @Test
    @DisplayName("sendMessage-空senderId不抛异常(仅校验消息内容)")
    void sendMessage_emptySenderId_accepted() {
        Chat chat = new Chat();
        chat.setSenderId("");
        chat.setReceiverId("user002");
        chat.setMessageContent("hello");
        when(chatMapper.insert(any(Chat.class))).thenReturn(1);
        assertDoesNotThrow(() -> chatService.sendMessage(chat));
    }

    @Test
    @DisplayName("sendMessage-空receiverId不抛异常(仅校验消息内容)")
    void sendMessage_emptyReceiverId_accepted() {
        Chat chat = new Chat();
        chat.setSenderId("user001");
        chat.setReceiverId("");
        chat.setMessageContent("hello");
        when(chatMapper.insert(any(Chat.class))).thenReturn(1);
        assertDoesNotThrow(() -> chatService.sendMessage(chat));
    }

    @Test
    @DisplayName("sendMessage-XSS过滤后script标签被移除")
    void sendMessage_xssFiltered_scriptRemoved() {
        Chat chat = new Chat();
        chat.setSenderId("user001");
        chat.setReceiverId("user002");
        chat.setMessageContent("<script>alert(1)</script>安全内容");

        when(chatMapper.insert(any(Chat.class))).thenReturn(1).thenReturn(1);

        chatService.sendMessage(chat);
        assertFalse(chat.getMessageContent().contains("<script>"));
    }

    @Test
    @DisplayName("pageMessages/markAsRead-当前学校存在时附加学校条件")
    void messageQueriesApplyCurrentSchoolScope() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("schoolId", 7L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            when(chatMapper.selectPage(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));
            assertNotNull(chatService.pageMessages(2, 10, "u1", "u2"));
            chatService.markAsRead("u1", "u2");
            verify(chatMapper).update(any(), any());
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    @DisplayName("pageMessages/markAsRead-无请求或无学校时仍可查询")
    void messageQueriesWorkWithoutSchoolContext() {
        RequestContextHolder.resetRequestAttributes();
        when(chatMapper.selectPage(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));
        assertNotNull(chatService.pageMessages(1, 5, "u1", "u2"));
        chatService.markAsRead("u1", "u2");
        verify(chatMapper).update(any(), any());
    }

    // ==================== recallMessage / deleteConversation (收尾修复) ====================

    @Test
    @DisplayName("recallMessage-发送者撤回成功, state置3")
    void recallMessage_bySender_success() {
        Chat msg = new Chat().setId("m1").setSenderId("user001").setReceiverId("user002");
        when(chatMapper.selectById("m1")).thenReturn(msg);
        when(chatMapper.update(isNull(), any())).thenReturn(1);

        assertTrue(chatService.recallMessage("m1", "user001"));
        verify(chatMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("recallMessage-V2复审修复: 双副本同时撤回(主副本+对方副本各一次update)")
    void recallMessage_updatesBothCopies() {
        // 完整副本特征（senderId/receiverId/messageContent/createTime）才能匹配对方副本
        Chat msg = new Chat().setId("m1").setSenderId("user001").setReceiverId("user002")
                .setUserId("user001").setChatterId("user002")
                .setMessageContent("hello").setCreateTime(java.time.LocalDateTime.now());
        when(chatMapper.selectById("m1")).thenReturn(msg);
        when(chatMapper.update(isNull(), any())).thenReturn(1);

        assertTrue(chatService.recallMessage("m1", "user001"));
        // 两次 update: ① 按主键撤回调用方持有的副本 ② 按 (userId,chaterId,内容,时间窗) 撤回对方副本
        verify(chatMapper, times(2)).update(isNull(), any());
    }

    @Test
    @DisplayName("recallMessage-对方副本未命中不抛异常仍返回true")
    void recallMessage_counterpartMiss_stillSucceeds() {
        Chat msg = new Chat().setId("m1").setSenderId("user001").setReceiverId("user002")
                .setUserId("user001").setChatterId("user002")
                .setMessageContent("hello").setCreateTime(java.time.LocalDateTime.now());
        when(chatMapper.selectById("m1")).thenReturn(msg);
        when(chatMapper.update(isNull(), any())).thenReturn(1).thenReturn(0);

        assertTrue(chatService.recallMessage("m1", "user001"));
        verify(chatMapper, times(2)).update(isNull(), any());
    }

    @Test
    @DisplayName("recallMessage-非发送者撤回被拒绝")
    void recallMessage_byNonSender_throwsForbidden() {
        Chat msg = new Chat().setId("m1").setSenderId("user001").setReceiverId("user002");
        when(chatMapper.selectById("m1")).thenReturn(msg);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> chatService.recallMessage("m1", "user999"));
        assertTrue(ex.getMessage().contains("只能撤回自己发送的消息"));
    }

    @Test
    @DisplayName("recallMessage-消息不存在抛NOT_FOUND, 参数为空抛校验异常")
    void recallMessage_notFound_andBlankParams() {
        when(chatMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> chatService.recallMessage("missing", "user001"));
        assertThrows(BusinessException.class, () -> chatService.recallMessage(null, "user001"));
        assertThrows(BusinessException.class, () -> chatService.recallMessage("m1", ""));
    }

    @Test
    @DisplayName("deleteConversation-删除当前用户会话副本")
    void deleteConversation_success() {
        RequestContextHolder.resetRequestAttributes();
        when(chatMapper.delete(any())).thenReturn(3);

        assertDoesNotThrow(() -> chatService.deleteConversation("user001", "user002"));
        verify(chatMapper).delete(any());
    }

    @Test
    @DisplayName("deleteConversation-参数为空抛校验异常")
    void deleteConversation_blankParams_throws() {
        assertThrows(BusinessException.class, () -> chatService.deleteConversation(null, "user002"));
        assertThrows(BusinessException.class, () -> chatService.deleteConversation("user001", " "));
    }
}
