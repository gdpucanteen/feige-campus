package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.trade.entity.SecondHandChat;
import com.feige.service.domain.trade.service.SecondHandChatService;
import com.feige.web.dto.SecondHandChatSendDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("二手交易聊天控制器测试")
class SecondHandChatControllerTest {

    @InjectMocks
    private SecondHandChatController secondHandChatController;

    @Mock
    private SecondHandChatService secondHandChatService;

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
}
