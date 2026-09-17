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

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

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
                new java.math.BigDecimal("12.50"), "item"));

        // V3-R1-2: 出价消息必须是 type=2 且内容为规范出价 JSON（price/itemId 与请求一致）
        SecondHandChat offer = new SecondHandChat().setId("offer").setSenderId("buyer").setReceiverId("seller")
                .setMessageType(2)
                .setMessageContent(com.feige.service.domain.trade.service.OfferMessageCodec.build(
                        new java.math.BigDecimal("12.50"), "item"));
        doReturn(offer).when(service).getById("offer");
        assertThrows(BusinessException.class, () -> service.acceptOfferAndUpdatePrice("offer", "other",
                new java.math.BigDecimal("12.50"), "item"));

        when(secondhandService.getById("item")).thenReturn(new Secondhand().setId("item").setPublisherId("seller"));
        doReturn(new SecondHandChat()).when(service).sendMessage(any(SecondHandChat.class), eq("seller"));
        when(mapper.update(any(), any())).thenReturn(1);
        assertDoesNotThrow(() -> service.acceptOfferAndUpdatePrice("offer", "seller",
                new java.math.BigDecimal("12.50"), "item"));
        // V3-R1-2: 改价委托 updatePrice（内部 CAS eq(orderState,0) 在售守卫 + ES 索引重建）
        verify(secondhandService).updatePrice("item", new java.math.BigDecimal("12.50"), "seller");
        verify(messageProducer).sendNotification(any());
        // V4-R2-1: 接受成功后经 sendMessage 双副本机制落"卖家已接受出价 ¥x.xx"系统文本消息
        // （messageType 不设置即 0→归一化文本，金额规范两位小数，供前端已接受态纯前端推断匹配）
        org.mockito.ArgumentCaptor<SecondHandChat> notifyCaptor =
                org.mockito.ArgumentCaptor.forClass(SecondHandChat.class);
        verify(service).sendMessage(notifyCaptor.capture(), eq("seller"));
        SecondHandChat notify = notifyCaptor.getValue();
        assertEquals("卖家已接受出价 ¥12.50，请尽快下单。", notify.getMessageContent());
        assertEquals(0, notify.getMessageType());
        assertEquals("buyer", notify.getReceiverId());
    }

    @Test
    void acceptOfferRejectsNonOfferMessageAndMismatchedPriceOrItem() {
        // 普通文本消息不能被"接受出价"
        SecondHandChat text = new SecondHandChat().setId("text").setSenderId("buyer").setReceiverId("seller")
                .setMessageType(1).setMessageContent("12.50");
        doReturn(text).when(service).getById("text");
        assertThrows(BusinessException.class, () -> service.acceptOfferAndUpdatePrice("text", "seller",
                new java.math.BigDecimal("12.50"), "item"));

        // 出价指向其他商品 — itemId 不匹配拒绝
        SecondHandChat otherItemOffer = new SecondHandChat().setId("offer2").setSenderId("buyer").setReceiverId("seller")
                .setMessageType(2)
                .setMessageContent(com.feige.service.domain.trade.service.OfferMessageCodec.build(
                        new java.math.BigDecimal("12.50"), "item-b"));
        doReturn(otherItemOffer).when(service).getById("offer2");
        assertThrows(BusinessException.class, () -> service.acceptOfferAndUpdatePrice("offer2", "seller",
                new java.math.BigDecimal("12.50"), "item-a"));

        // 接受金额必须与出价金额一致 — 防"低出价高改价"超付
        SecondHandChat offer = new SecondHandChat().setId("offer3").setSenderId("buyer").setReceiverId("seller")
                .setMessageType(2)
                .setMessageContent(com.feige.service.domain.trade.service.OfferMessageCodec.build(
                        new java.math.BigDecimal("12.50"), "item"));
        doReturn(offer).when(service).getById("offer3");
        assertThrows(BusinessException.class, () -> service.acceptOfferAndUpdatePrice("offer3", "seller",
                new java.math.BigDecimal("99.00"), "item"));

        // 金额三重校验: 0 / 负数 / 三位小数 / 超上限
        assertThrows(BusinessException.class, () -> service.acceptOfferAndUpdatePrice("offer3", "seller",
                java.math.BigDecimal.ZERO, "item"));
        assertThrows(BusinessException.class, () -> service.acceptOfferAndUpdatePrice("offer3", "seller",
                new java.math.BigDecimal("-1"), "item"));
        assertThrows(BusinessException.class, () -> service.acceptOfferAndUpdatePrice("offer3", "seller",
                new java.math.BigDecimal("12.505"), "item"));
        assertThrows(BusinessException.class, () -> service.acceptOfferAndUpdatePrice("offer3", "seller",
                new java.math.BigDecimal("10000.01"), "item"));
        verify(secondhandService, never()).updatePrice(anyString(), any(), anyString());
    }

    @Test
    void acceptOfferRejectsSoldItemViaOnSaleCasOfUpdatePrice() {
        // V3-R1-2(b): 已售/下架商品改价被 updatePrice 内部 CAS eq(orderState,0) 拦截 —
        // 服务 mock 抛出业务异常时必须向调用方传播（杜绝改已售订单价格放大托管打款）
        SecondHandChat offer = new SecondHandChat().setId("offer4").setSenderId("buyer").setReceiverId("seller")
                .setMessageType(2)
                .setMessageContent(com.feige.service.domain.trade.service.OfferMessageCodec.build(
                        new java.math.BigDecimal("12.50"), "item"));
        doReturn(offer).when(service).getById("offer4");
        when(mapper.update(any(), any())).thenReturn(1);
        when(secondhandService.getById("item")).thenReturn(new Secondhand().setId("item").setPublisherId("seller"));
        doThrow(new BusinessException(com.feige.common.result.ErrorCode.VALIDATION_ERROR, "商品已售出或已下架，无法改价"))
                .when(secondhandService).updatePrice("item", new java.math.BigDecimal("12.50"), "seller");
        assertThrows(BusinessException.class, () -> service.acceptOfferAndUpdatePrice("offer4", "seller",
                new java.math.BigDecimal("12.50"), "item"));
    }

    @Test
    void acceptOfferIsIdempotentAfterTheOfferWasAccepted() {
        SecondHandChat offer = new SecondHandChat().setId("offer-idempotent").setSenderId("buyer")
                .setReceiverId("seller").setMessageType(2)
                .setMessageContent(com.feige.service.domain.trade.service.OfferMessageCodec.build(
                        new java.math.BigDecimal("12.50"), "item"));
        doReturn(offer).when(service).getById("offer-idempotent");
        when(secondhandService.getById("item"))
                .thenReturn(new Secondhand().setId("item").setPublisherId("seller"));
        doReturn(new SecondHandChat()).when(service).sendMessage(any(SecondHandChat.class), eq("seller"));
        when(mapper.update(any(), any())).thenAnswer(invocation -> {
            offer.setOfferState(1);
            return 1;
        }).thenReturn(0);

        service.acceptOfferAndUpdatePrice("offer-idempotent", "seller",
                new java.math.BigDecimal("12.50"), "item");
        service.acceptOfferAndUpdatePrice("offer-idempotent", "seller",
                new java.math.BigDecimal("12.50"), "item");

        verify(secondhandService, times(1)).updatePrice("item", new java.math.BigDecimal("12.50"), "seller");
        verify(service, times(1)).sendMessage(any(SecondHandChat.class), eq("seller"));
        verify(messageProducer, times(1)).sendNotification(any());
    }

    @Test
    void acceptOfferMirrorsAcceptedStateToBuyerConversationCopy() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 9, 16, 6, 0);
        SecondHandChat offer = new SecondHandChat().setId("offer-mirror").setSenderId("buyer")
                .setReceiverId("seller").setUserId("seller").setChatterId("buyer")
                .setMessageType(2).setCreateTime(createdAt)
                .setMessageContent(com.feige.service.domain.trade.service.OfferMessageCodec.build(
                        new java.math.BigDecimal("12.50"), "item"));
        doReturn(offer).when(service).getById("offer-mirror");
        when(secondhandService.getById("item"))
                .thenReturn(new Secondhand().setId("item").setPublisherId("seller"));
        doReturn(new SecondHandChat()).when(service).sendMessage(any(SecondHandChat.class), eq("seller"));
        List<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SecondHandChat>> updates =
                new ArrayList<>();
        when(mapper.update(any(), any())).thenAnswer(invocation -> {
            updates.add(invocation.getArgument(1));
            return 1;
        });

        service.acceptOfferAndUpdatePrice("offer-mirror", "seller",
                new java.math.BigDecimal("12.50"), "item");

        assertEquals(2, updates.size());
        String buyerCopySql = updates.get(1).getSqlSegment();
        assertTrue(buyerCopySql.contains("userId"));
        assertTrue(buyerCopySql.contains("chaterId"));
        assertTrue(buyerCopySql.contains("messageContent"));
        assertTrue(buyerCopySql.contains("createTime"));
    }
}
