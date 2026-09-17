package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.trade.entity.SecondHandChat;
import com.feige.service.domain.trade.mapper.SecondHandChatMapper;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.trade.service.impl.SecondHandChatServiceImpl;
import com.feige.service.mq.MessageProducer;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SecondHandChatCoverageTest extends MybatisPlusTestBase {
    @Mock SecondHandChatMapper mapper;
    @Mock SecondhandService secondhandService;
    @Mock MessageProducer messageProducer;
    @Mock BaseMapper<Secondhand> itemMapper;
    private SecondHandChatServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new SecondHandChatServiceImpl());
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "secondhandService", secondhandService);
        ReflectionTestUtils.setField(service, "messageProducer", messageProducer);
    }

    @Test
    void sendMessageRejectsSelfAndBlankOrScriptOnlyContent() {
        SecondHandChat self = new SecondHandChat().setReceiverId("u").setMessageContent("hello");
        assertThrows(BusinessException.class, () -> service.sendMessage(self, "u"));
        SecondHandChat blank = new SecondHandChat().setReceiverId("v").setMessageContent(" ");
        assertThrows(BusinessException.class, () -> service.sendMessage(blank, "u"));
        SecondHandChat script = new SecondHandChat().setReceiverId("v").setMessageContent("<script>alert(1)</script>");
        assertThrows(BusinessException.class, () -> service.sendMessage(script, "u"));
    }

    @Test
    void markReadReportsMissingChat() {
        when(mapper.update(isNull(), any())).thenReturn(0);
        doReturn(null).when(service).getById("missing");
        assertThrows(BusinessException.class, () -> service.markRead("missing", "u"));
    }

    @Test
    void sendMessageCreatesSenderAndReceiverCopiesAfterSanitizingContent() {
        doReturn(true).when(service).save(any(SecondHandChat.class));
        SecondHandChat input = new SecondHandChat().setReceiverId("buyer").setMessageContent("<b>Hello</b>");
        SecondHandChat result = service.sendMessage(input, "seller");
        assertEquals("Hello", result.getMessageContent());
        assertEquals("seller", result.getUserId());
        assertEquals("buyer", result.getChatterId());
        verify(service, times(2)).save(any(SecondHandChat.class));
        verify(service).save(argThat(c -> c.getState() == 1 && c.getReadState() == 0
                && "buyer".equals(c.getUserId()) && "seller".equals(c.getChatterId())));
    }

    @Test
    void sendMessageRejectsLengthAndSensitiveOffPlatformContent() {
        SecondHandChat tooLong = new SecondHandChat().setReceiverId("v").setMessageContent("x".repeat(2001));
        assertThrows(BusinessException.class, () -> service.sendMessage(tooLong, "u"));
        SecondHandChat phone = new SecondHandChat().setReceiverId("v").setMessageContent("联系我 13800138000");
        assertThrows(BusinessException.class, () -> service.sendMessage(phone, "u"));
        SecondHandChat qq = new SecondHandChat().setReceiverId("v").setMessageContent("qq12345678");
        assertThrows(BusinessException.class, () -> service.sendMessage(qq, "u"));
    }

    @Test
    void pageAndUnreadQueriesUseBoundedPaginationAndUserScope() {
        Page<SecondHandChat> page = new Page<>(2, 200);
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.getChatListPage("u", "v", 2, 999));
        assertEquals(200, page.getSize());
        when(mapper.selectCount(any())).thenReturn(3L);
        assertEquals(3L, service.getUnreadCount("u"));
    }

    @Test
    void markReadHandlesSuccessAlreadyReadAndForbiddenStates() {
        when(mapper.update(isNull(), any())).thenReturn(1);
        assertDoesNotThrow(() -> service.markRead("chat", "u"));

        when(mapper.update(isNull(), any())).thenReturn(0);
        doReturn(new SecondHandChat().setId("chat").setUserId("u").setReadState(1)).when(service).getById("chat");
        assertDoesNotThrow(() -> service.markRead("chat", "u"));
        doReturn(new SecondHandChat().setId("chat").setUserId("owner")).when(service).getById("chat");
        assertThrows(BusinessException.class, () -> service.markRead("chat", "u"));
    }

    @Test
    void sendItemCardValidatesAndCreatesTypedCopies() {
        assertThrows(BusinessException.class, () -> service.sendItemCard("u", "item", "u"));
        when(secondhandService.getById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.sendItemCard("v", "missing", "u"));

        when(secondhandService.getById("item")).thenReturn(new Secondhand().setId("item"));
        doReturn(true).when(service).save(any(SecondHandChat.class));
        SecondHandChat sent = service.sendItemCard("v", "item", "u");
        assertEquals(10, sent.getMessageType());
        assertEquals("item", sent.getMessageContent());
        verify(service, times(2)).save(any(SecondHandChat.class));
    }

    @Test
    void acceptOfferValidatesSellerAndUpdatesPriceThenNotifiesBuyer() {
        assertThrows(BusinessException.class, () -> service.acceptOfferAndUpdatePrice("missing", "seller",
                new java.math.BigDecimal("12"), "item"));

        SecondHandChat offer = new SecondHandChat().setId("offer").setSenderId("buyer").setReceiverId("seller");
        doReturn(offer).when(service).getById("offer");
        assertThrows(BusinessException.class, () -> service.acceptOfferAndUpdatePrice("offer", "other",
                new java.math.BigDecimal("12"), "item"));

        when(secondhandService.getById("item")).thenReturn(new Secondhand().setId("item").setPublisherId("seller"));
        when(secondhandService.getBaseMapper()).thenReturn(itemMapper);
        when(itemMapper.update(isNull(), any())).thenReturn(1);
        doReturn(new SecondHandChat()).when(service).sendMessage(any(SecondHandChat.class), eq("seller"));
        assertDoesNotThrow(() -> service.acceptOfferAndUpdatePrice("offer", "seller",
                new java.math.BigDecimal("12.50"), "item"));
        verify(itemMapper).update(isNull(), any());
        verify(messageProducer).sendNotification(any());
    }
}
