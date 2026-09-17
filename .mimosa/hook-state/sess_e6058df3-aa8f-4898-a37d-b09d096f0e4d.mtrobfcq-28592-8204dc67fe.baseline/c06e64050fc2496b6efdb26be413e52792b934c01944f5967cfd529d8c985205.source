package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.trade.entity.SecondHandChat;
import com.feige.service.domain.trade.mapper.SecondHandChatMapper;
import com.feige.service.domain.trade.service.impl.SecondHandChatServiceImpl;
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

import java.util.List;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * T4.2: 二手交易聊天服务单元测试
 *
 * 验证修复: sendMessage 写入时设置 userId + chaterId 字段（双副本模式），
 * getChatList 按 userId 查询能命中消息。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class SecondHandChatServiceUnitTest extends MybatisPlusTestBase {

    @Mock
    private SecondHandChatMapper secondHandChatMapper;

    private SecondHandChatServiceImpl secondHandChatService;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.reset(secondHandChatMapper);
        secondHandChatService = new SecondHandChatServiceImpl();
        ReflectionTestUtils.setField(secondHandChatService, "baseMapper", secondHandChatMapper);
    }

    @Test
    @DisplayName("T4.2-sendMessage-正常发送: 双副本写入(userId/chatterId正确设置)")
    void sendMessage_normal_bothCopiesWithCorrectFields() {
        SecondHandChat chat = new SecondHandChat();
        chat.setReceiverId("userB");
        chat.setMessageContent("你好，这个还在吗？");

        when(secondHandChatMapper.insert(any(SecondHandChat.class))).thenReturn(1).thenReturn(1);

        SecondHandChat result = secondHandChatService.sendMessage(chat, "userA");

        // 验证保存了两条消息
        verify(secondHandChatMapper, times(2)).insert(any(SecondHandChat.class));
        // 返回发送者副本
        assertNotNull(result);
        assertEquals("userA", result.getUserId());
        assertEquals("userB", result.getChatterId());
        assertEquals("userA", result.getSenderId());
        assertEquals("userB", result.getReceiverId());
        assertEquals(2, result.getState()); // 发送者已读
        assertEquals(1, result.getReadState());
    }

    @Test
    @DisplayName("T4.2-sendMessage-自发自收被拦截")
    void sendMessage_selfSend_rejected() {
        SecondHandChat chat = new SecondHandChat();
        chat.setReceiverId("userA");
        chat.setMessageContent("自言自语");

        assertThrows(BusinessException.class,
                () -> secondHandChatService.sendMessage(chat, "userA"));
    }

    @Test
    @DisplayName("T4.2-sendMessage-空内容被拒绝")
    void sendMessage_emptyContent_rejected() {
        SecondHandChat chat = new SecondHandChat();
        chat.setReceiverId("userB");
        chat.setMessageContent("");

        assertThrows(BusinessException.class,
                () -> secondHandChatService.sendMessage(chat, "userA"));
    }

    @Test
    @DisplayName("T4.2-sendMessage-XSS过滤")
    void sendMessage_xssFiltered() {
        SecondHandChat chat = new SecondHandChat();
        chat.setReceiverId("userB");
        chat.setMessageContent("<script>alert('xss')</script>正常文本");

        when(secondHandChatMapper.insert(any(SecondHandChat.class))).thenReturn(1).thenReturn(1);

        SecondHandChat result = secondHandChatService.sendMessage(chat, "userA");
        assertFalse(result.getMessageContent().contains("<script>"));
    }

    @Test
    @DisplayName("T4.2-getChatList-按userId查询能命中写入的消息")
    void getChatList_queriesByUserId_hitsWrittenMessage() {
        SecondHandChat msg = new SecondHandChat();
        msg.setUserId("userA");
        msg.setChatterId("userB");
        msg.setMessageContent("test");

        Page<SecondHandChat> page = new Page<>(1, 200);
        page.setRecords(java.util.List.of(msg));
        when(secondHandChatMapper.selectPage(any(Page.class), any())).thenReturn(page);

        List<SecondHandChat> list = secondHandChatService.getChatList("userA", "userB");
        assertNotNull(list);
        assertEquals(1, list.size());
        assertEquals("userA", list.get(0).getUserId());
        assertEquals("userB", list.get(0).getChatterId());
    }

    // ==================== sendMessage 边界场景 ====================

    @Test
    @DisplayName("T4.2-sendMessage-null内容被拒绝")
    void sendMessage_nullContent_rejected() {
        SecondHandChat chat = new SecondHandChat();
        chat.setReceiverId("userB");
        chat.setMessageContent(null);

        assertThrows(BusinessException.class,
                () -> secondHandChatService.sendMessage(chat, "userA"));
    }

    @Test
    @DisplayName("T4.2-sendMessage-空格内容被拒绝")
    void sendMessage_blankContent_rejected() {
        SecondHandChat chat = new SecondHandChat();
        chat.setReceiverId("userB");
        chat.setMessageContent("   ");

        assertThrows(BusinessException.class,
                () -> secondHandChatService.sendMessage(chat, "userA"));
    }

    @Test
    @DisplayName("T4.2-sendMessage-超长内容被拒绝(>2000)")
    void sendMessage_tooLongContent_rejected() {
        SecondHandChat chat = new SecondHandChat();
        chat.setReceiverId("userB");
        chat.setMessageContent("a".repeat(2001));

        assertThrows(BusinessException.class,
                () -> secondHandChatService.sendMessage(chat, "userA"));
    }

    // ==================== getChatList 边界场景 ====================

    @Test
    @DisplayName("T4.2-getChatList-无消息返回空列表")
    void getChatList_empty() {
        Page<SecondHandChat> page = new Page<>(1, 200);
        page.setRecords(java.util.Collections.emptyList());
        when(secondHandChatMapper.selectPage(any(Page.class), any())).thenReturn(page);
        List<SecondHandChat> list = secondHandChatService.getChatList("userA", "userB");
        assertNotNull(list);
        assertTrue(list.isEmpty());
    }

    @Test
    @DisplayName("T4.2-getChatList-多条消息返回完整列表")
    void getChatList_multipleMessages() {
        SecondHandChat msg1 = new SecondHandChat();
        msg1.setUserId("userA");
        msg1.setChatterId("userB");
        msg1.setMessageContent("msg1");
        SecondHandChat msg2 = new SecondHandChat();
        msg2.setUserId("userA");
        msg2.setChatterId("userB");
        msg2.setMessageContent("msg2");

        Page<SecondHandChat> page = new Page<>(1, 200);
        page.setRecords(java.util.List.of(msg1, msg2));
        when(secondHandChatMapper.selectPage(any(Page.class), any())).thenReturn(page);
        List<SecondHandChat> list = secondHandChatService.getChatList("userA", "userB");
        assertEquals(2, list.size());
    }

    @Test
    @DisplayName("T4.2-sendMessage-HTML标签被清除")
    void sendMessage_htmlTagsFiltered() {
        SecondHandChat chat = new SecondHandChat();
        chat.setReceiverId("userB");
        chat.setMessageContent("<b>bold</b>text");

        when(secondHandChatMapper.insert(any(SecondHandChat.class))).thenReturn(1).thenReturn(1);

        SecondHandChat result = secondHandChatService.sendMessage(chat, "userA");
        assertFalse(result.getMessageContent().contains("<b>"));
        assertFalse(result.getMessageContent().contains("</b>"));
    }
}
