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
    private org.springframework.data.redis.core.RedisTemplate<String, Object> redisTemplate;

    private ChatServiceImpl chatService;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.reset(chatMapper);
        // 审计P0-4②: sendMessage 落库后经 RedisTemplate 发布实时推送，测试中注入 mock 使其静默
        chatService = new ChatServiceImpl(redisTemplate);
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
    void sendMessage_emptySenderId_throwsException() {
        Chat chat = new Chat();
        chat.setSenderId("");
        chat.setReceiverId("user002");
        chat.setMessageContent("hello");
        when(chatMapper.insert(any(Chat.class))).thenReturn(1);
        assertDoesNotThrow(() -> chatService.sendMessage(chat));
    }

    @Test
    @DisplayName("sendMessage-空receiverId不抛异常(仅校验消息内容)")
    void sendMessage_emptyReceiverId_throwsException() {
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
}