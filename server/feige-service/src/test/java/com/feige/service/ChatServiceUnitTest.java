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
import org.mockito.InjectMocks;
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

    @InjectMocks
    private ChatServiceImpl chatService;

    @BeforeEach
    void setUp() {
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
}