package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.trade.entity.SecondHandChat;
import com.feige.service.domain.trade.mapper.SecondHandChatMapper;
import com.feige.service.domain.trade.service.OfferMessageCodec;
import com.feige.service.domain.trade.service.impl.SecondHandChatServiceImpl;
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

import java.math.BigDecimal;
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

    // ==================== V3-R2-1: messageType 透传（议价端到端修复） ====================

    @Nested
    @DisplayName("V3-R2-1-sendMessage-messageType透传")
    class MessageTypePassthroughTest {

        @Test
        @DisplayName("出价消息(messageType=2): 双副本保留 type=2，content 为出价 JSON 原样落库")
        void sendMessage_offer_typePreservedOnBothCopies() {
            SecondHandChat chat = new SecondHandChat();
            chat.setReceiverId("userB");
            chat.setMessageType(OfferMessageCodec.MESSAGE_TYPE_OFFER);
            chat.setMessageContent(OfferMessageCodec.build(new BigDecimal("12.5"), "sh001"));

            when(secondHandChatMapper.insert(any(SecondHandChat.class))).thenReturn(1).thenReturn(1);

            SecondHandChat result = secondHandChatService.sendMessage(chat, "userA");

            assertEquals(OfferMessageCodec.MESSAGE_TYPE_OFFER, result.getMessageType());
            ArgumentCaptor<SecondHandChat> captor = ArgumentCaptor.forClass(SecondHandChat.class);
            verify(secondHandChatMapper, times(2)).insert(captor.capture());
            for (SecondHandChat copy : captor.getAllValues()) {
                assertEquals(OfferMessageCodec.MESSAGE_TYPE_OFFER, copy.getMessageType(),
                        "出价消息副本不得被改写为普通文本（V3-R2-1 断点修复）");
                assertEquals(chat.getMessageContent(), copy.getMessageContent());
            }
        }

        @Test
        @DisplayName("显式文本消息(messageType=1): 双副本 type=1")
        void sendMessage_explicitText_staysText() {
            SecondHandChat chat = new SecondHandChat();
            chat.setReceiverId("userB");
            chat.setMessageType(OfferMessageCodec.MESSAGE_TYPE_TEXT);
            chat.setMessageContent("<script>x</script>正常文本");

            when(secondHandChatMapper.insert(any(SecondHandChat.class))).thenReturn(1).thenReturn(1);

            SecondHandChat result = secondHandChatService.sendMessage(chat, "userA");

            assertEquals(OfferMessageCodec.MESSAGE_TYPE_TEXT, result.getMessageType());
            assertFalse(result.getMessageContent().contains("<script>"));
        }

        @Test
        @DisplayName("显式文本消息仍走敏感词过滤（type=1 不绕过检测）")
        void sendMessage_explicitText_sensitiveStillBlocked() {
            SecondHandChat chat = new SecondHandChat();
            chat.setReceiverId("userB");
            chat.setMessageType(OfferMessageCodec.MESSAGE_TYPE_TEXT);
            chat.setMessageContent("加微信聊");

            assertThrows(BusinessException.class, () -> secondHandChatService.sendMessage(chat, "userA"));
        }

        @Test
        @DisplayName("未知 messageType(=7) 归一化为文本（仅放行 1/2）")
        void sendMessage_unknownType_normalizedToText() {
            SecondHandChat chat = new SecondHandChat();
            chat.setReceiverId("userB");
            chat.setMessageType(7);
            chat.setMessageContent("普通消息");

            when(secondHandChatMapper.insert(any(SecondHandChat.class))).thenReturn(1).thenReturn(1);

            SecondHandChat result = secondHandChatService.sendMessage(chat, "userA");
            assertEquals(OfferMessageCodec.MESSAGE_TYPE_TEXT, result.getMessageType());
        }

        @Test
        @DisplayName("出价消息 content 非出价 JSON 被拒绝")
        void sendMessage_offerWithPlainText_rejected() {
            SecondHandChat chat = new SecondHandChat();
            chat.setReceiverId("userB");
            chat.setMessageType(OfferMessageCodec.MESSAGE_TYPE_OFFER);
            chat.setMessageContent("这根本不是JSON");

            assertThrows(BusinessException.class, () -> secondHandChatService.sendMessage(chat, "userA"));
            verify(secondHandChatMapper, never()).insert(any(SecondHandChat.class));
        }

        @Test
        @DisplayName("出价消息金额非正数被拒绝")
        void sendMessage_offerWithNonPositivePrice_rejected() {
            SecondHandChat chat = new SecondHandChat();
            chat.setReceiverId("userB");
            chat.setMessageType(OfferMessageCodec.MESSAGE_TYPE_OFFER);
            chat.setMessageContent(OfferMessageCodec.build(BigDecimal.ZERO, "sh001"));

            assertThrows(BusinessException.class, () -> secondHandChatService.sendMessage(chat, "userA"));
        }

        @Test
        @DisplayName("出价消息 type 字段不为 offer 被拒绝")
        void sendMessage_offerWithWrongTypeField_rejected() {
            SecondHandChat chat = new SecondHandChat();
            chat.setReceiverId("userB");
            chat.setMessageType(OfferMessageCodec.MESSAGE_TYPE_OFFER);
            chat.setMessageContent("{\"type\":\"text\",\"price\":5}");

            assertThrows(BusinessException.class, () -> secondHandChatService.sendMessage(chat, "userA"));
        }

        @Test
        @DisplayName("OfferMessageCodec: build/parse 往返一致，itemId 正确转义")
        void codec_roundTrip() {
            String content = OfferMessageCodec.build(new BigDecimal("88.88"), "item\"quote\"");
            OfferMessageCodec.OfferPayload payload = OfferMessageCodec.parse(content);
            assertEquals(new BigDecimal("88.88"), payload.price());
            assertEquals("item\"quote\"", payload.itemId());
        }
    }
}
