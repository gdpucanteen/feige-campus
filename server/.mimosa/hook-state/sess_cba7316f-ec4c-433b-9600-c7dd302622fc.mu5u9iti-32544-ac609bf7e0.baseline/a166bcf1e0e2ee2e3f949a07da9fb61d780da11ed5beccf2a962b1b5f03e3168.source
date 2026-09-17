package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.trade.entity.SecondHandChat;
import com.feige.service.domain.trade.service.SecondHandChatService;
import com.feige.web.dto.SecondHandChatSendDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("二手交易聊天控制器测试")
class SecondHandChatControllerTest {

    @InjectMocks
    private SecondHandChatController secondHandChatController;

    @Mock
    private SecondHandChatService secondHandChatService;

    // V3-R1-7: /offer 出价前置校验需要读商品状态
    @Mock
    private com.feige.service.domain.trade.service.SecondhandService secondhandService;

    @Mock
    private HttpServletRequest request;

    private SecondHandChatSendDTO buildValidDTO() {
        SecondHandChatSendDTO dto = new SecondHandChatSendDTO();
        dto.setReceiverId("user002");
        dto.setMessageContent("这个还在吗？");
        return dto;
    }

    @Test
    @DisplayName("正常场景 - 发送消息成功")
    void testSendMessage_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        SecondHandChat sent = new SecondHandChat();
        sent.setReceiverId("user002");
        when(secondHandChatService.sendMessage(any(), eq("user001"))).thenReturn(sent);

        CommonResult<SecondHandChat> result = secondHandChatController.sendMessage(buildValidDTO(), request);

        assertEquals(200, result.getCode());
        verify(secondHandChatService).sendMessage(any(), eq("user001"));
    }

    @Test
    @DisplayName("正常场景 - 获取对话列表(带chatterId)")
    void testGetChatList_withChatterId() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(secondHandChatService.getChatList("user001", "user002"))
                .thenReturn(List.of(new SecondHandChat()));

        CommonResult<List<SecondHandChat>> result = secondHandChatController.getChatList("user002", request);

        assertEquals(200, result.getCode());
        assertFalse(result.getData().isEmpty());
    }

    @Test
    @DisplayName("正常场景 - 获取对话列表(不带chatterId)")
    void testGetChatList_withoutChatterId() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(secondHandChatService.getChatList("user001", null))
                .thenReturn(List.of(new SecondHandChat(), new SecondHandChat()));

        CommonResult<List<SecondHandChat>> result = secondHandChatController.getChatList(null, request);

        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().size());
    }

    @Test
    @DisplayName("正常场景 - 标记已读")
    void testMarkRead_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(secondHandChatService).markRead("chat001", "user001");

        CommonResult<Void> result = secondHandChatController.markRead("chat001", request);

        assertEquals(200, result.getCode());
        verify(secondHandChatService).markRead("chat001", "user001");
    }

    @Test
    @DisplayName("正常场景 - 获取未读消息数")
    void testGetUnreadCount_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(secondHandChatService.getUnreadCount("user001")).thenReturn(3L);

        CommonResult<Long> result = secondHandChatController.getUnreadCount(request);

        assertEquals(200, result.getCode());
        assertEquals(3L, result.getData());
    }

    @Test
    @DisplayName("边界条件 - 未读消息数为0")
    void testGetUnreadCount_zero() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(secondHandChatService.getUnreadCount("user001")).thenReturn(0L);

        CommonResult<Long> result = secondHandChatController.getUnreadCount(request);

        assertEquals(200, result.getCode());
        assertEquals(0L, result.getData());
    }

    @Test
    @DisplayName("边界条件 - 对话列表为空")
    void testGetChatList_empty() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(secondHandChatService.getChatList("user001", "user002"))
                .thenReturn(List.of());

        CommonResult<List<SecondHandChat>> result = secondHandChatController.getChatList("user002", request);

        assertEquals(200, result.getCode());
        assertTrue(result.getData().isEmpty());
    }

    @Test
    @DisplayName("边界条件 - 标记已读不存在的消息")
    void testMarkRead_notFound_noError() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(secondHandChatService).markRead("chat999", "user001");

        CommonResult<Void> result = secondHandChatController.markRead("chat999", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("P2 - 鍑轰环閲戦蹇呴』澶т簬0")
    void testSendOffer_invalidPrice_rejected() {
        SecondHandChatSendDTO dto = buildValidDTO();
        dto.setOfferPrice(BigDecimal.ZERO);
        when(request.getAttribute("userId")).thenReturn("user001");

        var ex = assertThrows(com.feige.common.exception.BusinessException.class,
                () -> secondHandChatController.sendOffer(dto, request));

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        verifyNoInteractions(secondHandChatService);
    }

    @Test
    @DisplayName("P2 - 鍑轰环娑堟伅搴斿垱寤烘纭秷鎭苟杩斿洖")
    void testSendOffer_success() {
        SecondHandChatSendDTO dto = buildValidDTO();
        dto.setOfferPrice(new BigDecimal("88.50"));
        dto.setItemId("item001");
        when(request.getAttribute("userId")).thenReturn("user001");
        // V3-R1-7: 商品必须存在/在售/可议价；V4-R1-5: 收件人必须是商品发布者(receiver=user002)
        when(secondhandService.getById("item001")).thenReturn(
                new com.feige.service.domain.trade.entity.Secondhand()
                        .setId("item001").setOrderState(0).setNegotiable(1).setPublisherId("user002"));
        SecondHandChat sent = new SecondHandChat().setReceiverId("user002").setMessageType(2);
        when(secondHandChatService.sendMessage(any(SecondHandChat.class), eq("user001"))).thenReturn(sent);

        CommonResult<SecondHandChat> result = secondHandChatController.sendOffer(dto, request);

        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getMessageType());
        ArgumentCaptor<SecondHandChat> captor = ArgumentCaptor.forClass(SecondHandChat.class);
        verify(secondHandChatService).sendMessage(captor.capture(), eq("user001"));
        assertEquals("user002", captor.getValue().getReceiverId());
        // V3-R2-1: 出价内容由服务端构造为规范出价 JSON（价格/商品ID服务端写入），不再透传客户端文本
        var payload = com.feige.service.domain.trade.service.OfferMessageCodec.parse(
                captor.getValue().getMessageContent());
        assertEquals(0, payload.price().compareTo(new BigDecimal("88.50")));
        assertEquals("item001", payload.itemId());
    }

    @Test
    @DisplayName("P2 - 出价缺少商品ID被拒绝（接受改价需定位商品）")
    void testSendOffer_missingItemId_rejected() {
        SecondHandChatSendDTO dto = buildValidDTO();
        dto.setOfferPrice(new BigDecimal("88.50"));
        when(request.getAttribute("userId")).thenReturn("user001");

        var ex = assertThrows(com.feige.common.exception.BusinessException.class,
                () -> secondHandChatController.sendOffer(dto, request));

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        verifyNoInteractions(secondHandChatService);
    }

    @Test
    @DisplayName("V4-R1-5 - 出价超过 10000 元上限被拒绝（与 accept 侧金额域对齐）")
    void testSendOffer_overMaxPrice_rejected() {
        SecondHandChatSendDTO dto = buildValidDTO();
        dto.setOfferPrice(new BigDecimal("10000.01"));
        dto.setItemId("item001");
        when(request.getAttribute("userId")).thenReturn("user001");

        var ex = assertThrows(com.feige.common.exception.BusinessException.class,
                () -> secondHandChatController.sendOffer(dto, request));

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("10000"));
        verifyNoInteractions(secondHandChatService);
    }

    @Test
    @DisplayName("V4-R1-5 - 出价恰好等于上限 10000 元可发送")
    void testSendOffer_atMaxPrice_allowed() {
        SecondHandChatSendDTO dto = buildValidDTO();
        dto.setOfferPrice(new BigDecimal("10000.00"));
        dto.setItemId("item001");
        when(request.getAttribute("userId")).thenReturn("user001");
        when(secondhandService.getById("item001")).thenReturn(
                new com.feige.service.domain.trade.entity.Secondhand()
                        .setId("item001").setOrderState(0).setNegotiable(1).setPublisherId("user002"));
        when(secondHandChatService.sendMessage(any(SecondHandChat.class), eq("user001")))
                .thenReturn(new SecondHandChat());

        assertEquals(200, secondHandChatController.sendOffer(dto, request).getCode());
    }

    @Test
    @DisplayName("V4-R1-5 - 收件人不是商品发布者被拒绝（防定向骚扰面）")
    void testSendOffer_receiverNotPublisher_rejected() {
        SecondHandChatSendDTO dto = buildValidDTO();
        dto.setReceiverId("random-user");
        dto.setOfferPrice(new BigDecimal("88.50"));
        dto.setItemId("item001");
        when(request.getAttribute("userId")).thenReturn("user001");
        when(secondhandService.getById("item001")).thenReturn(
                new com.feige.service.domain.trade.entity.Secondhand()
                        .setId("item001").setOrderState(0).setNegotiable(1).setPublisherId("user002"));

        var ex = assertThrows(com.feige.common.exception.BusinessException.class,
                () -> secondHandChatController.sendOffer(dto, request));

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("发布者"));
        verifyNoInteractions(secondHandChatService);
    }

    @Test
    @DisplayName("V4-R1-5 - 三个聊天写入口均带 @RateLimit(key=user) 防刷库")
    void writeEndpoints_haveRateLimit() throws Exception {
        assertRateLimit("sendMessage", SecondHandChatSendDTO.class, jakarta.servlet.http.HttpServletRequest.class);
        assertRateLimit("sendOffer", SecondHandChatSendDTO.class, jakarta.servlet.http.HttpServletRequest.class);
        assertRateLimit("sendItemCard", String.class, String.class, jakarta.servlet.http.HttpServletRequest.class);
    }

    private void assertRateLimit(String method, Class<?>... paramTypes) throws Exception {
        var m = SecondHandChatController.class.getMethod(method, paramTypes);
        var rl = m.getAnnotation(com.feige.web.security.RateLimit.class);
        assertNotNull(rl, method + " 缺少 @RateLimit");
        assertEquals("user", rl.key());
        // 档位对齐 ChatController 同类写入口的 MODERATE 档
        assertEquals(com.feige.web.security.RateLimit.MODERATE_LIMIT, rl.limit());
        assertEquals(com.feige.web.security.RateLimit.MODERATE_WINDOW, rl.window());
    }

    @Test
    @DisplayName("V3-R1-7 - 出价商品不存在/非在售/未开启议价被拒绝")
    void testSendOffer_itemStateValidations() {
        when(request.getAttribute("userId")).thenReturn("user001");
        SecondHandChatSendDTO dto = buildValidDTO();
        dto.setOfferPrice(new BigDecimal("88.50"));
        dto.setItemId("item001");

        // 商品不存在
        when(secondhandService.getById("item001")).thenReturn(null);
        var exMissing = assertThrows(com.feige.common.exception.BusinessException.class,
                () -> secondHandChatController.sendOffer(dto, request));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), exMissing.getCode());

        // 商品已售(orderState=2)
        when(secondhandService.getById("item001")).thenReturn(
                new com.feige.service.domain.trade.entity.Secondhand()
                        .setId("item001").setOrderState(2).setNegotiable(1));
        var exSold = assertThrows(com.feige.common.exception.BusinessException.class,
                () -> secondHandChatController.sendOffer(dto, request));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), exSold.getCode());

        // 未开启议价(negotiable=0)
        when(secondhandService.getById("item001")).thenReturn(
                new com.feige.service.domain.trade.entity.Secondhand()
                        .setId("item001").setOrderState(0).setNegotiable(0));
        var exNoBargain = assertThrows(com.feige.common.exception.BusinessException.class,
                () -> secondHandChatController.sendOffer(dto, request));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), exNoBargain.getCode());

        verifyNoInteractions(secondHandChatService);
    }

    @Test
    @DisplayName("P2 - 鍗栧鎺ュ彈鍑轰环搴旇皟鐢ㄦ湇鍔?")
    void testAcceptOffer_success() {
        when(request.getAttribute("userId")).thenReturn("seller001");

        CommonResult<Void> result = secondHandChatController.acceptOffer(
                "chat001", new BigDecimal("79.90"), "item001", request);

        assertEquals(200, result.getCode());
        verify(secondHandChatService).acceptOfferAndUpdatePrice(
                "chat001", "seller001", new BigDecimal("79.90"), "item001");
    }

    @Test
    @DisplayName("P3 - 鍙戦€佸晢鍝佸崱鐗囧簲浼犻€掓纭弬鏁?")
    void testSendItemCard_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        SecondHandChat sent = new SecondHandChat().setReceiverId("user002").setMessageType(3);
        when(secondHandChatService.sendItemCard("user002", "item001", "user001")).thenReturn(sent);

        CommonResult<SecondHandChat> result = secondHandChatController.sendItemCard(
                "user002", "item001", request);

        assertEquals(200, result.getCode());
        assertSame(sent, result.getData());
        verify(secondHandChatService).sendItemCard("user002", "item001", "user001");
    }
}
